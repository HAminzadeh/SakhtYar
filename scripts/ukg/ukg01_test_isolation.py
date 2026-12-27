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
    try:
        cid=docker("create","--name","ukg01-isolated-"+token,"--label","ukg01.isolated="+token,
                   "--network","none","--memory","2g","--cpus","2",
                   "--tmpfs",pgdata+":rw,nosuid,size=1g","-e","POSTGRES_PASSWORD",
                   "-e","POSTGRES_DB=ukg01_disposable","-e","POSTGRES_USER=postgres",image,env=env).decode().strip()
        need(re.fullmatch("[a-f0-9]{64}",cid),"Invalid fixture identity")
        def identity(): validate(obj("inspect",cid),cid,token,image,pgdata)
        identity(); docker("start",cid)
        def sql(query, db="ukg01_disposable"):
            identity()
            return docker("exec","-i",cid,"psql","-X","-qAt","-v","ON_ERROR_STOP=1","-v","VERBOSITY=verbose","-U","postgres","-d",db,data=query.encode()).decode().strip()
        end=time.monotonic()+120
        while True:
            try:
                if sql("SELECT current_database();")=="ukg01_disposable": break
            except subprocess.CalledProcessError:
                pass
            need(time.monotonic()<end,"PostgreSQL readiness timeout")
            time.sleep(2)
        need(sql("SHOW server_version_num;").startswith("17"),"Expected PostgreSQL 17")
        sql(SETUP)
        need(sql("SELECT NOT (rolsuper OR rolcreaterole OR rolcreatedb OR rolreplication OR rolbypassrls) FROM pg_roles WHERE rolname='ukg_test_runtime';")=="t","Overprivileged role")
        need(sql("SET ROLE ukg_test_runtime; SELECT count(*) FROM ukg_fixture;")=="1","RLS read failure")
        for q in ("INSERT INTO ukg_fixture VALUES(3,'beta')","CREATE TABLE public.bad(id integer)","ALTER TABLE ukg_fixture DISABLE ROW LEVEL SECURITY","TRUNCATE ukg_fixture"):
            try: sql("SET ROLE ukg_test_runtime; "+q+";")
            except subprocess.CalledProcessError as e:
                need(b"42501" in e.stderr,"Restricted operation failed for unexpected reason")
            else: raise RuntimeError("Unexpected restricted operation success")
        need(sql("SET ROLE ukg_test_runtime; UPDATE ukg_fixture SET tenant='alpha' WHERE id=2 RETURNING id;")== "", "Cross-tenant update")
        need(sql("SET ROLE ukg_test_runtime; INSERT INTO ukg_fixture VALUES(3,'alpha'); SELECT count(*) FROM ukg_fixture;")=="2","Positive write failure")
        identity()
        archive=docker("exec",cid,"pg_dump","-Fc","-U","postgres","-d","ukg01_disposable")
        need(archive.startswith(b"PGDMP") and len(archive)>100,"Invalid fixture archive")
        sql("CREATE DATABASE ukg01_recovered TEMPLATE template0;","postgres")
        identity()
        docker("exec","-i",cid,"pg_restore","--exit-on-error","--single-transaction","-U","postgres","-d","ukg01_recovered",data=archive)
        need(sql("SELECT id||':'||tenant FROM ukg_fixture ORDER BY id;","ukg01_recovered")=="1:alpha\n2:beta\n3:alpha","Restored records differ")
        need(sql("SET ROLE ukg_test_runtime; SELECT count(*) FROM ukg_fixture;","ukg01_recovered")=="2","Restored RLS differs")
        import hashlib
        return {"status":"PASS","scope":"SYNTHETIC_POSTGRES_ONLY","archive_sha256":hashlib.sha256(archive).hexdigest(),
                "role":"PASS","rls":"PASS","negative":"PASS","restore":"PASS","elapsed_seconds":round(time.monotonic()-started,2),"image_id":image}
    finally:
        if cid and re.fullmatch("[a-f0-9]{64}",cid):
            validate(obj("inspect",cid),cid,token,image,pgdata)
            docker("rm","-f","-v",cid)
