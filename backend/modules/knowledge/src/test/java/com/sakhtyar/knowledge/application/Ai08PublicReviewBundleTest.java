package com.sakhtyar.knowledge.application;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipInputStream;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;
import static org.junit.jupiter.api.Assertions.*;
class Ai08PublicReviewBundleTest {
    private final JsonMapper mapper=JsonMapper.builder().build();private final String sha="a".repeat(64);
    private final PublicDocumentReviewBundle.Metadata meta=new PublicDocumentReviewBundle.Metadata("جزوه آموزشی مصنوعی","مرجع عمومی نمونه","LAW");
    private byte[] draft(String method,String text){return mapper.writeValueAsBytes(Map.of("schema","ai08-local-v1","worker_version","ai08-review-v2","source_sha256",sha,"mime","application/pdf","status","HUMAN_REVIEW_REQUIRED","verified",false,"publication_allowed",false,"pages",List.of(Map.of("method",method,"page",1,"raw",text))));}
    @Test void exactFourFilesAndNoRules()throws Exception{byte[] raw=draft("PDF_NATIVE","ماده ۱ متن آموزشی مصنوعی برای بازبینی");byte[] archive=PublicDocumentReviewBundle.build(mapper,raw,sha,meta);Map<String,byte[]> files=new HashMap<>();try(var z=new ZipInputStream(new ByteArrayInputStream(archive),StandardCharsets.UTF_8)){for(var e=z.getNextEntry();e!=null;e=z.getNextEntry())files.put(e.getName(),z.readAllBytes());}assertEquals(java.util.Set.of("manifest.json","documents.jsonl","rules.jsonl","legal_segments.jsonl"),files.keySet());assertEquals(0,files.get("rules.jsonl").length);assertEquals("EDUCATION",mapper.readTree(files.get("documents.jsonl")).path("category").asText());var item=mapper.readTree(files.get("legal_segments.jsonl"));assertTrue(item.path("full_text").asText().contains(item.path("evidence_quote").asText()));assertEquals(1,item.path("page_from").asInt());assertArrayEquals(archive,PublicDocumentReviewBundle.build(mapper,raw,sha,meta));}
    @Test void rejectOcr(){assertThrows(IllegalArgumentException.class,()->PublicDocumentReviewBundle.build(mapper,draft("OCR","متن OCR مصنوعی قابل بررسی"),sha,meta));}
    @Test void rejectPrivateSignal(){assertThrows(IllegalArgumentException.class,()->PublicDocumentReviewBundle.build(mapper,draft("PDF_NATIVE","کد ملی نمونه مصنوعی ۱۲۳۴۵۶۷۸۹۰"),sha,meta));}
    @Test void rejectMismatchedHash(){assertThrows(IllegalArgumentException.class,()->PublicDocumentReviewBundle.build(mapper,draft("PDF_NATIVE","متن آموزشی مصنوعی برای بررسی"),"b".repeat(64),meta));}
    @Test void rejectMissingMetadata(){assertThrows(IllegalArgumentException.class,()->new PublicDocumentReviewBundle.Metadata("","reference","LAW"));}
}
