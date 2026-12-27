"""Fail-closed private-material checks; no ACL changes during verification."""
import json
import os
from pathlib import Path
import stat
import subprocess

ACL_SCRIPT = r"""
$ErrorActionPreference = 'Stop'
$p = $env:UKG01_ACL_VERIFY_PATH
$sid = [Security.Principal.WindowsIdentity]::GetCurrent().User.Value
$a = Get-Acl -LiteralPath $p
$owner = $a.GetOwner([Security.Principal.SecurityIdentifier]).Value
$rules = @($a.GetAccessRules($true,$true,[Security.Principal.SecurityIdentifier]) | ForEach-Object {
  [ordered]@{sid=$_.IdentityReference.Value; type=$_.AccessControlType.ToString();
    rights=[int64]$_.FileSystemRights; inherited=[bool]$_.IsInherited}
})
[ordered]@{sid=$sid;owner=$owner;protected=[bool]$a.AreAccessRulesProtected;rules=$rules} | ConvertTo-Json -Compress -Depth 5
"""
FULL_CONTROL = 2032127


def require(ok, message):
    if not ok:
        raise RuntimeError(message)


def verify_acl_descriptor(d):
    """Only current SID may have an Allow ACE; reject all foreign/deny/inherited ACEs."""
    sid = d.get("sid")
    require(isinstance(sid, str) and sid.startswith("S-1-"), "ACL current SID missing")
    require(d.get("owner") == sid and d.get("protected") is True, "ACL owner or inheritance not approved")
    rules = d.get("rules")
    require(isinstance(rules, list) and bool(rules), "ACL rules missing")
    for rule in rules:
        require(rule.get("sid") == sid and rule.get("type") == "Allow"
                and rule.get("inherited") is False
                and isinstance(rule.get("rights"), int), "Unexpected ACL principal or rule")
    require(any(r["rights"] & FULL_CONTROL == FULL_CONTROL for r in rules), "Current SID FullControl missing")


def safe_path(path):
    p = Path(path).absolute()
    for item in (p, *p.parents):
        s = item.lstat()
        require(not item.is_symlink() and not (getattr(s, "st_file_attributes", 0) & 0x400),
                "Private path symlink or reparse point refused")
    return p


def verify_private(path):
    p = safe_path(path)
    if os.name == "nt":
        env = dict(os.environ, UKG01_ACL_VERIFY_PATH=str(p))
        result = subprocess.run(["powershell.exe", "-NoProfile", "-NonInteractive", "-Command", ACL_SCRIPT],
                                env=env, text=True, capture_output=True, timeout=30, check=True)
        verify_acl_descriptor(json.loads(result.stdout))
    else:
        s = p.stat()
        require(s.st_uid == os.getuid() and not (s.st_mode & 0o077), "Private ownership or mode not approved")
        require(stat.S_ISDIR(s.st_mode) or stat.S_ISREG(s.st_mode), "Private material type refused")
    return p


def verify_material(private, repo):
    private = safe_path(private)
    root = Path(repo).resolve()
    require(private != root and root not in private.parents, "Private material inside repository")
    tls = private / "tls"
    for p in (private, private / "knowledge.auth", tls, tls / "private.key", tls / "public.crt"):
        verify_private(p)
    require(private.is_dir() and tls.is_dir(), "Private directory invalid")
    for p in (private / "knowledge.auth", tls / "private.key", tls / "public.crt"):
        require(p.is_file() and p.stat().st_size > 0, "Private file missing or empty")
