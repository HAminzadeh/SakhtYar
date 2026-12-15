package com.sakhtyar.agents.control;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Clock;
import java.util.*;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/** Deterministic validation and instance-local, short-lived review receipts. No IO or model access. */
public final class RouteChangeRules {
    private RouteChangeRules() {}
    public record Config(String agentCode, UUID primaryProviderId, UUID primaryModelId,
            UUID fallbackProviderId, UUID fallbackModelId, UUID canaryProviderId, UUID canaryModelId,
            int canaryWeightPercent, String routingStrategy, int timeoutSeconds, int maxRetries,
            boolean requireJson, boolean requireTools, boolean requireVision, boolean localOnly,
            String maxCostPerRequest, Long maxLatencyMs, boolean enabled) {
        public Config {
            if(agentCode==null || !agentCode.matches("[A-Za-z0-9_-]{1,64}")) throw invalid();
            agentCode=agentCode.toUpperCase(Locale.ROOT);
            if(maxCostPerRequest!=null) {
                if(!maxCostPerRequest.matches("[0-9]{1,12}(?:\\.[0-9]{1,6})?"))throw invalid();
                maxCostPerRequest=new BigDecimal(maxCostPerRequest).stripTrailingZeros().toPlainString();
            }
        }
        public void validate() {
            if(!Set.of("PRIMARY_FALLBACK","CANARY").contains(Objects.toString(routingStrategy,""))
                    || timeoutSeconds<1 || timeoutSeconds>300 || maxRetries<0 || maxRetries>1
                    || canaryWeightPercent<0 || canaryWeightPercent>100
                    || (maxLatencyMs!=null && (maxLatencyMs<1 || maxLatencyMs>300000))
                    || (enabled && (!localOnly || primaryProviderId==null))
                    || (primaryProviderId==null && primaryModelId!=null)
                    || (fallbackProviderId==null && fallbackModelId!=null)
                    || (canaryProviderId==null && canaryModelId!=null)
                    || (canaryWeightPercent>0 && (!"CANARY".equals(routingStrategy)||canaryProviderId==null))) throw invalid();
        }
    }
    public record Stamp(UUID routeId,long revision) {
        public Stamp {if(revision<0 || (routeId==null)!=(revision==0))throw invalid();}
    }
    public record Receipt(long expiresAt,String signature) {}
    public static boolean permitted(boolean authenticated,boolean anonymous,String actor,Set<String> authorities){
        return authenticated&&!anonymous&&actor!=null&&!actor.isBlank()&&actor.length()<=200&&authorities!=null
                &&authorities.containsAll(Set.of("ROLE_ADMIN","AI_MANAGE"))&&!authorities.contains("ROLE_TESTER");
    }
    public static boolean matches(Stamp expected,Stamp actual){return expected!=null&&expected.equals(actual);}
    public static final class Signer {
        private final byte[] key; private final Clock clock;private final ReviewReceiptBook book;
        public Signer(Clock clock){this.clock=Objects.requireNonNull(clock);book=new ReviewReceiptBook(clock,4096);key=new byte[32];new SecureRandom().nextBytes(key);}
        public Receipt issue(String actor,Stamp stamp,Config config,String action){
            return issueFor(actor,List.of("ROUTE",stamp.toString(),config.toString(),action));
        }
        public boolean verify(String actor,Stamp stamp,Config config,String action,Receipt receipt){
            return verifyFor(actor,List.of("ROUTE",stamp.toString(),config.toString(),action),receipt);
        }
        public Receipt issueFor(String actor,List<String> fields){
            long expiry=clock.instant().getEpochSecond()+120;return new Receipt(expiry,book.issue(expiry,nonce->sign(actor,fields,expiry,nonce)));
        }
        public boolean verifyFor(String actor,List<String> fields,Receipt receipt){
            return check(actor,fields,receipt,false);
        }
        public boolean consume(String actor,Stamp stamp,Config config,String action,Receipt receipt){return consumeFor(actor,List.of("ROUTE",stamp.toString(),config.toString(),action),receipt);}
        public boolean consumeFor(String actor,List<String> fields,Receipt receipt){return check(actor,fields,receipt,true);}
        private boolean check(String actor,List<String> fields,Receipt receipt,boolean consume){
            if(receipt==null)return false;
            return book.check(receipt.signature(),receipt.expiresAt(),nonce->MessageDigest.isEqual(receipt.signature().getBytes(StandardCharsets.US_ASCII),sign(actor,fields,receipt.expiresAt(),nonce).getBytes(StandardCharsets.US_ASCII)),consume);
        }
        private String sign(String actor,List<String> fields,long expiry,String nonce){
            try {
                var mac=Mac.getInstance("HmacSHA256");mac.init(new SecretKeySpec(key,"HmacSHA256"));
                // Record fields are constrained scalars. Length prefixes remove delimiter ambiguity.
                StringBuilder data=new StringBuilder();
                var parts=new ArrayList<>(List.of("AI12_REVIEW_V2",actor,Long.toString(expiry),nonce));parts.addAll(fields);
                for(String part:parts)
                    data.append(part.length()).append(':').append(part);
                return HexFormat.of().formatHex(mac.doFinal(data.toString().getBytes(StandardCharsets.UTF_8)));
            }catch(java.security.GeneralSecurityException ex){throw new IllegalStateException("ROUTE_RECEIPT_UNAVAILABLE",ex);}
        }
    }
    private static IllegalArgumentException invalid(){return new IllegalArgumentException("AI_ROUTE_CONFIG_INVALID");}
}
