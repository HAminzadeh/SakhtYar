"""Resolve only the known corpus relocation, not arbitrary stale filenames."""
from pathlib import Path


def project_root(start: Path) -> Path:
    base = start.resolve()
    for candidate in (base, *base.parents):
        if (candidate / 'backend').is_dir() and (candidate / 'frontend').is_dir():
            return candidate
    return base


def alias_corpus_path(repo: Path, value: Path) -> Path:
    """Physical path for the exact old corpus root; other paths retain their meaning."""
    root = repo.resolve()
    legacy = root / 'DocumentationOfLawsAndRegulations'
    current = root / 'knowledge' / 'raw-documents'
    requested = (root / value).absolute()
    if '..' in requested.parts:
        raise ValueError('Parent traversal in corpus path')
    if requested.is_relative_to(legacy) and current.is_dir():
        if legacy.exists() or legacy.is_symlink():
            raise ValueError('Ambiguous old/new corpus roots')
        mapped = (current / requested.relative_to(legacy)).resolve()
        if not mapped.is_relative_to(current.resolve()) or not mapped.is_relative_to(root):
            raise ValueError('Corpus alias escapes repository')
        return mapped
    return requested.resolve()
