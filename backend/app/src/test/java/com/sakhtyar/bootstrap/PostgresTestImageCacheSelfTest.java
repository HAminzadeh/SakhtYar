package com.sakhtyar.bootstrap;

import java.io.IOException;
import java.nio.file.*;
import java.time.Duration;
import java.util.*;

/** Deterministic fake Docker tests; no daemon, registry, container or real database required. */
public final class PostgresTestImageCacheSelfTest {
    private static final String ID = "sha256:" + "a".repeat(64), OTHER = "sha256:" + "b".repeat(64);
    private static int passed;
    private static final class Fake implements PostgresTestImageCache.Docker {
        String id; String platform = "linux/amd64"; String daemon = "linux/x86_64";
        int pulls, saves, loads; boolean badLoad, saveFailure, inspectFailure;
        public PostgresTestImageCache.Result run(Duration d, boolean live, String... a) throws IOException {
            switch (a[0]) {
                case "info": return result(0, daemon);
                case "image": return inspectFailure ? result(1,"daemon error") : id == null ? result(1,"No such image") : result(0,id+"|"+platform);
                case "pull": check(a[1].equals("docker.io/library/postgres:17"),"fixed official registry"); pulls++; id=ID; return result(0,"");
                case "save": saves++; Files.writeString(Path.of(a[2]),"synthetic tar fixture"); return result(saveFailure?1:0,"");
                case "load": loads++; id=badLoad?OTHER:ID; return result(0,"");
                default: throw new AssertionError("Unexpected Docker command: " + a[0]);
            }
        }
        private PostgresTestImageCache.Result result(int c,String s){return new PostgresTestImageCache.Result(c,s);}
    }
    @FunctionalInterface interface Action { void run() throws Exception; }
    private static void check(boolean ok,String name){if(!ok)throw new AssertionError(name);}
    private static void reject(Action action) throws Exception {try{action.run();throw new AssertionError("Expected rejection");}catch(IOException expected){}}
    private static void test(String name, Action action) throws Exception {action.run();passed++;System.out.println("[PASS] "+name);}
    public static void main(String[] args) throws Exception {
        passed=0;
        Path root=Files.createTempDirectory("sakhtyar-image-test-");
        try {
            Fake f=new Fake(); Path a=Files.createDirectory(root.resolve("a")); var c=new PostgresTestImageCache(a,f);
            test("fresh pull + archive",()->{c.ensure(true);check(f.pulls==1&&f.saves==1&&f.loads==0,"fresh counts");});
            test("idempotent existing image",()->{c.ensure(true);check(f.pulls==1&&f.saves==1&&f.loads==0,"no repeat operations");});
            test("offline restore",()->{f.id=null;c.ensure(false);check(f.loads==1&&f.pulls==1,"restore only");});
            test("existing conflicting tag is preserved",()->{f.id=OTHER;reject(()->c.ensure(true));check(f.loads==1&&f.id.equals(OTHER),"no replace");f.id=ID;});
            test("platform mismatch",()->{f.daemon="linux/aarch64";reject(()->c.ensure(true));f.daemon="linux/x86_64";});
            test("bad loaded identity rejected",()->{f.id=null;f.badLoad=true;reject(()->c.ensure(false));f.badLoad=false;f.id=ID;});
            test("corrupt archive never loaded or pulled",()->{Path dir=a.resolve(".local/docker-images/postgres17-test");try(var files=Files.list(dir)){Path tar=files.filter(p->p.toString().endsWith(".tar")).findFirst().orElseThrow();Files.writeString(tar,"bad");} int pulls=f.pulls,loads=f.loads;f.id=null;reject(()->c.ensure(true));check(f.pulls==pulls&&f.loads==loads,"no unsafe fallback");});
            test("existing local image cached without pull",()->{Fake g=new Fake();g.id=ID;new PostgresTestImageCache(Files.createDirectory(root.resolve("b")),g).ensure(false);check(g.saves==1&&g.pulls==0,"local only");});
            test("offline missing image fails closed",()->{Fake g=new Fake();reject(()->new PostgresTestImageCache(Files.createDirectory(root.resolve("c")),g).ensure(false));check(g.pulls==0&&g.saves==0,"offline");});
            test("daemon inspection errors do not trigger pull",()->{Fake g=new Fake();g.inspectFailure=true;reject(()->new PostgresTestImageCache(Files.createDirectory(root.resolve("d")),g).ensure(true));check(g.pulls==0,"daemon error");});
            test("failed save publishes no manifest and can retry",()->{Fake g=new Fake();g.id=ID;g.saveFailure=true;Path p=Files.createDirectory(root.resolve("e"));var h=new PostgresTestImageCache(p,g);reject(()->h.ensure(false));check(!Files.exists(p.resolve(".local/docker-images/postgres17-test/manifest.properties")),"no manifest");g.saveFailure=false;h.ensure(false);check(g.saves==2,"retry");});
            test("untrusted manifest cannot choose image or filename",()->{Fake g=new Fake();g.id=ID;Path p=Files.createDirectory(root.resolve("f"));var h=new PostgresTestImageCache(p,g);h.ensure(false);Path m=p.resolve(".local/docker-images/postgres17-test/manifest.properties");Files.writeString(m,"format=1\nimage=evil:latest\n");reject(()->h.ensure(true));check(g.pulls==0&&g.loads==0,"manifest rejected");});
            System.out.println("[PASS] "+passed+" deterministic cache scenarios");
        } finally {try(var paths=Files.walk(root)){for(Path p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
