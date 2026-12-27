"""Disposable PostgreSQL security and logical recovery exercise; no live DB connection.

An operator supplies an already approved, locally cached immutable image ID.
No pulls or host ports. Only this run's labeled container is removed.
"""
import json
import os
import re
import secrets
import subprocess
import time
import uuid
import local_graph_bootstrap as graph

def need(ok, msg):
    if not ok:
        raise RuntimeError(msg)

def docker(*args, data=None, env=None, timeout=60):
    return subprocess.run(["docker",*args],input=data,env=env,stdout=subprocess.PIPE,
                          stderr=subprocess.PIPE,timeout=timeout,check=True).stdout

def obj(*args):
    rows=json.loads(docker(*args))
    need(isinstance(rows,list) and len(rows)==1,"Docker identity ambiguous")
    return rows[0]

def validate(info, cid, token, image, pgdata):
    h=info["HostConfig"]
    need(info["Id"]==cid and info["Image"]==image and info["Config"]["Labels"].get("ukg01.isolated")==token,
         "Fixture identity changed")
    need(h["NetworkMode"]=="none" and not h.get("PortBindings") and not h.get("Privileged")
         and not h.get("Binds") and not h.get("VolumesFrom"),"Fixture isolation failed")
    need(pgdata in (h.get("Tmpfs") or {}),"Fixture tmpfs missing")
    for m in info.get("Mounts",[]):
        need(m["Type"]=="tmpfs" and m["Destination"]==pgdata or
             m["Type"]=="volume" and re.fullmatch("[a-f0-9]{64}",m.get("Name","")) and m["Destination"]==pgdata,
             "Unexpected fixture mount")

SETUP = """
REVOKE ALL ON DATABASE ukg01_disposable FROM PUBLIC;
REVOKE CREATE ON SCHEMA public FROM PUBLIC;
CREATE ROLE ukg_test_runtime LOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE NOINHERIT NOREPLICATION NOBYPASSRLS;
GRANT CONNECT ON DATABASE ukg01_disposable TO ukg_test_runtime;
GRANT USAGE ON SCHEMA public TO ukg_test_runtime;
CREATE TABLE public.ukg_fixture(id integer PRIMARY KEY, tenant text NOT NULL);
INSERT INTO public.ukg_fixture VALUES (1,'alpha'),(2,'beta');
ALTER TABLE public.ukg_fixture ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.ukg_fixture FORCE ROW LEVEL SECURITY;
CREATE POLICY isolated ON public.ukg_fixture TO ukg_test_runtime USING (tenant='alpha') WITH CHECK (tenant='alpha');
GRANT SELECT,INSERT,UPDATE,DELETE ON public.ukg_fixture TO ukg_test_runtime;
"""

# Only fixed synthetic statements; never interpolate caller-supplied SQL.
NEGATIVE_CASES = (
    ("cross_tenant_insert", "INSERT INTO public.ukg_fixture VALUES(4,'beta')"),
    ("schema_create", "CREATE TABLE public.bad(id integer)"),
    ("disable_rls", "ALTER TABLE public.ukg_fixture DISABLE ROW LEVEL SECURITY"),
    ("truncate", "TRUNCATE public.ukg_fixture"),
)

def sqlstate_from_error(exc):
    """Fixed diagnostic codes only; never output raw Docker/SQL stderr."""
    stderr=exc.stderr or b""
    if isinstance(stderr,str):
        stderr=stderr.encode("utf-8",errors="replace")
    state=re.search(rb"(?m)^[ \t]*(?:psql:[^\r\n]*?:[ \t]*)?ERROR:[ \t]+([0-9A-Z]{5}):",stderr)
    return state.group(1).decode("ascii") if state else "UNAVAILABLE"

def negative_probes(sql):
    results={}
    for name,statement in NEGATIVE_CASES:
        # Catch the exact SQLSTATE inside PostgreSQL, independently of client
        # verbosity or Docker stderr forwarding. A successful forbidden action
        # triggers an exception outside the handler and rolls back the DO block.
        marker="UKG01_DENIED_42501_"+name
        command=f"""SET ROLE ukg_test_runtime;
DO LANGUAGE plpgsql $ukg01$
DECLARE denied boolean := false;
BEGIN
    IF current_user <> 'ukg_test_runtime' THEN
        RAISE EXCEPTION 'UKG01_WRONG_ROLE';
    END IF;
    BEGIN
        EXECUTE $ukg01_statement${statement}$ukg01_statement$;
    EXCEPTION
        WHEN SQLSTATE '42501' THEN denied := true;
    END;
    IF NOT denied THEN
        RAISE EXCEPTION 'UKG01_FORBIDDEN_OPERATION_SUCCEEDED';
    END IF;
END;
$ukg01$;
SELECT '{marker}';
"""
        try:
            result=sql(command)
        except subprocess.CalledProcessError as e:
            stderr=e.stderr or b""
            if isinstance(stderr,str): stderr=stderr.encode("utf-8",errors="replace")
            code=sqlstate_from_error(e)
            reason=("FORBIDDEN_OPERATION_SUCCEEDED" if b"UKG01_FORBIDDEN_OPERATION_SUCCEEDED" in stderr
                    else "WRONG_ROLE" if b"UKG01_WRONG_ROLE" in stderr else "SQL_OR_DOCKER_ERROR")
            raise RuntimeError(f"Restricted probe {name}: {reason}; SQLSTATE={code}; exit={e.returncode}") from None
        need(result==marker,f"Restricted probe {name}: missing exact server denial marker")
        results[name]="42501"
        print(f"[synthetic PostgreSQL] {name}: DENIED 42501",flush=True)
    return results

def verify_effective_role(sql):
    need(sql("SET ROLE ukg_test_runtime; SELECT current_user;")=="ukg_test_runtime","Wrong effective test role")
    need(sql("SELECT NOT (rolsuper OR rolcreaterole OR rolcreatedb OR rolreplication OR rolbypassrls) FROM pg_roles WHERE rolname='ukg_test_runtime';")=="t","Overprivileged role")
    need(sql("SELECT NOT has_schema_privilege('ukg_test_runtime','public','CREATE') AND NOT has_table_privilege('ukg_test_runtime','public.ukg_fixture','TRUNCATE') AND NOT pg_has_role('ukg_test_runtime','postgres','MEMBER');")=="t","Overprivileged schema, table or owner membership")


def smoke(image):
    need(re.fullmatch(r"sha256:[a-f0-9]{64}",image or ""),"Explicit approved local PostgreSQL image ID required")
    graph.verify_local_context(os.environ)
    meta=obj("image","inspect",image)
    need(meta["Id"]==image,"Image mismatch")
    pgdata=next((x.split("=",1)[1] for x in meta["Config"].get("Env",[]) if x.startswith("PGDATA=")),"/var/lib/postgresql/data")
    need(re.fullmatch(r"/var/lib/postgresql/(?:[A-Za-z0-9_-]+/)*[A-Za-z0-9_-]+",pgdata),"Unsafe PGDATA")
    token=uuid.uuid4().hex; cid=None
    env=dict(os.environ,POSTGRES_PASSWORD=secrets.token_hex(32))
    started=time.monotonic()
    stage="create_fixture"
    try:
        cid=docker("create","--name","ukg01-isolated-"+token,"--label","ukg01.isolated="+token,
                   "--network","none","--memory","2g","--cpus","2",
                   "--tmpfs",pgdata+":rw,nosuid,size=1g","-e","POSTGRES_PASSWORD",
                   "-e","POSTGRES_DB=ukg01_disposable","-e","POSTGRES_USER=postgres",image,env=env).decode().strip()
        need(re.fullmatch("[a-f0-9]{64}",cid),"Invalid fixture identity")
        def identity(): validate(obj("inspect",cid),cid,token,image,pgdata)
        stage="start_fixture"
        identity(); docker("start",cid)
        def sql(query, db="ukg01_disposable"):
            identity()
            return docker("exec","-i",cid,"psql","-X","-qAt","-v","ON_ERROR_STOP=1","-v","VERBOSITY=verbose","-U","postgres","-d",db,data=query.encode()).decode().strip()
        stage="readiness"
        end=time.monotonic()+120
        while True:
            try:
                if sql("SELECT current_database();")=="ukg01_disposable": break
            except subprocess.CalledProcessError:
                pass
            need(time.monotonic()<end,"PostgreSQL readiness timeout")
            time.sleep(2)
        need(sql("SHOW server_version_num;").startswith("17"),"Expected PostgreSQL 17")
        stage="fixture_setup"
        sql(SETUP)
        stage="source_role_and_rls"
        verify_effective_role(sql)
        need(sql("SET ROLE ukg_test_runtime; SELECT count(*) FROM public.ukg_fixture;")=="1","RLS read failure")
        stage="source_negative_probes"
        denied=negative_probes(sql)
        stage="source_crud"
        need(sql("SET ROLE ukg_test_runtime; UPDATE public.ukg_fixture SET tenant='alpha' WHERE id=2 RETURNING id;")== "", "Cross-tenant update")
        need(sql("SET ROLE ukg_test_runtime; DELETE FROM public.ukg_fixture WHERE id=2 RETURNING id;")== "", "Cross-tenant delete")
        need(sql("SET ROLE ukg_test_runtime; INSERT INTO public.ukg_fixture VALUES(3,'alpha'); SELECT count(*) FROM public.ukg_fixture;")=="2","Positive write failure")
        need(sql("SET ROLE ukg_test_runtime; UPDATE public.ukg_fixture SET tenant='alpha' WHERE id=3 RETURNING id;")=="3","Positive update failure")
        need(sql("SET ROLE ukg_test_runtime; DELETE FROM public.ukg_fixture WHERE id=3 RETURNING id;")=="3","Positive delete failure")
        need(sql("SET ROLE ukg_test_runtime; INSERT INTO public.ukg_fixture VALUES(3,'alpha'); SELECT count(*) FROM public.ukg_fixture;")=="2","Positive reinsert failure")
        need(sql("SELECT id||':'||tenant FROM public.ukg_fixture ORDER BY id;")=="1:alpha\n2:beta\n3:alpha","Source fixture changed unexpectedly")
        stage="logical_backup"
        identity()
        archive=docker("exec",cid,"pg_dump","-Fc","-U","postgres","-d","ukg01_disposable")
        need(archive.startswith(b"PGDMP") and len(archive)>100,"Invalid fixture archive")
        stage="logical_restore"
        sql("CREATE DATABASE ukg01_recovered TEMPLATE template0;","postgres")
        identity()
        docker("exec","-i",cid,"pg_restore","--exit-on-error","--single-transaction","-U","postgres","-d","ukg01_recovered",data=archive)
        need(sql("SELECT id||':'||tenant FROM ukg_fixture ORDER BY id;","ukg01_recovered")=="1:alpha\n2:beta\n3:alpha","Restored records differ")
        stage="restored_role_and_rls"
        restored_sql=lambda q: sql(q,"ukg01_recovered")
        verify_effective_role(restored_sql)
        need(restored_sql("SET ROLE ukg_test_runtime; SELECT count(*) FROM public.ukg_fixture;")=="2","Restored RLS differs")
        stage="restored_negative_probes"
        restored_denied=negative_probes(restored_sql)
        need(restored_denied==denied,"Restored negative probes differ")
        import hashlib
        return {"status":"PASS","scope":"SYNTHETIC_POSTGRES_ONLY","archive_sha256":hashlib.sha256(archive).hexdigest(),
                "role":"PASS","rls":"PASS","negative":"PASS","negative_sqlstates":denied,"restored_negative_sqlstates":restored_denied,"restore":"PASS","elapsed_seconds":round(time.monotonic()-started,2),"image_id":image}
    except subprocess.CalledProcessError as e:
        raise RuntimeError(f"PostgreSQL fixture {stage}: SQLSTATE={sqlstate_from_error(e)}; exit={e.returncode}") from None
    except subprocess.TimeoutExpired:
        raise RuntimeError(f"PostgreSQL fixture {stage}: timeout") from None
    finally:
        if cid and re.fullmatch("[a-f0-9]{64}",cid):
            validate(obj("inspect",cid),cid,token,image,pgdata)
            docker("rm","-f","-v",cid)
