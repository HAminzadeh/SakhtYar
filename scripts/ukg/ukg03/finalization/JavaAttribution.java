import com.sun.source.tree.*;
import com.sun.source.util.*;
import javax.lang.model.element.*;
import javax.lang.model.util.*;
import javax.tools.*;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.stream.Collectors;

/** Compile-time attribution, never annotation processing or class generation. */
public class JavaAttribution {
    static String b64(String s) { return Base64.getUrlEncoder().withoutPadding().encodeToString(s.getBytes(StandardCharsets.UTF_8)); }
    static String id(Element e, Elements elements, Types types) {
        if (!(e instanceof ExecutableElement x) || !(x.getEnclosingElement() instanceof TypeElement t)) return "";
        return elements.getBinaryName(t) + "#" + x.getSimpleName() + "(" + x.getParameters().stream().map(p -> types.erasure(p.asType()).toString()).collect(Collectors.joining(",")) + ")";
    }
    public static void main(String[] args) throws Exception {
        Path root=Path.of(args[0]).toRealPath();
        String cp=String.join(java.io.File.pathSeparator, Files.readAllLines(Path.of(args[1]),StandardCharsets.UTF_8));
        List<Path> paths;
        try(var stream=Files.walk(root)) {paths=stream.filter(p->Files.isRegularFile(p)&&p.toString().endsWith(".java")).sorted().toList();}
        var compiler=ToolProvider.getSystemJavaCompiler();
        if (compiler==null||Runtime.version().feature()!=21||paths.size()>4000) throw new IllegalStateException("JDK/source limit");
        var diagnostics=new DiagnosticCollector<JavaFileObject>();
        try(var fm=compiler.getStandardFileManager(diagnostics,Locale.ROOT,StandardCharsets.UTF_8)) {
            var task=(JavacTask)compiler.getTask(null,fm,diagnostics,List.of("-proc:none","-source","21","-target","21","-classpath",cp,"-implicit:none"),null,fm.getJavaFileObjectsFromPaths(paths));
            var units=new ArrayList<CompilationUnitTree>(); task.parse().forEach(units::add); task.analyze();
            var trees=Trees.instance(task); var elements=task.getElements(); var types=task.getTypes();
            long errors=diagnostics.getDiagnostics().stream().filter(d->d.getKind()==Diagnostic.Kind.ERROR).count();
            if(errors>0) {System.out.println("ERRORS\t"+errors);return;}
            int[] counts={0,0};
            for(var unit:units) {
                var file=Path.of(unit.getSourceFile().toUri()).toRealPath();
                if(!file.startsWith(root)) throw new IllegalStateException("source outside root");
                String rel=root.relativize(file).toString().replace('\\','/');
                new TreePathScanner<Void,String>() {
                    void row(String k,Tree n,String owner,String target) {
                        long start=trees.getSourcePositions().getStartPosition(unit,n), end=trees.getSourcePositions().getEndPosition(unit,n);
                        if(start<0||end<=start||owner.isEmpty())return;
                        if(++counts[k.equals("D")?0:1]>150000)throw new IllegalStateException("row limit");
                        System.out.printf("%s\t%s\t%d\t%d\t%s\t%s\t%d\n",k,b64(rel),unit.getLineMap().getLineNumber(start),unit.getLineMap().getLineNumber(end-1),b64(owner),b64(target),start);
                    }
                    @Override public Void visitMethod(MethodTree n,String ignored) {
                        String owner=id(trees.getElement(getCurrentPath()),elements,types);
                        row("D",n,owner,"");return super.visitMethod(n,owner);
                    }
                    @Override public Void visitClass(ClassTree n,String ignored) {return super.visitClass(n,"");}
                    @Override public Void visitMethodInvocation(MethodInvocationTree n,String owner) {
                        row("C",n,owner,id(trees.getElement(getCurrentPath()),elements,types));return super.visitMethodInvocation(n,owner);
                    }
                    @Override public Void visitNewClass(NewClassTree n,String owner) {
                        row("C",n,owner,id(trees.getElement(getCurrentPath()),elements,types));return super.visitNewClass(n,owner);
                    }
                    @Override public Void visitMemberReference(MemberReferenceTree n,String owner) {
                        row("R",n,owner,id(trees.getElement(getCurrentPath()),elements,types));return super.visitMemberReference(n,owner);
                    }
                }.scan(unit,"");
            }
            System.out.printf("END\t%d\t%d%n",counts[0],counts[1]);
        }
    }
}
