package com.sakhtyar.agentcontracts;
import org.junit.jupiter.api.Test;
class PersianFactPolicyTest {
 @Test void conflict()throws Exception{PersianFactPolicyChecks.conflict();}
 @Test void modelCannotCreate()throws Exception{PersianFactPolicyChecks.modelCannotCreate();}
 @Test void precedence()throws Exception{PersianFactPolicyChecks.precedence();}
 @Test void invalidJson()throws Exception{PersianFactPolicyChecks.invalidJson();}
 @Test void units()throws Exception{PersianFactPolicyChecks.units();}
 @Test void noRawMarkup()throws Exception{PersianFactPolicyChecks.noRawMarkup();}
 @Test void mapper()throws Exception{PersianFactPolicyChecks.mapper();}
 @Test void mapperConflict()throws Exception{PersianFactPolicyChecks.mapperConflict();}
}
