package com.sakhtyar.agents.api;

import com.sakhtyar.agentcontracts.ContractSchemas;
import java.io.IOException;
import java.util.Comparator;
import java.util.List;
import javax.xml.namespace.QName;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/** Metadata and fixed synthetic validation only. No case access, provider health, or database dependency. */
@RestController
@RequestMapping("/api/v1/admin/ai/contracts")
public final class ContractInspectorController {
    private static final String SAMPLE="/contracts/pre04/inspector-property-request.xml";
    private static final ContractSchemas.Key PROPERTY=new ContractSchemas.Key(
            new QName(ContractSchemas.BASE+"agent/v1","PropertyRequest"),ContractSchemas.VERSION,ContractSchemas.Direction.REQUEST);
    public record SchemaView(String namespace,String root,String version,String direction,String owner) {}
    public record CheckView(String code,String root,String version) {}
    @GetMapping
    public List<SchemaView> schemas(){
        requireAdmin();
        ContractSchemas.compileAll();
        return ContractSchemas.descriptors().values().stream().map(d->new SchemaView(
                d.key().root().getNamespaceURI(),d.key().root().getLocalPart(),d.key().version(),d.key().direction().name(),d.owner()))
                .sorted(Comparator.comparing(SchemaView::namespace).thenComparing(SchemaView::root)
                        .thenComparing(SchemaView::version).thenComparing(SchemaView::direction)).toList();
    }
    @GetMapping("/self-check")
    public CheckView selfCheck(){
        requireAdmin();
        try(var in=ContractInspectorController.class.getResourceAsStream(SAMPLE)){
            if(in==null)throw unavailable();
            return validateFixture(in.readNBytes(ContractSchemas.MAX_BYTES+1));
        }catch(IOException ex){throw unavailable();}
    }
    static CheckView validateFixture(byte[] xml){
        try{
            ContractSchemas.validate(xml,PROPERTY);
            return new CheckView("VALID_SYNTHETIC_FIXTURE","PropertyRequest",ContractSchemas.VERSION);
        }catch(RuntimeException ex){throw unavailable();}
    }
    private static ResponseStatusException unavailable(){return new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,"CONTRACT_INSPECTOR_CHECK_FAILED");}
    private static void requireAdmin(){
        var a=SecurityContextHolder.getContext().getAuthentication();
        if(a==null||!a.isAuthenticated()||a instanceof AnonymousAuthenticationToken||a.getName()==null||a.getName().isBlank()||a.getAuthorities()==null)
            throw denied();
        boolean admin=false,manage=false;
        for(var g:a.getAuthorities()){
            if(g==null||g.getAuthority()==null||g.getAuthority().isBlank()||"ROLE_TESTER".equals(g.getAuthority()))throw denied();
            admin|="ROLE_ADMIN".equals(g.getAuthority());manage|="AI_MANAGE".equals(g.getAuthority());
        }
        if(!admin||!manage)throw denied();
    }
    private static ResponseStatusException denied(){return new ResponseStatusException(HttpStatus.FORBIDDEN,"CONTRACT_INSPECTOR_ACCESS_DENIED");}
}
