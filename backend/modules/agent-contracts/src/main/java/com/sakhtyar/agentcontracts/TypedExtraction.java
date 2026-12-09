package com.sakhtyar.agentcontracts;
import java.math.BigDecimal;
import java.util.*;
import javax.xml.namespace.QName;
/** Exact typed projection for the existing Persian extraction response. Retains the validated
 * envelope, evidence and issue elements; never treats their declarations as authorization. */
public record TypedExtraction(BigDecimal landAreaM2,BigDecimal frontageM,Integer existingFloors,String orientation,ContractXmlCodec.Message envelope) {
    private static final ContractSchemas.Key KEY=new ContractSchemas.Key(new QName(ContractSchemas.BASE+"capability/v1","PersianExtractionResponse"),"1.0",ContractSchemas.Direction.RESPONSE);
    public TypedExtraction{Objects.requireNonNull(envelope);}
    public static TypedExtraction decode(byte[] raw){
        var m=ContractXmlCodec.decode(raw,KEY);var root=m.root();if(!root.child("status").text().equals("SUCCESS"))throw new IllegalArgumentException("EXTRACTION_NOT_SUCCESS");
        var payload=root.child("payload");String a=value(payload,"landAreaM2"),f=value(payload,"frontageM"),n=value(payload,"existingFloors"),o=value(payload,"orientation");
        return new TypedExtraction(a==null?null:new BigDecimal(a),f==null?null:new BigDecimal(f),n==null?null:Integer.valueOf(n),o,m);
    }
    private static String value(ContractXmlCodec.Element p,String name){return p.children().stream().filter(e->e.name().getLocalPart().equals(name)).findFirst().map(ContractXmlCodec.Element::text).orElse(null);}
}
