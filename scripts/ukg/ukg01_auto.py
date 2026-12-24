"""One-command UKG-01 local preparation and bootstrap.

This orchestrator provisions private auth material and a local Bolt certificate,
applies a restrictive Windows ACL, validates the pinned image configuration,
then delegates container checks/startup to local_graph_bootstrap.bootstrap().
It never targets PostgreSQL and never performs a backup restore.
"""
from __future__ import annotations
import argparse, json, os, re, shutil, subprocess, sys
from pathlib import Path

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE))
from graph_private_material import provision_auth
from local_graph_bootstrap import bootstrap

def call(args, timeout=60):
    return subprocess.run(args, stdout=subprocess.PIPE, stderr=subprocess.PIPE,
                          text=True, timeout=timeout, check=True)

def private_root():
    if os.name == "nt":
        base = Path(os.environ.get("PROGRAMDATA", r"C:\ProgramData"))
    else:
        base = Path(os.environ.get("XDG_STATE_HOME", str(Path.home()/".local/state")))
    return base / "SakhtYar" / "UKG-01" / "private"

def secure_windows_acl(path: Path):
    if os.name != "nt":
        path.chmod(0o700 if path.is_dir() else 0o600)
        return
    who = call(["whoami"]).stdout.strip()
    call(["icacls", str(path), "/inheritance:r"])
    grant = f"{who}:(OI)(CI)F" if path.is_dir() else f"{who}:F"
    call(["icacls", str(path), "/grant:r", grant])
    verify_private_acl(path)

def verify_private_acl(path: Path):
    if os.name != "nt":
        if path.stat().st_mode & 0o077:
            raise RuntimeError("Private permissions too broad")
        return
    ps = "\n".join([
        "$p = $env:UKG01_ACL_VERIFY_PATH",
        "$sid = [Security.Principal.WindowsIdentity]::GetCurrent().User.Value",
        "$acl = Get-Acl -LiteralPath $p",
        "$found = $false",
        "foreach ($rule in $acl.Access) {",
        "  try {",
        "    $ruleSid = $rule.IdentityReference.Translate([Security.Principal.SecurityIdentifier]).Value",
        "    if ($ruleSid -eq $sid -and $rule.AccessControlType -eq [Security.AccessControl.AccessControlType]::Allow -and (($rule.FileSystemRights -band [Security.AccessControl.FileSystemRights]::FullControl) -eq [Security.AccessControl.FileSystemRights]::FullControl)) { $found = $true }",
        "  } catch {}",
        "}",
        "if (-not $found) { throw 'Current-user FullControl ACE not found' }",
        "Write-Output 'ACL_SID_VERIFIED'",
    ])
    verify_env = dict(os.environ)
    verify_env["UKG01_ACL_VERIFY_PATH"] = str(path)
    result = subprocess.run(
        ["powershell.exe", "-NoProfile", "-NonInteractive", "-Command", ps],
        stdout=subprocess.PIPE, stderr=subprocess.PIPE, text=True,
        timeout=30, env=verify_env
    )
    if result.returncode != 0 or "ACL_SID_VERIFIED" not in result.stdout:
        raise RuntimeError("Windows ACL SID verification failed")

def ensure_openssl(configured: str) -> str:
    # Use an explicitly configured executable or an executable already on PATH.
    found = shutil.which(configured) or shutil.which("openssl")
    if found:
        return found

    if os.name == "nt":
        roots = [Path(os.environ.get("ProgramFiles", r"C:\Program Files")) / "Git",
                 Path(os.environ.get("ProgramFiles(x86)", r"C:\Program Files (x86)")) / "Git"]
        git = shutil.which("git")
        if git:
            roots.extend(Path(git).resolve().parents)
        for root in roots:
            for relative in ("mingw64/bin/openssl.exe", "usr/bin/openssl.exe"):
                candidate = root / relative
                if not candidate.is_file():
                    continue
                try:
                    version = call([str(candidate), "version"], timeout=15)
                except (OSError, subprocess.SubprocessError):
                    continue
                if version.stdout.startswith("OpenSSL "):
                    print("[UKG-01] Reusing Git OpenSSL: " + version.stdout.strip(), flush=True)
                    return str(candidate)

    if os.name != "nt":
        raise RuntimeError("OpenSSL is missing; install it with the platform package manager")

    winget = shutil.which("winget")
    if not winget:
        raise RuntimeError("OpenSSL is missing and winget is unavailable")

    print("[UKG-01] OpenSSL not found; installing ShiningLight.OpenSSL.Light...", flush=True)
    result = subprocess.run(
        [
            winget, "install", "--id", "ShiningLight.OpenSSL.Light",
            "--exact", "--silent",
            "--accept-package-agreements", "--accept-source-agreements",
        ],
        timeout=900,
    )
    if result.returncode != 0:
        raise RuntimeError(
            "Automatic OpenSSL installation failed (winget exit "
            + str(result.returncode) + ")"
        )

    # Refresh PATH for this process from machine/user environment registry.
    try:
        import winreg
        paths = []
        for hive, subkey in (
            (winreg.HKEY_LOCAL_MACHINE,
             r"SYSTEM\CurrentControlSet\Control\Session Manager\Environment"),
            (winreg.HKEY_CURRENT_USER, r"Environment"),
        ):
            try:
                with winreg.OpenKey(hive, subkey) as key:
                    value, _ = winreg.QueryValueEx(key, "Path")
                    paths.extend(value.split(";"))
            except OSError:
                pass
        paths.extend([
            r"C:\Program Files\OpenSSL-Win64\bin",
            r"C:\Program Files (x86)\OpenSSL-Win32\bin",
            os.environ.get("PATH", ""),
        ])
        os.environ["PATH"] = os.pathsep.join(
            os.path.expandvars(p.strip().strip('"'))
            for p in paths if p and p.strip()
        )
    except ImportError:
        pass

    found = shutil.which("openssl")
    if not found:
        raise RuntimeError(
            "winget completed but openssl.exe is not visible; reopen PowerShell "
            "and retry Bootstrap"
        )

    version = subprocess.run(
        [found, "version"], stdout=subprocess.PIPE,
        stderr=subprocess.STDOUT, text=True, timeout=30,
    )
    if version.returncode != 0:
        raise RuntimeError("Installed OpenSSL failed its version check")
    print("[UKG-01] OpenSSL ready: " + version.stdout.strip())
    return found

def ensure_tls(tls_dir: Path, openssl: str):
    tls_dir.mkdir(parents=True, exist_ok=True)
    key, cert = tls_dir/"private.key", tls_dir/"public.crt"
    if key.exists() or cert.exists():
        if not key.is_file() or not cert.is_file() or key.is_symlink() or cert.is_symlink():
            raise RuntimeError("existing TLS material is incomplete or unsafe; refusing replacement")
        if key.stat().st_size == 0 or cert.stat().st_size == 0:
            raise RuntimeError("existing TLS material is empty; refusing replacement")
        return "EXISTING_TLS_REUSED"
    if not shutil.which(openssl):
        raise RuntimeError("OpenSSL is required for first-run TLS generation; install OpenSSL and retry")
    # Self-signed local certificate for the in-container localhost Bolt probe.
    # It is not a public/client trust chain and does not establish external CA trust.
    call([openssl, "req", "-x509", "-newkey", "rsa:3072", "-sha256",
          "-nodes", "-keyout", str(key), "-out", str(cert), "-days", "825",
          "-subj", "/CN=localhost",
          "-addext", "subjectAltName=DNS:localhost,IP:127.0.0.1"])
    return "GENERATED_SELF_SIGNED_LOCAL_TLS"

def load_config(path: Path):
    data = json.loads(path.read_text(encoding="utf-8"))
    image = data.get("neo4j_image", "")
    if not re.fullmatch(r"(?:docker\.io/library/)?neo4j:[\w.-]+@sha256:[0-9a-f]{64}", image):
        raise RuntimeError("config/ukg01/approved-images.json must contain an approved digest-pinned Neo4j image")
    return image

def write_startup_record(private, image, status, tls_status):
    from datetime import datetime, timezone
    import tempfile
    record = dict(schema=1, image=image, status=status, tls=tls_status,
                  timestamp=datetime.now(timezone.utc).isoformat())
    with tempfile.NamedTemporaryFile(mode="w", encoding="utf-8", dir=private, delete=False) as f:
        temp = Path(f.name)
        json.dump(record, f)
    try:
        secure_windows_acl(temp)
        os.replace(temp, private / "startup.json")
    finally:
        temp.unlink(missing_ok=True)

def main():
    p = argparse.ArgumentParser()
    p.add_argument("--root", type=Path, default=Path(__file__).resolve().parents[2])
    p.add_argument("--config", type=Path)
    p.add_argument("--openssl", default="openssl")
    args = p.parse_args()
    repo = args.root.resolve()
    cfg = args.config or repo/"config/ukg01/approved-images.json"
    try:
        image = load_config(cfg)
        private = Path(os.environ.get("UKG01_PRIVATE_DIR", str(private_root()))).resolve()
        private.mkdir(parents=True, exist_ok=True)
        if repo == private or repo in private.parents:
            raise RuntimeError("private directory must be outside repository")
        secure_windows_acl(private)
        auth = Path(provision_auth(private, repo))
        secure_windows_acl(auth)
        tls = private/"tls"
        tls.mkdir(exist_ok=True)
        secure_windows_acl(tls)
        openssl_executable = args.openssl if (tls/"private.key").exists() or (tls/"public.crt").exists() else ensure_openssl(args.openssl)
        tls_status = ensure_tls(tls, openssl_executable)
        for f in (tls/"private.key", tls/"public.crt"):
            secure_windows_acl(f)
        env = dict(os.environ)
        env.update({
            "UKG01_PRIVATE_DIR": str(private),
            "UKG01_KNOWLEDGE_AUTH_FILE": str(auth),
            "UKG01_KNOWLEDGE_TLS_DIR": str(tls),
            "UKG01_NEO4J_IMAGE": image,
        })
        # local_graph_bootstrap.bootstrap reads os.environ internally.
        os.environ.update(env)
        status = bootstrap(repo, os.environ)
        write_startup_record(private, image, status, tls_status)
        print("[UKG-01] PRIVATE_MATERIAL=READY")
        print(f"[UKG-01] TLS={tls_status}")
        print(f"[UKG-01] BOOTSTRAP={status}")
        print("[UKG-01] PostgreSQL was not modified; no archive restore was executed.")
        return 0
    except Exception as exc:
        print(f"[UKG-01] BLOCKED: {type(exc).__name__}: {exc}", file=sys.stderr)
        print("[UKG-01] No PostgreSQL operation or restore was executed.", file=sys.stderr)
        return 2

if __name__ == "__main__":
    raise SystemExit(main())
