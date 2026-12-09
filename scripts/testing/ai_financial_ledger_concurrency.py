"""CI-only PostgreSQL contention check. Never accepts arbitrary DB addresses or credentials."""
import os
import subprocess
import time

if os.environ.get("GITHUB_ACTIONS") != "true":
    raise SystemExit("Refusing non-CI execution; use the disposable Flyway CI job.")

BASE = ["docker", "exec", "-i", "sakhtyar-ci-db", "psql", "-X", "-qAt", "-U", "sakhtyar", "-d", "sakhtyar", "-v", "ON_ERROR_STOP=1"]
PROVIDER = "f7420000-0000-0000-0000-000000000001"
MODEL = "f7420000-0000-0000-0000-000000000002"
POLICY = "f7420000-0000-0000-0000-000000000003"
ATTEMPT_A = "f7420000-0000-0000-0000-000000000004"
ATTEMPT_B = "f7420000-0000-0000-0000-000000000005"

def query(sql):
    return subprocess.run(BASE+["-c",sql],check=True,capture_output=True,text=True,timeout=20).stdout.strip()

def start(app, sql):
    command = BASE[:3]+["-e", "PGAPPNAME="+app]+BASE[3:]+["-c",sql]
    return subprocess.Popen(command, stdout=subprocess.PIPE, stderr=subprocess.PIPE, text=True)

def wait_for_state(app, event):
    until=time.monotonic()+8
    while time.monotonic()<until:
        value=query("SELECT count(*) FROM pg_stat_activity WHERE application_name='"+app+"' AND "+event)
        if value=="1": return
        time.sleep(0.15)
    raise AssertionError("Expected PostgreSQL contention state not observed: "+app)

query(f"""BEGIN;
INSERT INTO ai_provider(id,code,display_name,provider_type) VALUES('{PROVIDER}','SYNTHETIC_ATOMIC_CI','Synthetic','OLLAMA');
INSERT INTO ai_model(id,provider_id,code,display_name,provider_model_id) VALUES('{MODEL}','{PROVIDER}','SYNTHETIC_ATOMIC_CI','Synthetic','synthetic');
INSERT INTO ai_budget_policy(id,scope_type,scope_code,requests_per_minute) VALUES('{POLICY}','AGENT','SYNTHETIC_ATOMIC_CI',1);
COMMIT;""")
# A holds a policy row lock while B attempts to reserve the same one-request window.
# pg_stat_activity must prove B actually waited; merely sequential denials are insufficient.
a=b=None
try:
    a=start("sy_budget_ci_a",f"BEGIN; SET LOCAL statement_timeout='30s'; SELECT ai_reserve_budget('{POLICY}','{ATTEMPT_A}','{MODEL}',1,1); SELECT pg_sleep(15); COMMIT;")
    wait_for_state("sy_budget_ci_a", "wait_event='PgSleep'")
    b=start("sy_budget_ci_b",f"BEGIN; SET LOCAL lock_timeout='25s'; SET LOCAL statement_timeout='30s'; SELECT ai_reserve_budget('{POLICY}','{ATTEMPT_B}','{MODEL}',1,1); COMMIT;")
    wait_for_state("sy_budget_ci_b", "wait_event_type='Lock'")
    _,ae=a.communicate(timeout=30)
    _,be=b.communicate(timeout=30)
    if a.returncode != 0: raise AssertionError("First reservation failed: "+ae)
    if b.returncode == 0 or "AI_BUDGET_REQUEST_RATE" not in be:
        raise AssertionError("Contending reservation did not fail closed: "+be)
    if query(f"SELECT count(*) FROM ai_budget_reservation WHERE policy_id='{POLICY}'") != "1":
        raise AssertionError("Reservation invariant violated")
    print("[PASS] PostgreSQL row-lock contention: exactly one committed reservation")
finally:
    for child in (a,b):
        if child is not None and child.poll() is None:
            child.kill(); child.communicate(timeout=5)
# No cleanup against a real DB: the CI container is disposable and removed by runner lifecycle.
