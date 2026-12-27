"""Private, local DEVELOPMENT-only task/artifact store for trusted engineering callers.

No network, product database, credentials, or public API. Owner is an identity
from a trusted in-process caller, never an identity asserted by a remote client.
"""
import hashlib
import json
import sqlite3
from pathlib import Path
from datetime import datetime, timezone, timedelta
from contextlib import contextmanager
import ukg01 as policy
from ukg01_runtime_acl import verify_private
from ukg01_auto import secure_windows_acl

MAX_ARTIFACT = 10 * 1024**2
MAX_TOTAL = 100 * 1024**2
MAX_TASKS = 1000

def utc_now():
    return datetime.now(timezone.utc)

def deny_if(condition, code):
    policy.require(not condition, code)

class DevStore:
    def __init__(self, directory, repo):
        directory = verify_private(Path(directory))
        repo = Path(repo).resolve()
        policy.require(directory.is_dir() and directory != repo and repo not in directory.parents,
                       "PRIVATE_STORE_REQUIRED")
        self.path = directory / "development.sqlite3"
        if not self.path.exists():
            # Exclusive create, no symlink following; concurrent init fails closed.
            with self.path.open("xb"):
                pass
            secure_windows_acl(self.path)
        verify_private(self.path)
        with self.transaction() as db:
            db.execute("CREATE TABLE IF NOT EXISTS task(id TEXT PRIMARY KEY,owner TEXT NOT NULL,worker TEXT NOT NULL,correlation TEXT NOT NULL,expires INTEGER NOT NULL,state TEXT NOT NULL CHECK(state IN ('RUNNING','COMPLETE','FAILED')))")
            db.execute("CREATE TABLE IF NOT EXISTS artifact(id TEXT PRIMARY KEY,task TEXT NOT NULL REFERENCES task(id) ON DELETE CASCADE,metadata TEXT NOT NULL,expires INTEGER NOT NULL,bytes BLOB NOT NULL)")
            db.execute("CREATE INDEX IF NOT EXISTS task_expiry ON task(expires)")
            db.execute("CREATE INDEX IF NOT EXISTS artifact_expiry ON artifact(expires)")

    @contextmanager
    def transaction(self):
        verify_private(self.path)
        for suffix in ("-journal", "-wal", "-shm"):
            p = Path(str(self.path) + suffix)
            deny_if(p.exists() or p.is_symlink(), "STORE_BUSY_OR_RECOVERY_REQUIRED")
        db = sqlite3.connect(self.path, timeout=5, isolation_level=None)
        try:
            db.execute("PRAGMA foreign_keys=ON")
            db.execute("PRAGMA secure_delete=ON")
            policy.require(db.execute("PRAGMA journal_mode=DELETE").fetchone()[0] == "delete", "JOURNAL_MODE")
            db.execute("BEGIN IMMEDIATE")
            yield db
            db.commit()
        except BaseException:
            db.rollback()
            raise
        finally:
            db.close()

    def create_task(self, owner, task, worker, correlation, ttl_seconds=3600):
        for val in (owner,task,worker,correlation):
            policy.uuid_value(val)
        policy.require(type(ttl_seconds) is int and 0 < ttl_seconds <= 7*86400, "TTL_DENIED")
        now=utc_now()
        with self.transaction() as db:
            deny_if(db.execute("SELECT COUNT(*) FROM task").fetchone()[0] >= MAX_TASKS, "TASK_QUOTA")
            db.execute("INSERT INTO task VALUES (?,?,?,?,?,?)",(task,owner,worker,correlation,int((now+timedelta(seconds=ttl_seconds)).timestamp()),"RUNNING"))

    def _task(self, db, owner, task):
        row=db.execute("SELECT worker,correlation,expires,state FROM task WHERE id=? AND owner=?", (task,owner)).fetchone()
        policy.require(row and row[2] > utc_now().timestamp(), "TASK_DENIED")
        return row

    def put(self, owner, metadata, data):
        now=utc_now()
        policy.validate_artifact(metadata,owner,now)
        policy.require(isinstance(data,bytes) and len(data)<=MAX_ARTIFACT and len(data)==metadata["sizeBytes"]
                       and hashlib.sha256(data).hexdigest()==metadata["sha256"], "ARTIFACT_INTEGRITY")
        with self.transaction() as db:
            worker,correlation,expires,state=self._task(db,owner,metadata["taskId"])
            policy.require(state=="RUNNING" and worker==metadata["workerId"] and correlation==metadata["correlationId"]
                           and policy.utc_time(metadata["expiresAt"]).timestamp()<=expires, "TASK_BINDING_DENIED")
            used=db.execute("SELECT COALESCE(SUM(length(bytes)),0) FROM artifact").fetchone()[0]
            deny_if(used+len(data)>MAX_TOTAL,"STORE_QUOTA")
            db.execute("INSERT INTO artifact VALUES (?,?,?,?,?)",(metadata["artifactId"],metadata["taskId"],
                json.dumps(metadata,sort_keys=True),int(policy.utc_time(metadata["expiresAt"]).timestamp()),data))

    def get(self, owner, task, artifact):
        for val in (owner,task,artifact):
            policy.uuid_value(val)
        with self.transaction() as db:
            worker,correlation,expires,state=self._task(db,owner,task)
            policy.require(state!="FAILED","TASK_DENIED")
            row=db.execute("SELECT metadata,bytes FROM artifact WHERE id=? AND task=? AND expires>?",(artifact,task,utc_now().timestamp())).fetchone()
            policy.require(row,"ARTIFACT_DENIED")
            meta=json.loads(row[0]); data=row[1]
            policy.validate_artifact(meta,owner,utc_now())
            policy.require(meta["taskId"]==task and meta["artifactId"]==artifact and meta["workerId"]==worker and meta["correlationId"]==correlation
                           and len(data)==meta["sizeBytes"] and hashlib.sha256(data).hexdigest()==meta["sha256"],"ARTIFACT_INTEGRITY")
            return data

    def finish(self, owner, task, worker, success):
        policy.require(type(success) is bool,"INVALID_STATE")
        with self.transaction() as db:
            row=self._task(db,owner,task)
            policy.require(row[0]==worker and row[3]=="RUNNING","TASK_BINDING_DENIED")
            db.execute("UPDATE task SET state=? WHERE id=? AND owner=?",("COMPLETE" if success else "FAILED",task,owner))

    def purge_expired(self):
        # Trusted local maintenance only; does not delete database files or other stores.
        now=utc_now().timestamp()
        with self.transaction() as db:
            artifacts=db.execute("DELETE FROM artifact WHERE expires<=? OR task IN (SELECT id FROM task WHERE expires<=?)",(now,now)).rowcount
            tasks=db.execute("DELETE FROM task WHERE expires<=?",(now,)).rowcount
            return {"tasks":tasks,"artifacts":artifacts}
