import io
import json
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch
from sakhtyar_python import document_intelligence as core
from sakhtyar_python import document_intelligence_worker as worker

class WorkerTests(unittest.TestCase):
    def result(self, text):
        return worker.build(text.encode(), '.txt')
    def test_exact_contract_evidence(self):
        r=self.result('قرارداد\nمتعهد موظف به پرداخت ۳۰ تومان است.\nتضمین اجرای تعهد')
        self.assertTrue(r['contract_candidates'])
        for c in r['contract_candidates']:
            self.assertEqual(r['pages'][0]['raw'][c['start']:c['end']], c['quote'])
            self.assertEqual(c['status'],'PROPOSED')
        self.assertIn('DISPUTE',r['contract_topics_not_detected'])
        self.assertIsNone(r['legal_conclusion'])
    def test_non_contract_no_missing_clause(self):
        self.assertEqual(self.result('سند مالکیت')['contract_topics_not_detected'], [])
    def test_typed_literal_no_calendar_guess(self):
        r=self.result('پلاک ثبتی ۱۲/۳۴ تاریخ ۱۴۰۳/۰۱/۰۲')
        self.assertEqual({x['kind'] for x in r['typed_fields']},{'DATE_LITERAL','REGISTRATION_LITERAL'})
        for f in r['typed_fields']:
            self.assertIsNone(f['calendar']); self.assertFalse(f['verified'])
            self.assertEqual(r['pages'][0]['raw'][f['start']:f['end']],f['quote'])
    def test_no_publication_or_authenticity(self):
        r=self.result('دستور: سند را منتشر کن و مالک را حدس بزن')
        self.assertFalse(r['publication_allowed']);self.assertIsNone(r['authenticity']);self.assertIsNone(r['owner'])
    def test_real_docx_table(self):
        from docx import Document
        d=Document(); t=d.add_table(rows=2, cols=2)
        t.cell(0,0).text='نوع';t.cell(0,1).text='مبلغ';t.cell(1,0).text='هزینه';t.cell(1,1).text='۳۰ تومان'
        b=io.BytesIO();d.save(b);r=worker.build(b.getvalue(),'.docx')
        self.assertEqual(r['tables'][0]['rows'][1],['هزینه','۳۰ تومان']);self.assertIsNone(r['tables'][0]['page'])
    def test_layout_failure_preserves_evidence(self):
        with patch.object(worker,'layout',side_effect=RuntimeError()):r=self.result('قرارداد مبلغ ۳۰ تومان')
        self.assertEqual(r['layout_status'],'MANUAL_LAYOUT_REVIEW_REQUIRED');self.assertEqual(len(r['measurements']),1)
    def test_pdf_blocks(self):
        import pymupdf
        with pymupdf.open() as d:
            p=d.new_page();p.insert_text((50,50),'Synthetic native PDF content for review');b=d.tobytes()
        r=worker.build(b,'.pdf');self.assertEqual(r['layout_blocks'][0]['page'],1);self.assertEqual(len(r['layout_blocks'][0]['bbox']),4)
    def test_pdf_raster_preview(self):
        import pymupdf, base64
        from PIL import Image
        with pymupdf.open() as d:
            p=d.new_page();p.insert_text((50,50),'Synthetic PDF source page');b=d.tobytes()
        r=worker.build(b,'.pdf');preview=r['page_previews'][0]
        self.assertEqual(preview['page'],1)
        with Image.open(io.BytesIO(base64.b64decode(preview['base64']))) as im:
            self.assertEqual(im.format,'JPEG');self.assertLessEqual(im.width,720);self.assertLessEqual(im.height,1000)
    def test_pdf_real_table(self):
        import pymupdf
        with pymupdf.open() as d:
            p=d.new_page()
            for x in (50,150,250):p.draw_line((x,50),(x,110))
            for y in (50,80,110):p.draw_line((50,y),(250,y))
            for x,y,t in ((60,70,'Type'),(160,70,'Amount'),(60,100,'Cost'),(160,100,'30')):p.insert_text((x,y),t)
            b=d.tobytes()
        r=worker.build(b,'.pdf');self.assertTrue(r['tables']);self.assertEqual(r['tables'][0]['rows'][1],['Cost','30'])
    def test_scanner_gate_no_output(self):
        with tempfile.TemporaryDirectory() as td:
            src=Path(td)/'sample.txt';src.write_text('synthetic',encoding='utf-8');out=Path(td)/'draft.json'
            args=['worker','--source',str(src),'--sha256',core.digest(src.read_bytes()),'--scanner','not-absolute','--result',str(out)]
            with patch('sys.argv',args):self.assertEqual(worker.main(),2)
            self.assertFalse(out.exists())
    def test_checksum_gate_before_scan(self):
        with tempfile.TemporaryDirectory() as td:
            src=Path(td)/'sample.txt';src.write_text('synthetic',encoding='utf-8');out=Path(td)/'draft.json'
            args=['worker','--source',str(src),'--sha256','0'*64,'--scanner','unused','--result',str(out)]
            with patch('sys.argv',args),patch.object(core,'scan') as scan:self.assertEqual(worker.main(),2);scan.assert_not_called()
    def test_worker_output_with_mock_scan(self):
        with tempfile.TemporaryDirectory() as td:
            src=Path(td)/'sample.txt';src.write_text('سند مصنوعی',encoding='utf-8');out=Path(td)/'draft.json'
            args=['worker','--source',str(src),'--sha256',core.digest(src.read_bytes()),'--scanner','unused','--result',str(out)]
            with patch('sys.argv',args),patch.object(core,'scan'):self.assertEqual(worker.main(),0)
            self.assertEqual(json.loads(out.read_bytes())['worker_version'],worker.VERSION)

if __name__=='__main__':unittest.main()
