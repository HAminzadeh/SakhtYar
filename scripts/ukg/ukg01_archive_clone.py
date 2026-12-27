"""Restore a verified raw graph archive into a new disposable offline volume.

Runs Neo4j's offline consistency check, not a live graph connection.
Never mounts or starts the original graph/volume or uses its credentials.
"""
import json
import os
import re
import subprocess
import uuid
from pathlib import Path
import local_graph_bootstrap as graph
from ukg01_auto import load_config
from ukg01_completion import archive_integrity

def need(ok,message):
    if not ok: raise RuntimeError(message)

def d(*args, timeout=60, stdin=None):
    return subprocess.run(["docker",*args],stdin=stdin,stdout=subprocess.PIPE,stderr=subprocess.PIPE,timeout=timeout,check=True).stdout

def obj(*args):
    rows=json.loads(d(*args)); need(len(rows)==1,"Ambiguous Docker resource"); return rows[0]

def restore(root,archive,expected):
    evidence=archive_integrity(archive,expected)
    graph.verify_local_context(os.environ)
    pinned=load_config(root/"config/ukg01/approved-images.json")
    info=obj("image","inspect",pinned)
    digest=pinned.split("@",1)[1]
    need(any(x in ("neo4j@"+digest,"docker.io/library/neo4j@"+digest) for x in info.get("RepoDigests",[])),"Image digest mismatch")
    image=info["Id"]; need(re.fullmatch(r"sha256:[a-f0-9]{64}",image),"Invalid image")
    token=uuid.uuid4().hex; volume="ukg01-archive-clone-"+token; owned=[]
    def volume_check():
        v=obj("volume","inspect",volume)
        need(v["Name"]==volume and v["Driver"]=="local" and v["Labels"].get("ukg01.archive.clone")==token and not v.get("Options"),"Clone volume identity")
    def container_check(cid):
        c=obj("inspect",cid); h=c["HostConfig"]
        need(c["Id"]==cid and c["Image"]==image and c["Config"]["Labels"].get("ukg01.archive.clone")==token
             and h["NetworkMode"]=="none" and not h.get("PortBindings") and not h.get("Privileged") and not h.get("Binds") and not h.get("VolumesFrom"),
             "Clone container identity")
        mounts=c["Mounts"]
        need(sum(m["Type"]=="volume" and m["Name"]==volume and m["Destination"]=="/data" for m in mounts)==1,"Clone volume mount")
        for m in mounts:
            need(m["Type"]=="volume" and ((m["Name"]==volume and m["Destination"]=="/data") or
                 (re.fullmatch("[a-f0-9]{64}",m["Name"]) and m["Destination"]=="/logs")),"Unexpected clone mount")
        volume_check()
    def create(entrypoint,args,user,interactive=False):
        volume_check()
        cid=d("create",*(["-i"] if interactive else []),"--label","ukg01.archive.clone="+token,
              "--network","none","--memory","3g","--cpus","2","--user",user,
              "--mount","type=volume,source="+volume+",target=/data",
              "--entrypoint",entrypoint,image,*args).decode().strip()
        need(re.fullmatch("[a-f0-9]{64}",cid),"Clone container ID")
        owned.append(cid);container_check(cid);return cid
    d("volume","create","--label","ukg01.archive.clone="+token,volume)
    try:
        volume_check()
        cid=create("tar",["-C","/data","-xpf","-","--numeric-owner"],"0",True)
        with Path(archive).open("rb") as source:
            d("start","-a","-i",cid,timeout=600,stdin=source)
        container_check(cid)
        need(obj("inspect",cid)["State"]["ExitCode"]==0,"Archive extraction failed")
        archive_integrity(archive,expected)
        check_cid=create("neo4j-admin",["database","check","neo4j"],"neo4j")
        d("start","-a",check_cid,timeout=1200)
        container_check(check_cid)
        need(obj("inspect",check_cid)["State"]["ExitCode"]==0,"Offline graph consistency check failed")
        return {"status":"PASS","scope":"ISOLATED_RAW_GRAPH_COPY_OFFLINE_CONSISTENCY",
                "archive_sha256":evidence["sha256"],"files":evidence["files"],"image_id":image,
                "business_equivalence":"NOT_VERIFIED"}
    finally:
        for cid in reversed(owned):
            container_check(cid);d("rm","-f","-v",cid)
        volume_check()
        consumers=d("ps","-aq","--filter","volume="+volume).decode().split()
        need(not consumers,"Unexpected clone volume consumer; cleanup blocked")
        d("volume","rm",volume)
