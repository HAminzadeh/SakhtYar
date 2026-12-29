package ukg03;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.*;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;
class SemanticGraphTest {
    @TempDir Path temp;
    @Test void overloadAndRecursion() throws Exception {
        Files.writeString(temp.resolve("A.java"), "package fixture; class A { void f(int n){f(n);g();} void f(String n){} void g(){f(1);} }");
        var r=SemanticGraph.analyze(temp,List.of());
        assertTrue(r.declarations().stream().anyMatch(s->s.executable().contains("f(int)")));
        assertTrue(r.calls().stream().anyMatch(c->c.target().endsWith("#f(int)")));
        assertFalse(r.calls().stream().anyMatch(c->c.target().endsWith("#f(java.lang.String)")));
        assertEquals(1,r.cycles());
    }
}
