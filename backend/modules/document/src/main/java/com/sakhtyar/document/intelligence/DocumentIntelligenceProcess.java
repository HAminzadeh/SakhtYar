package com.sakhtyar.document.intelligence;

import java.io.InputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Local process boundary. No shell, caller-controlled executable, model call, or raw output log. */
@Component
public class DocumentIntelligenceProcess {
    private final String python, worker, scanner, ocr, root;
    private final boolean isolationAttested;
    public DocumentIntelligenceProcess(
            @Value("${sakhtyar.ai.document.python:}") String python,
            @Value("${sakhtyar.ai.document.worker:}") String worker,
            @Value("${sakhtyar.ai.document.scanner:}") String scanner,
            @Value("${sakhtyar.ai.document.ocr:}") String ocr,
            @Value("${sakhtyar.ai.document.private-work-root:}") String root,
            @Value("${sakhtyar.ai.document.isolation-attested:false}") boolean isolationAttested) {
        this.python=python; this.worker=worker; this.scanner=scanner; this.ocr=ocr; this.root=root; this.isolationAttested=isolationAttested;
    }
    public void requireReady() {
        if (!isolationAttested) throw new IllegalStateException("LOCAL_ISOLATION_REQUIRED");
        trustedPath(python,false); trustedPath(worker,false); trustedPath(scanner,false);
        if (!ocr.isBlank()) trustedPath(ocr,false);
        Path spool=trustedPath(root,true);
        try {
            if (Files.getFileStore(spool).supportsFileAttributeView("posix") &&
                    !PosixFilePermissions.toString(Files.getPosixFilePermissions(spool)).equals("rwx------"))
                throw new IllegalStateException("PRIVATE_SPOOL_REQUIRED");
        } catch (IOException ex) { throw new IllegalStateException("PRIVATE_SPOOL_REQUIRED"); }
    }
    static Path trustedPath(String value, boolean directory) {
        if (value == null || value.isBlank()) throw new IllegalStateException("LOCAL_PATH_REQUIRED");
        Path p=Path.of(value);
        if (!p.isAbsolute() || !p.normalize().equals(p)) throw new IllegalStateException("LOCAL_PATH_REQUIRED");
        for (Path cur=p; cur!=null; cur=cur.getParent())
            if (Files.isSymbolicLink(cur)) throw new IllegalStateException("LOCAL_SYMLINK_DENIED");
        if (directory ? !Files.isDirectory(p,LinkOption.NOFOLLOW_LINKS) : !Files.isRegularFile(p,LinkOption.NOFOLLOW_LINKS))
            throw new IllegalStateException("LOCAL_PATH_REQUIRED");
        return p;
    }
    public byte[] execute(InputStream input, long expectedSize, String sha, String suffix, BooleanSupplier active) {
        requireReady(); DocumentIntelligenceRules.requireHash(sha);
        if (expectedSize <= 0 || expectedSize > DocumentIntelligenceRules.MAX_INPUT ||
                !List.of(".pdf",".txt",".docx",".png",".jpg").contains(suffix)) throw new Failure("INVALID_SOURCE");
        Path dir=null; Process process=null;
        try {
            Path spool=trustedPath(root,true);
            dir=Files.getFileStore(spool).supportsFileAttributeView("posix")
                ? Files.createTempDirectory(spool,"job-",PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------")))
                : Files.createTempDirectory(spool,"job-");
            Path source=dir.resolve("source"+suffix), result=dir.resolve("draft.json");
            MessageDigest digest=MessageDigest.getInstance("SHA-256");
            long count=0;
            try (var out=Files.newOutputStream(source,StandardOpenOption.CREATE_NEW,StandardOpenOption.WRITE)) {
                byte[] buffer=new byte[8192]; int n;long nextPoll=0;
                while ((n=input.read(buffer))!=-1) {
                    if (System.nanoTime()>=nextPoll){if (!active.getAsBoolean()) throw new Failure("CANCELLED");nextPoll=System.nanoTime()+TimeUnit.MILLISECONDS.toNanos(500);}
                    count+=n;
                    if(count>expectedSize || count>DocumentIntelligenceRules.MAX_INPUT) throw new Failure("SOURCE_CHECKSUM_MISMATCH");
                    digest.update(buffer,0,n); out.write(buffer,0,n);
                }
            }
            if(count!=expectedSize || !HexFormat.of().formatHex(digest.digest()).equals(sha)) throw new Failure("SOURCE_CHECKSUM_MISMATCH");
            if (!active.getAsBoolean()) throw new Failure("CANCELLED");
            var args=new ArrayList<>(List.of(trustedPath(python,false).toString(),"-I","-B",trustedPath(worker,false).toString(),
                "--source",source.toString(),"--sha256",sha,"--scanner",trustedPath(scanner,false).toString(),"--result",result.toString()));
            if (!ocr.isBlank()) { args.add("--ocr"); args.add(trustedPath(ocr,false).toString()); }
            ProcessBuilder pb=new ProcessBuilder(args).directory(dir.toFile()).redirectOutput(ProcessBuilder.Redirect.DISCARD)
                    .redirectError(ProcessBuilder.Redirect.DISCARD).redirectInput(ProcessBuilder.Redirect.PIPE);
            Map<String,String> env=pb.environment(); String systemRoot=env.get("SystemRoot"), windir=env.get("WINDIR");
            env.clear(); if(systemRoot!=null) env.put("SystemRoot",systemRoot); if(windir!=null) env.put("WINDIR",windir);
            env.put("TEMP",dir.toString()); env.put("TMP",dir.toString()); env.put("TMPDIR",dir.toString());
            env.put("HOME",dir.toString()); env.put("USERPROFILE",dir.toString());
            process=pb.start(); process.getOutputStream().close();
            long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(300);
            while(!process.waitFor(1,TimeUnit.SECONDS)) {
                if(!active.getAsBoolean()) throw new Failure("CANCELLED");
                if(System.nanoTime()>deadline) throw new Failure("PROCESS_TIMEOUT");
            }
            if(!active.getAsBoolean()) throw new Failure("CANCELLED");
            if(process.exitValue()==2) throw new Failure("QUARANTINED_OR_INVALID_SOURCE");
            if(process.exitValue()!=0) throw new Failure("LOCAL_PROCESS_FAILED");
            if(!Files.isRegularFile(result,LinkOption.NOFOLLOW_LINKS) || Files.size(result)>DocumentDraftCrypto.MAX_BYTES) throw new Failure("RESULT_INVALID");
            try (var in=Files.newInputStream(result)) {
                byte[] data=in.readNBytes(DocumentDraftCrypto.MAX_BYTES+1);
                if(data.length==0 || data.length>DocumentDraftCrypto.MAX_BYTES) throw new Failure("RESULT_INVALID");
                return data;
            }
        } catch(Failure ex) { throw ex; }
        catch(InterruptedException ex) { Thread.currentThread().interrupt(); throw new Failure("CANCELLED"); }
        catch(Exception ex) { throw new Failure("IO_FAILED"); }
        finally {
            if(process!=null && process.isAlive()) {
                process.descendants().forEach(ProcessHandle::destroyForcibly); process.destroyForcibly();
                try { process.waitFor(5,TimeUnit.SECONDS); } catch(InterruptedException ex) { Thread.currentThread().interrupt(); }
            }
            if(dir!=null) clean(dir);
        }
    }
    private static void clean(Path dir) {
        // Directory belongs to this job; walk does not follow symlinks.
        try(var paths=Files.walk(dir)) {
            for(Path path:paths.sorted(Comparator.reverseOrder()).toList()) Files.deleteIfExists(path);
        } catch(IOException ex) { throw new Failure("PRIVATE_SPOOL_CLEANUP_FAILED"); }
    }
    public static final class Failure extends RuntimeException {
        public Failure(String code) { super(code); }
    }
}
