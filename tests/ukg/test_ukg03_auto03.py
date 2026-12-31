import importlib.util
import unittest
from pathlib import Path
import test_ukg03_auto02 as old
m=old.m
class Auto03(unittest.TestCase):
    def rehash(self,d):
        d.pop('contentHash',None);d['contentHash']=m.sha(m.canonical(d));return d
    def test_evidence(self):
        d=old.data(); raw,_=m.build(d,'a'*40)
        text=raw.decode();self.assertTrue(text.startswith('UKG03-AUTO03-MANIFEST/2\t'))
        rows=[l.split('\t') for l in text.splitlines()[1:] if l.startswith('F\t')]
        detailed=[r for r in rows if len(r)==11];self.assertEqual(len(detailed),2)
        self.assertEqual(detailed[0][7],'b'*64)
        self.assertNotIn('backend/app',text)
    def test_multiple_witnesses_and_bounds(self):
        d=old.data();d['edges'].append({**d['edges'][0],'id':'e'*64})
        raw,_=m.build(self.rehash(d),'a'*40)
        edge=[r.split('\t') for r in raw.decode().splitlines() if '\tBELONGS\t' in r][0]
        self.assertEqual(len(edge[5].split(',')),2)
        for i in range(16):d['edges'].append({**d['edges'][0],'id':m.sha(str(i).encode())})
        with self.assertRaisesRegex(ValueError,'EDGE_EVIDENCE_LIMIT'):m.build(self.rehash(d),'a'*40)
    def test_invalid_line(self):
        d=old.data();d['facts'][0]['evidence']['lastLine']=0
        with self.assertRaisesRegex(ValueError,'EVIDENCE_LINES'):m.build(self.rehash(d),'a'*40)
