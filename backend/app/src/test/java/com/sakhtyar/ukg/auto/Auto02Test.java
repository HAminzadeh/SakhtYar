package com.sakhtyar.ukg.auto;
import org.junit.jupiter.api.Test;
class Auto02Test {
    @Test void graph(){Auto02Fixture.graph();}
    @Test void manifest()throws Exception{Auto02Fixture.manifest();}
    @Test void catalog()throws Exception{Auto02Fixture.catalog();}
    @Test void coordinator()throws Exception{Auto02Fixture.coordinator();}
    @Test void watcher()throws Exception{Auto02Fixture.watcher();}
}
