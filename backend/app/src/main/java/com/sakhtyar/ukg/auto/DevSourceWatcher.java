package com.sakhtyar.ukg.auto;

import java.io.*;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.*;
import static com.sakhtyar.ukg.auto.DraftGraph.*;

/** Optional dev-only bounded digest polling, two identical polls to debounce. No build or source execution. */
public final class DevSourceWatcher {
    private final Path root;private String candidate,stable;
    private static final Set<String> IGNORED=Set.of("target","node_modules","build","dist",".git",".local","secrets","secret",".idea","__pycache__");
    public DevSourceWatcher(Path root){
        Path requested=root.toAbsolutePath().normalize();
        try{
            // Canonicalize spelling (including Windows 8.3 names) without following links.
            Path canonical=requested.toRealPath(LinkOption.NOFOLLOW_LINKS);
            if(!canonical.equals(requested.toRealPath()))throw new IOException("WATCH_ROOT_ALIAS");
            for(Path part=canonical;part!=null;part=part.getParent()){
                var attrs=Files.readAttributes(part,BasicFileAttributes.class,LinkOption.NOFOLLOW_LINKS);
                if(!attrs.isDirectory()||attrs.isSymbolicLink()||attrs.isOther())throw new IOException("WATCH_ROOT_ALIAS");
            }
            this.root=canonical;
        }catch(IOException e){throw new IllegalArgumentException("WATCH_ROOT",e);}
    }
    private void checkPath(Path path)throws IOException{
        Path real=path.toRealPath();
        if(!real.startsWith(root)||!real.equals(path.toRealPath(LinkOption.NOFOLLOW_LINKS)))throw new IOException("WATCH_ESCAPE");
    }
    public synchronized boolean poll() throws IOException{
        checkPath(root);
        var hashes=new TreeMap<String,String>();long[] bytes={0};
        for(String directory:List.of("backend","frontend/src","python")){
            Path start=root.resolve(directory);if(!Files.isDirectory(start,LinkOption.NOFOLLOW_LINKS))continue;
            checkPath(start);
            Files.walkFileTree(start,EnumSet.noneOf(FileVisitOption.class),25,new SimpleFileVisitor<>(){
                @Override public FileVisitResult preVisitDirectory(Path d,BasicFileAttributes a)throws IOException{
                    if(!d.equals(start)&&(IGNORED.contains(d.getFileName().toString().toLowerCase(Locale.ROOT))||d.getFileName().toString().startsWith(".")))return FileVisitResult.SKIP_SUBTREE;
                    checkPath(d);
                    return FileVisitResult.CONTINUE;
                }
                @Override public FileVisitResult visitFile(Path f,BasicFileAttributes a)throws IOException{
                    if(!a.isRegularFile()||a.isSymbolicLink())return FileVisitResult.CONTINUE;
                    String n=f.getFileName().toString().toLowerCase(Locale.ROOT);
                    if(n.startsWith(".")||n.contains("secret")||n.contains("credential")||!(n.endsWith(".java")||n.endsWith(".ts")||n.endsWith(".tsx")||n.endsWith(".py")||n.endsWith(".sql")||n.equals("pom.xml")))return FileVisitResult.CONTINUE;
                    if(hashes.size()>=5000||a.size()>2_000_000||(bytes[0]+=a.size())>100_000_000)throw new IOException("WATCH_LIMIT");
                    checkPath(f);
                    try(InputStream in=Files.newInputStream(f,LinkOption.NOFOLLOW_LINKS)){
                        byte[] raw=in.readNBytes(2_000_001);if(raw.length>2_000_000||raw.length!=a.size())throw new IOException("WATCH_FILE_CHANGED");
                        hashes.put(root.relativize(f).toString().replace('\\','/'),byteHash(raw));
                    }
                    return FileVisitResult.CONTINUE;
                }
            });
        }
        if(hashes.isEmpty())throw new IOException("WATCH_EMPTY");
        var parts=new ArrayList<String>();hashes.forEach((p,h)->{parts.add(p);parts.add(h);});
        String current=digest(parts.toArray(String[]::new));
        if(!current.equals(candidate)){candidate=current;return false;}
        if(stable==null){stable=current;return false;}
        if(!stable.equals(current)){stable=current;return true;}
        return false;
    }
}
