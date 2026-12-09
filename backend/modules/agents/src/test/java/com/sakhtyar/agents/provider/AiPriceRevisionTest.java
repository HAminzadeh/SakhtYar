package com.sakhtyar.agents.provider;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static com.sakhtyar.agents.provider.AiPriceRevision.Currency.*;
class AiPriceRevisionTest {
    private AiPriceRevision price(String in,String out) {return new AiPriceRevision(UUID.randomUUID(),UUID.randomUUID(),1,USD,new BigDecimal(in),new BigDecimal(out),Instant.EPOCH,"synthetic-price-evidence");}
    @Test void exactCombinedPrice(){assertEquals(new BigDecimal("0.00400000"),price("2","4").quote(1000,500));}
    @Test void roundsUpNotDown(){assertEquals(new BigDecimal("0.00000001"),price("0.000001","0").quote(1,0));}
    @Test void zeroExplicit(){assertEquals(new BigDecimal("0.00000000"),price("0","0").quote(100,50));}
    @Test void rejectsNegativeRate(){assertThrows(IllegalArgumentException.class,()->price("-1","0"));}
    @Test void rejectsExcessPrecision(){assertThrows(ArithmeticException.class,()->price("0.0000001","0"));}
    @Test void rejectsOutOfRangeRate(){assertThrows(IllegalArgumentException.class,()->price("1000000000000","0"));}
    @Test void rejectsNegativeTokens(){assertThrows(IllegalArgumentException.class,()->price("2","4").quote(-1,0));}
    @Test void rejectsUnboundedTokens(){assertThrows(IllegalArgumentException.class,()->price("2","4").quote(Long.MAX_VALUE,0));}
    @Test void rejectsCurrencyMismatch(){assertThrows(IllegalArgumentException.class,()->price("2","4").fits(BigDecimal.ONE,IRR,100,50));}
    @Test void capExactBoundary(){assertTrue(price("2","4").fits(new BigDecimal("0.004"),USD,1000,500));assertFalse(price("2","4").fits(new BigDecimal("0.00399999"),USD,1000,500));}
    @Test void missingSourceRejected(){assertThrows(IllegalArgumentException.class,()->new AiPriceRevision(UUID.randomUUID(),UUID.randomUUID(),1,EUR,BigDecimal.ZERO,BigDecimal.ZERO,Instant.EPOCH," "));}
    @Test void revisionMustBePositive(){assertThrows(IllegalArgumentException.class,()->new AiPriceRevision(UUID.randomUUID(),UUID.randomUUID(),0,USD,BigDecimal.ZERO,BigDecimal.ZERO,Instant.EPOCH,"synthetic"));}
}
