from pathlib import Path as _SakhtYarPath
import sys as _sakhtyar_sys
_SAKHTYAR_PYTHON_SRC = _SakhtYarPath(__file__).resolve().parents[2]
if str(_SAKHTYAR_PYTHON_SRC) not in _sakhtyar_sys.path:
    _sakhtyar_sys.path.insert(0, str(_SAKHTYAR_PYTHON_SRC))
from pathlib import Path
import argparse, json
from sakhtyar_persian.intake import DocumentIntakeEngine
from sakhtyar_persian.source_paths import alias_corpus_path, project_root
from sakhtyar_persian.versioned_output import VersionedFileOutputStore

def main():
 p=argparse.ArgumentParser(); p.add_argument('--root',default='knowledge/raw-documents'); a=p.parse_args(); runtime_root=Path(__file__).resolve().parents[2]; repo=project_root(runtime_root); base=alias_corpus_path(repo,Path(a.root)); eng=DocumentIntakeEngine(runtime_root)
 files=sorted(base.rglob('*.pdf')); out=[]
 for i,f in enumerate(files,1):
  d=eng.inspect_pdf(f); out.append(d.__dict__); print(f'[{i}/{len(files)}] {d.status:22} pages={d.page_count:4} suspicious={len(d.suspicious_pages or []):4} {f.name}')
 report=repo/'.local/persian-intake/dry-run-v07.json'; report.parent.mkdir(parents=True,exist_ok=True); report.write_text(json.dumps(out,ensure_ascii=False,indent=2),encoding='utf-8'); VersionedFileOutputStore(runtime_root).write_json('INTAKE_DRY_RUN','documentation-laws',out,{'report':str(report)})
 from collections import Counter
 c=Counter(x['status'] for x in out); print('\nSUMMARY'); print('documents=',len(out)); [print(k,'=',v) for k,v in sorted(c.items())]; print('report=',report)
if __name__=='__main__':main()
