from pathlib import Path
import subprocess, tempfile
root=Path(__file__).resolve().parents[2]
base=root/'backend/modules/knowledge/src'
pkg='java/com/sakhtyar/knowledge/ukg'
with tempfile.TemporaryDirectory(prefix='ukg02-snapshot-') as tmp:
    subprocess.run(['javac','--release','21','-d',tmp,str(base/'main'/pkg/'GraphCore.java'),str(base/'main'/pkg/'GraphSnapshots.java'),str(base/'test'/pkg/'GraphSnapshotsSmoke.java')],check=True,timeout=60)
    subprocess.run(['java','-cp',tmp,'com.sakhtyar.knowledge.ukg.GraphSnapshotsSmoke'],check=True,timeout=30)
