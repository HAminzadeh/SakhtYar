package com.sakhtyar.agents.control;

import java.security.SecureRandom;
import java.time.Clock;
import java.util.*;
import java.util.function.Function;
import java.util.function.Predicate;

/** Bounded instance-local ledger. Restart invalidates all receipts (including the signing key).
 * Claim before mutation; a failed/rolled back mutation still requires a fresh review.
 * Do not use for an external side effect or as a distributed approval database.
 */
final class ReviewReceiptBook {
    private record Entry(long expiry,String nonce) {}
    private final Map<String,Entry> outstanding=new HashMap<>();
    private final Clock clock;private final SecureRandom random=new SecureRandom();private final int capacity;
    ReviewReceiptBook(Clock clock,int capacity){this.clock=Objects.requireNonNull(clock);if(capacity<1||capacity>4096)throw new IllegalArgumentException("AI_REVIEW_CAPACITY");this.capacity=capacity;}
    synchronized String issue(long expiry,Function<String,String> signer){
        long now=clock.instant().getEpochSecond();purge(now);
        if(expiry<=now||expiry>now+120||outstanding.size()>=capacity)throw new IllegalStateException("AI_REVIEW_CAPACITY_OR_EXPIRY");
        byte[] bytes=new byte[32];random.nextBytes(bytes);String nonce=HexFormat.of().formatHex(bytes);
        String signature=signer.apply(nonce);
        if(signature==null||!signature.matches("[0-9a-f]{64}")||outstanding.putIfAbsent(signature,new Entry(expiry,nonce))!=null)throw new IllegalStateException("AI_REVIEW_ISSUE_FAILED");
        return signature;
    }
    synchronized boolean check(String signature,long expiry,Predicate<String> validator,boolean consume){
        long now=clock.instant().getEpochSecond();purge(now);
        if(signature==null||!signature.matches("[0-9a-f]{64}")||expiry<=now||expiry>now+120)return false;
        Entry entry=outstanding.get(signature);
        if(entry==null||entry.expiry()!=expiry||!validator.test(entry.nonce()))return false;
        if(consume)outstanding.remove(signature);
        return true;
    }
    private void purge(long now){outstanding.values().removeIf(x->x.expiry()<=now||x.expiry()>now+120);}
}
