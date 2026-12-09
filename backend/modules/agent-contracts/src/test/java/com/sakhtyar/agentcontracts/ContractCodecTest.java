package com.sakhtyar.agentcontracts;
import org.junit.jupiter.api.Test;
class ContractCodecTest {
 @Test void roundTrip()throws Exception{ContractCodecChecks.roundTrip();}
 @Test void security()throws Exception{ContractCodecChecks.security();}
 @Test void immutable()throws Exception{ContractCodecChecks.immutable();}
 @Test void canonicalKnown()throws Exception{ContractCodecChecks.canonicalKnown();}
 @Test void canonicalCommentsAndOrder()throws Exception{ContractCodecChecks.canonicalCommentsAndOrder();}
 @Test void concurrency()throws Exception{ContractCodecChecks.concurrency();}
 @Test void binding()throws Exception{ContractCodecChecks.binding();}
 @Test void typedProjection()throws Exception{ContractCodecChecks.typedProjection();}
}
