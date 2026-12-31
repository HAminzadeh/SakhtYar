import importlib.util
import unittest
from pathlib import Path
P=Path(__file__).resolve().parents[2]/'scripts/ukg/ukg03/auto02/prepare_manifest.py'
spec=importlib.util.spec_from_file_location('prepare_manifest',P); m=importlib.util.module_from_spec(spec);spec.loader.exec_module(m)

def data():
    r='a'*40
    a=m.sha(b'a');b=m.sha(b'b')
    def f(i,k,s):
        return {'id':i,'kind':k,'symbolHash':m.sha(s.encode()),'evidence':{'path':'backend/app/src/main/resources/db/migration/V1__fixture.sql','firstLine':1,'lastLine':1,'commit':r,'sha256':'b'*64},'confidence':'SOURCE_EVIDENCE','extractor':'fixture'}
    d={'schema':'ukg03-auto01-manifest/1','revision':r,'sourceManifestHash':'c'*64,'draft':True,'publicationAllowed':False,'stages':dict.fromkeys(m.REQUIRED,'PASS'),'facts':[f(a,'SQL_TABLE_DECLARED','thing'),f(b,'SQL_COLUMN_DECLARED','thing.id')],'edges':[{'id':'d'*64,'from':b,'to':a,'kind':'BELONGS','confidence':'CANDIDATE','revision':r}]}
    d['contentHash']=m.sha(m.canonical(d));return d
class Auto02(unittest.TestCase):
    def test_artifact_manifest_deterministic(self):
        d=data();raw,bid=m.build(d,'a'*40)
        self.assertEqual((raw,bid),m.build(d,'a'*40))
        self.assertNotIn(b'thing',raw)
        self.assertIn(b'EXPECTED_TABLE',raw);self.assertIn(b'EXPECTED_MIGRATION',raw)
    def test_tamper(self):
        d=data();d['facts'][0]['kind']='X'
        with self.assertRaisesRegex(ValueError,'SOURCE_MANIFEST_HASH'):m.build(d,'a'*40)
    def test_incomplete(self):
        d=data();d.pop('contentHash');d['stages']['jacoco']='BLOCKED';d['contentHash']=m.sha(m.canonical(d))
        with self.assertRaisesRegex(ValueError,'SOURCE_STAGES_INCOMPLETE'):m.build(d,'a'*40)
    def test_revision(self):
        with self.assertRaisesRegex(ValueError,'SOURCE_MANIFEST_PROVENANCE'):m.build(data(),'e'*40)
if __name__=='__main__':unittest.main()
