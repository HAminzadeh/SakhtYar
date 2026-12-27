"""Compile and execute independent domain checks without Maven or databases."""
from pathlib import Path
import subprocess
import tempfile
root = Path(__file__).resolve().parents[2]
module = root / 'backend/modules/knowledge/src'
with tempfile.TemporaryDirectory(prefix='ukg02-domain-') as out:
    files = [module / 'main/java/com/sakhtyar/knowledge/ukg/GraphCore.java', module / 'test/java/com/sakhtyar/knowledge/ukg/GraphCoreSmoke.java']
    subprocess.run(['javac', '-d', out, *map(str, files)], check=True, timeout=60)
    subprocess.run(['java', '-cp', out, 'com.sakhtyar.knowledge.ukg.GraphCoreSmoke'], check=True, timeout=30)
