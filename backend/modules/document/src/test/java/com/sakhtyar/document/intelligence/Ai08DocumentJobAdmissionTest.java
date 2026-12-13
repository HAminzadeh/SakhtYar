package com.sakhtyar.document.intelligence;

import com.sakhtyar.audit.application.AuditService;
import com.sakhtyar.casefile.application.CaseAccessService;
import com.sakhtyar.casefile.domain.CaseEntity;
import com.sakhtyar.casefile.domain.CaseRepository;
import com.sakhtyar.document.application.DocumentService;
import com.sakhtyar.document.domain.DocumentEntity;
import com.sakhtyar.document.domain.DocumentRepository;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.json.JsonMapper;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class Ai08DocumentJobAdmissionTest {
    private final DocumentRepository documents=mock(DocumentRepository.class);
    private final CaseRepository cases=mock(CaseRepository.class);
    private final CaseAccessService access=mock(CaseAccessService.class);
    private final DocumentIntelligenceJobStore jobs=mock(DocumentIntelligenceJobStore.class);
    private final DocumentIntelligenceProcess process=mock(DocumentIntelligenceProcess.class);
    private final UUID doc=UUID.randomUUID(),caseId=UUID.randomUUID();
    private final String hash="a".repeat(64);
    private DocumentIntelligenceJobService service;
    @BeforeEach void setup(){service=make(false);}
    @AfterEach void cleanup(){service.stop();SecurityContextHolder.clearContext();}
    @SuppressWarnings("unchecked") private DocumentIntelligenceJobService make(boolean enabled){return new DocumentIntelligenceJobService(documents,cases,access,mock(DocumentService.class),jobs,process,mock(AuditService.class),mock(TransactionTemplate.class),JsonMapper.builder().build(),mock(ObjectProvider.class),enabled,"");}
    private void login(String... permissions){SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken("alice",null,AuthorityUtils.createAuthorityList(permissions)));}
    private CaseEntity realCase(){var d=mock(DocumentEntity.class);var c=mock(CaseEntity.class);when(d.getId()).thenReturn(doc);when(d.getCaseId()).thenReturn(caseId);when(d.getSha256()).thenReturn(hash);when(d.getContentType()).thenReturn("application/pdf");when(d.getSizeBytes()).thenReturn(100L);when(documents.findById(doc)).thenReturn(Optional.of(d));when(cases.findById(caseId)).thenReturn(Optional.of(c));when(c.getDataScope()).thenReturn("REAL");return c;}
    @Test void anonymousDeniedBeforeRepository(){assertThrows(ResponseStatusException.class,()->service.status(doc));verifyNoInteractions(documents,jobs,process);}
    @Test void testerDeniedBeforeRepository(){login("DOCUMENT_READ","DOCUMENT_WRITE","ROLE_TESTER");assertThrows(ResponseStatusException.class,()->service.status(doc));verifyNoInteractions(documents,jobs,process);}
    @Test void missingDocumentRead(){login("CASE_READ");assertThrows(ResponseStatusException.class,()->service.status(doc));verifyNoInteractions(documents,jobs,process);}
    @Test void writeRequiresDocumentWrite(){login("DOCUMENT_READ");assertThrows(ResponseStatusException.class,()->service.start(doc));verifyNoInteractions(documents,jobs,process);}
    @Test void crossCaseAclDenied(){login("DOCUMENT_READ");var c=realCase();doThrow(new ResponseStatusException(org.springframework.http.HttpStatus.NOT_FOUND)).when(access).requireRead(c);assertThrows(ResponseStatusException.class,()->service.status(doc));verifyNoInteractions(jobs,process);}
    @Test void testDataDenied(){login("DOCUMENT_READ");var c=realCase();when(c.getDataScope()).thenReturn("TEST");assertThrows(ResponseStatusException.class,()->service.status(doc));verifyNoInteractions(jobs,process);}
    @Test void disabledStatusDoesNotTouchJobStore(){login("DOCUMENT_READ");realCase();var s=service.status(doc);assertFalse(s.enabled());assertTrue(s.supported());assertNull(s.job());verifyNoInteractions(jobs,process);}
    @Test void ownerScopeLookup(){service.stop();service=make(true);login("DOCUMENT_READ");realCase();when(jobs.current(doc,hash,"alice")).thenReturn(Optional.empty());assertNull(service.status(doc).job());verify(jobs).current(doc,hash,"alice");}
    @Test void rejectUntrustedWorkerSchema(){assertThrows(DocumentIntelligenceProcess.Failure.class,()->service.validateDraft("{\"verified\":true}".getBytes(java.nio.charset.StandardCharsets.UTF_8),hash));}
}
