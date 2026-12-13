package com.sakhtyar.agents.memory;

import org.junit.jupiter.api.Test;

class Ai07MemoryWindowTest {
    @Test void chronological(){MemoryWindowSelfTest.chronological();}
    @Test void budget(){MemoryWindowSelfTest.budget();}
    @Test void persianUtf8(){MemoryWindowSelfTest.persianUtf8();}
    @Test void oversizeNoSkip(){MemoryWindowSelfTest.oversizeNoSkip();}
    @Test void unknownRoleNoSkip(){MemoryWindowSelfTest.unknownRoleNoSkip();}
    @Test void duplicateRejected(){MemoryWindowSelfTest.duplicateRejected();}
    @Test void outOfOrderRejected(){MemoryWindowSelfTest.outOfOrderRejected();}
    @Test void expiredRejected(){MemoryWindowSelfTest.expiredRejected();}
    @Test void futureRejected(){MemoryWindowSelfTest.futureRejected();}
    @Test void invalidBudget(){MemoryWindowSelfTest.invalidBudget();}
    @Test void rowBound(){MemoryWindowSelfTest.rowBound();}
    @Test void injectionRemainsData(){MemoryWindowSelfTest.injectionRemainsData();}
    @Test void empty(){MemoryWindowSelfTest.empty();}
    @Test void scopeAndPolicy(){MemoryWindowSelfTest.scopeAndPolicy();}
}
