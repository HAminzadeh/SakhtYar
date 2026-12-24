"""First-run secret generation in an explicitly approved private directory."""
import os
from pathlib import Path
import secrets
import stat


def provision_auth(directory, root):
    directory = Path(directory)
    if not directory.is_absolute() or directory.is_symlink():
        raise ValueError('absolute private directory required')
    directory = directory.resolve(strict=True)
    if directory == root or root in directory.parents or not directory.is_dir():
        raise ValueError('private directory outside repository required')
    if os.name != 'nt' and directory.stat().st_mode & 0o077:
        raise ValueError('private directory permissions required')
    # Windows ACL must be reviewed by the operator; POSIX mode is not a Windows ACL.
    path = directory / 'knowledge.auth'
    if path.is_symlink():
        raise ValueError('secret symlink refused')
    if not path.exists():
        fd = os.open(path, os.O_CREAT | os.O_EXCL | os.O_WRONLY, 0o600)
        with os.fdopen(fd, 'w', encoding='utf-8') as f:
            f.write('neo4j/' + secrets.token_urlsafe(36))
    if not path.is_file() or (os.name != 'nt' and path.stat().st_mode & 0o077):
        raise ValueError('unsafe secret file')
    return str(path)
