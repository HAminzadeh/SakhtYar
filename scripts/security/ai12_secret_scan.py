"""High-confidence, scoped, tracked-source scan; no matched text, credential value or network."""
import argparse
import pathlib
import re
import subprocess
import sys

RULES = {
    'PRIVATE_KEY': re.compile(rb'-----BEGIN (?:RSA |EC |OPENSSH |DSA |ENCRYPTED )?PRIVATE KEY-----'),
    'GITHUB_TOKEN': re.compile(rb'\bgh[pousr]_[A-Za-z0-9]{30,}\b'),
    'AWS_ACCESS_KEY': re.compile(rb'\b(?:AKIA|ASIA)[A-Z0-9]{16}\b'),
    'MODEL_KEY': re.compile(rb'\bsk-(?:proj-|ant-)?[A-Za-z0-9_-]{30,}\b'),
}

def scan(root: pathlib.Path):
    raw = subprocess.check_output(['git', '-C', str(root), 'ls-files', '-z'])
    count = 0
    failures = 0
    for name in raw.decode('utf-8', 'strict').split('\0'):
        if not name:
            continue
        p = pathlib.PurePosixPath(name)
        if p.is_absolute() or '..' in p.parts:
            raise ValueError('invalid tracked path')
        if not ((name.startswith('backend/') and '/src/main/' in name) or name.startswith(('frontend/src/', 'deployment/', 'docker/', '.github/workflows/')) or name in ('docker-compose.yml','docker-compose.yaml')):
            continue
        if p.suffix.lower() not in {'.java','.ts','.tsx','.js','.mjs','.json','.xml','.yaml','.yml','.properties','.env','.sql','.pem','.key','.sh','.ps1'}:
            continue
        file = root / p
        if file.is_symlink() or not file.is_file() or file.resolve() != file.absolute():
            raise ValueError('non-regular tracked source')
        if file.stat().st_size > 4*1024*1024:
            print('UNSCANNED_OVERSIZE',name);failures+=1;continue
        count += 1
        for num,line in enumerate(file.read_bytes().splitlines(),1):
            for code,pattern in RULES.items():
                if pattern.search(line):
                    print(f'{code} {name}:{num}');failures+=1
    print(f'AI12_SCOPED_SECRET_SCAN files={count} findings_or_unscanned={failures} scope=tracked-runtime-source')
    return 0 if count and not failures else 2

if __name__ == '__main__':
    parser=argparse.ArgumentParser();parser.add_argument('--root',required=True,type=pathlib.Path);args=parser.parse_args()
    try: sys.exit(scan(args.root.resolve()))
    except (OSError,ValueError,subprocess.CalledProcessError): print('AI12_SCOPED_SECRET_SCAN_ERROR');sys.exit(2)
