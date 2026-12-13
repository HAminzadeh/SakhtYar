package com.sakhtyar.knowledge.rag;

import java.lang.reflect.Proxy;
import java.math.BigDecimal;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.PreparedStatementSetter;
import org.springframework.jdbc.core.RowMapper;
import static com.sakhtyar.knowledge.rag.RagTestFixture.*;

/** Tests actual SQL binding and ResultSet mapping with a synthetic JDBC boundary, not a live PostgreSQL test. */
class Ai06PublishedRuleReaderTest {
    private static class Probe extends JdbcTemplate {
        final Map<Integer,Object> params=new TreeMap<>();
        final Map<String,Object> row=new HashMap<>();
        int timeout,maxRows,calls;
        String sql;
        boolean noRows;
        @Override public <T> List<T> query(String sql,PreparedStatementSetter setter,RowMapper<T> mapper){
            this.sql=sql;calls++;params.clear();
            PreparedStatement ps=(PreparedStatement)Proxy.newProxyInstance(getClass().getClassLoader(),new Class<?>[]{PreparedStatement.class},(p,m,a)->{
                switch(m.getName()){
                    case "setQueryTimeout" -> timeout=(int)a[0];
                    case "setMaxRows" -> maxRows=(int)a[0];
                    case "setObject","setString","setTimestamp" -> params.put((Integer)a[0],a[1]);
                    default -> throw new AssertionError("Unexpected JDBC method "+m.getName());
                }return null;
            });
            ResultSet rs=(ResultSet)Proxy.newProxyInstance(getClass().getClassLoader(),new Class<?>[]{ResultSet.class},(p,m,a)->{
                Object v=row.get(String.valueOf(a[0]));
                return switch(m.getName()){
                    case "getObject","getString","getBigDecimal","getTimestamp" -> v;
                    case "getInt" -> v==null?0:((Number)v).intValue();
                    default -> throw new AssertionError("Unexpected mapping method "+m.getName());
                };
            });
            try {setter.setValues(ps);return noRows?List.of():List.of(mapper.mapRow(rs,0));}
            catch(SQLException ex){throw new AssertionError(ex);}
        }
        Probe fixture(){
            var c=floors();var r=c.review();var s=c.source();
            row.put("release_id",c.releaseId());row.put("knowledge_version_id",c.knowledgeVersionId());row.put("rule_id",c.ruleId());
            row.put("release_status",c.releaseStatus());row.put("version_status",c.versionStatus());row.put("source_snapshot_hash",c.releaseHash());row.put("published_at",Timestamp.from(c.publishedAt()));
            row.put("rule_status",r.ruleStatus());row.put("decision",r.decision());row.put("category",r.category());row.put("subject_code",r.subjectCode());row.put("verified_operator",r.operator());row.put("rule_operator",r.ruleOperator());row.put("numeric_value",r.value());row.put("unit_code",r.unit());
            row.put("scope_country",r.country());row.put("scope_city",r.city());row.put("scope_district",r.district());row.put("valid_from",r.validFrom());row.put("valid_to",r.validTo());row.put("rule_from",r.ruleFrom());row.put("rule_to",r.ruleTo());row.put("reviewed_at",Timestamp.from(r.reviewedAt()));
            row.put("node_id",s.nodeId());row.put("parent_node_id",s.parentNodeId());row.put("artifact_id",s.artifactId());row.put("document_id",s.documentId());row.put("approved_document_id",s.approvedDocumentId());row.put("document_sha256",s.documentSha256());row.put("approved_sha256",s.approvedSha256());row.put("artifact_sha256",s.artifactSha256());row.put("page_from",s.pageFrom());row.put("page_to",s.pageTo());row.put("approved_page",s.approvedPage());row.put("document_pages",s.documentPages());row.put("document_from",s.documentFrom());row.put("document_to",s.documentTo());row.put("node_type",s.nodeType());row.put("evidence_text",s.text());return this;
        }
    }
    @Test void bindsAllScopeParametersAndMapsCanonicalEvidence(){Ai06RagServiceTest.inContext(()->{Ai06RagServiceTest.admin();Probe jdbc=new Probe().fixture();var q=request("طبقه");var rows=new PublishedRuleReader(jdbc).read(q,DATE,NOW);equal(List.of(floors()),rows);equal(9,jdbc.params.size());equal(RELEASE,jdbc.params.get(1));equal(Timestamp.from(NOW),jdbc.params.get(2));equal("IR",jdbc.params.get(3));equal("شهر آزمون",jdbc.params.get(4));equal("منطقه 1",jdbc.params.get(5));for(int i=6;i<=9;i++)equal(DATE,jdbc.params.get(i));equal(5,jdbc.timeout);equal(501,jdbc.maxRows);check(!jdbc.sql.contains(q.question()));});}
    @Test void sqlHasAdmissionBeforeBound(){String sql=PublishedRuleReader.SQL;for(String required:List.of("rel.status='PUBLISHED'","kv.status='PUBLISHED'","r.status='VERIFIED'","rv.decision='APPROVED'","dc.category='LAW'","d.id=rv.source_document_id and d.sha256=rv.source_sha256","x.compatibility_status is distinct from 'COMPATIBLE'","rv.valid_from<=?","rv.valid_to>=?","d.effective_from<=?","d.effective_to>=?","upper(btrim(rv.scope_country))=?","lower(btrim(rv.scope_city))=lower(?)","lower(btrim(rv.scope_district))=lower(?)","parent.artifact_id=n.artifact_id","rv.reviewed_at<=rel.published_at")){check(sql.contains(required));check(sql.indexOf(required)<sql.indexOf("limit 501"));}check(!sql.contains("select r.*"));check(!sql.contains("canonical_path"));check(!sql.contains("storage_uri"));}
    @Test void missingDistrictBindsEmptyNotWildcard(){Ai06RagServiceTest.inContext(()->{Ai06RagServiceTest.admin();Probe p=new Probe();p.noRows=true;new PublishedRuleReader(p).read(new RagRequest(RELEASE,"IR","شهر آزمون",null,"طبقه",5,null),DATE,NOW);equal("",p.params.get(5));});}
    @Test void extensionProbeDoesNotExecuteDdl(){Ai06RagServiceTest.inContext(()->{Ai06RagServiceTest.admin();Probe p=new Probe();p.row.put("1","0.8.0");equal(Optional.of("0.8.0"),new PublishedRuleReader(p).vectorExtensionVersion());equal("select extversion from pg_extension where extname='vector'",p.sql);equal(0,p.params.size());equal(5,p.timeout);});}
    @Test void extensionAbsentAndInvalidAreDistinct(){Ai06RagServiceTest.inContext(()->{Ai06RagServiceTest.admin();Probe p=new Probe();p.noRows=true;equal(Optional.empty(),new PublishedRuleReader(p).vectorExtensionVersion());p.noRows=false;p.row.put("1","bad version");throwsType(IllegalStateException.class,()->new PublishedRuleReader(p).vectorExtensionVersion());});}
    @Test void directReaderCannotBypassAdmission(){Ai06RagServiceTest.inContext(()->{Probe p=new Probe();var reader=new PublishedRuleReader(p);throwsType(AccessDeniedException.class,()->reader.read(request("طبقه"),DATE,NOW));throwsType(AccessDeniedException.class,reader::vectorExtensionVersion);equal(0,p.calls);});}
}
