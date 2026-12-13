package com.sakhtyar.knowledge.application;

import com.sakhtyar.document.intelligence.DocumentIntelligenceRules;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** Separate public-source boundary; never accepts a case ID, case job ID, or OCR-derived text. */
public final class PublicDocumentReviewBundle {
    private static final Set<String> CATEGORIES=Set.of("LAW","EDUCATION","TECHNICAL","REFERENCE","OTHER","UNCLASSIFIED");
    // This is a conservative signal, not a complete PII detector. Human attestation remains mandatory.
    private static final Pattern PRIVATE_SIGNAL=Pattern.compile("(?iu)(?:کد\\s*ملی|شماره\\s*ملی|شماره\\s*حساب|شماره\\s*کارت|رمز\\s*عبور|(?:\\b|\\+98)[0۰٠][9۹٩][0-9۰-۹٠-٩]{9}\\b|[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,})");
    private PublicDocumentReviewBundle() { }
    public record Metadata(String title,String reference,String category) {
        public Metadata {
            if(title==null||title.isBlank()||title.length()>700||reference==null||reference.isBlank()||reference.length()>1800
                ||title.indexOf(0)>=0||reference.indexOf(0)>=0||category==null||!CATEGORIES.contains(category))throw new IllegalArgumentException("PUBLIC_METADATA_INVALID");
            title=title.strip();reference=reference.strip();
            if(PRIVATE_SIGNAL.matcher(title+"\n"+reference).find())throw new IllegalArgumentException("PUBLIC_PRIVATE_SIGNAL");
        }
        @Override public String toString(){return "PublicMetadata[redacted]";}
    }
    public static byte[] build(ObjectMapper mapper,byte[] draft,String sourceSha,Metadata meta) {
        try {
            DocumentIntelligenceRules.requireHash(sourceSha);
            JsonNode n=mapper.readTree(draft);
            if(n==null||!n.isObject()||!DocumentIntelligenceRules.VERSION.equals(n.path("worker_version").asText())
                ||!"ai08-local-v1".equals(n.path("schema").asText())||!sourceSha.equals(n.path("source_sha256").asText())
                ||!"application/pdf".equals(n.path("mime").asText())||!"HUMAN_REVIEW_REQUIRED".equals(n.path("status").asText())
                ||!n.path("verified").isBoolean()||n.path("verified").asBoolean()||!n.path("publication_allowed").isBoolean()||n.path("publication_allowed").asBoolean())throw new IllegalArgumentException("PUBLIC_DRAFT_INVALID");
            JsonNode pages=n.path("pages");if(!pages.isArray()||pages.size()==0||pages.size()>100)throw new IllegalArgumentException("PUBLIC_PAGES_INVALID");
            String key="doc-"+sourceSha;
            var rows=new ArrayList<Map<String,Object>>();int expected=1;int total=0;
            for(JsonNode page:pages){
                if(!"PDF_NATIVE".equals(page.path("method").asText())||!page.path("page").isIntegralNumber()||page.path("page").asInt()!=expected||!page.path("raw").isTextual())throw new IllegalArgumentException("PUBLIC_NATIVE_PDF_REQUIRED");
                String raw=page.path("raw").asText();total+=raw.length();
                if(raw.indexOf(0)>=0||total>1_000_000||PRIVATE_SIGNAL.matcher(raw).find())throw new IllegalArgumentException("PUBLIC_PRIVATE_SIGNAL_OR_LIMIT");
                for(String part:raw.split("\\n[ \\t]*\\n")){
                    String full=part.strip();if(full.length()<12)continue;
                    if(full.length()>20000||rows.size()>=1500)throw new IllegalArgumentException("PUBLIC_SEGMENT_LIMIT");
                    int limit=full.offsetByCodePoints(0,Math.min(full.codePointCount(0,full.length()),1000));
                    String evidence=full.substring(0,limit).stripTrailing();if(evidence.length()<8)throw new IllegalArgumentException("PUBLIC_EVIDENCE_INVALID");
                    rows.add(Map.of("doc_key",key,"item_key","seg-"+expected+"-"+(rows.size()+1),"segment_type","PASSAGE",
                        "full_text",full,"evidence_quote",evidence,"page_from",expected,"page_to",expected));
                }
                expected++;
            }
            if(rows.isEmpty())throw new IllegalArgumentException("PUBLIC_NO_PASSAGES");
            // An education title/source may quote legislation; do not turn such passages into rules.
            String category=meta.category();
            if("LAW".equals(category)&&Pattern.compile("(?iu)جزوه|آموزش|تمرین|درسنامه|handout|training|tutorial").matcher(meta.title()+" "+meta.reference()).find())category="EDUCATION";
            var doc=new LinkedHashMap<String,Object>();doc.put("doc_key",key);doc.put("title",meta.title());doc.put("source_reference",meta.reference());doc.put("category",category);doc.put("source_sha256",sourceSha);doc.put("authority",null);
            var manifest=new LinkedHashMap<String,Object>();manifest.put("schema_version","sakhtyar-ai-knowledge-v1");
            manifest.put("instruction_version","ai08-public-v2"+("EDUCATION".equals(category)?"-education":""));manifest.put("source_ai","LOCAL_DETERMINISTIC");manifest.put("language","fa");manifest.put("review_policy","HUMAN_REQUIRED");
            // Map ordering in Jackson can vary across restarts. Serialize row keys in sorted order for stable archive hashes.
            var files=new LinkedHashMap<String,byte[]>();files.put("manifest.json",mapper.writeValueAsBytes(new java.util.TreeMap<>(manifest)));
            files.put("documents.jsonl",jsonl(mapper,List.of(doc)));files.put("rules.jsonl",new byte[0]);files.put("legal_segments.jsonl",jsonl(mapper,rows));
            long sum=files.values().stream().mapToLong(x->x.length).sum();if(sum>16L*1024*1024||files.values().stream().anyMatch(x->x.length>6*1024*1024))throw new IllegalArgumentException("PUBLIC_BUNDLE_LIMIT");
            var out=new ByteArrayOutputStream();try(var zip=new ZipOutputStream(out,StandardCharsets.UTF_8)){
                for(var entry:files.entrySet()){
                    var z=new ZipEntry(entry.getKey());z.setTimeLocal(LocalDateTime.of(1980,1,1,0,0));zip.putNextEntry(z);zip.write(entry.getValue());zip.closeEntry();
                }
            }
            return out.toByteArray();
        }catch(IllegalArgumentException ex){throw ex;}catch(Exception ex){throw new IllegalArgumentException("PUBLIC_BUNDLE_INVALID");}
    }
    private static byte[] jsonl(ObjectMapper mapper,List<Map<String,Object>> rows)throws java.io.IOException{
        var out=new ByteArrayOutputStream();for(var row:rows){out.write(mapper.writeValueAsBytes(new java.util.TreeMap<>(row)));out.write('\n');}return out.toByteArray();
    }
}
