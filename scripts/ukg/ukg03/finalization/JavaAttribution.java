import com.sun.source.tree.*;
import com.sun.source.util.*;
import javax.lang.model.element.*;
import javax.lang.model.util.*;
import javax.lang.model.type.*;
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
    static String symbol(Element e, Elements elements, Types types) {
        if(e instanceof TypeElement t)return elements.getBinaryName(t).toString();
        if(e instanceof ExecutableElement)return id(e,elements,types);
        if(e instanceof VariableElement v){String parent=symbol(v.getEnclosingElement(),elements,types);return parent.isEmpty()?"":parent+"#"+v.getSimpleName();}
        return "";
    }
    static String typeName(TypeMirror t,Elements elements,Types types){
        var e=types.asElement(types.erasure(t));return e instanceof TypeElement x?elements.getBinaryName(x).toString():types.erasure(t).toString();
    }
    static boolean relevant(String annotation){return annotation.startsWith("org.springframework.")||annotation.startsWith("jakarta.persistence.")||annotation.startsWith("javax.persistence.")||annotation.startsWith("jakarta.validation.")||annotation.startsWith("javax.validation.")||annotation.equals("jakarta.inject.Inject")||annotation.equals("javax.inject.Inject")||annotation.startsWith("jakarta.annotation.security.")||annotation.startsWith("javax.annotation.security.");}
    static String annotationIdentity(AnnotationMirror a){
        String n=((TypeElement)a.getAnnotationType().asElement()).getQualifiedName().toString();
        // Only explicit ORM identifiers; never export annotation expressions, SQL or other literal values.
        if(n.startsWith("jakarta.persistence.")||n.startsWith("javax.persistence.")){
            var safe=new TreeMap<String,String>();for(var entry:a.getElementValues().entrySet()){
                String k=entry.getKey().getSimpleName().toString();Object v=entry.getValue().getValue();
                if(Set.of("name","schema","referencedColumnName").contains(k)&&v instanceof String x&&x.matches("[A-Za-z_][A-Za-z0-9_$]{0,127}"))safe.put(k,x);
            }
            for(var entry:safe.entrySet())n+="|"+entry.getKey()+"="+entry.getValue();
        }
        // Do not export arbitrary annotation argument values. A narrow allowlist permits identifiers only.
        if(Set.of("org.springframework.beans.factory.annotation.Qualifier","org.springframework.context.annotation.Profile","org.springframework.security.access.annotation.Secured","jakarta.annotation.security.RolesAllowed","javax.annotation.security.RolesAllowed").contains(n)){
            var values=new TreeSet<String>();
            for(var entry:a.getElementValues().entrySet())if(entry.getKey().getSimpleName().contentEquals("value")){
                Object v=entry.getValue().getValue();
                if(v instanceof String x&&x.matches("[A-Za-z_][A-Za-z0-9_.-]{0,127}"))values.add(x);
                if(v instanceof List<?> list)for(var item:list)if(item instanceof AnnotationValue av&&av.getValue() instanceof String x&&x.matches("[A-Za-z_][A-Za-z0-9_.-]{0,127}"))values.add(x);
            }
            for(String value:values)n+="|identifier="+value;
        }
        return n;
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
                    void annotations(Tree n,Element e,String owner){
                        if(e==null)return;for(var a:e.getAnnotationMirrors()){
                            String name=annotationIdentity(a);if(relevant(name))row("A",n,owner,name);
                        }
                    }
                    @Override public Void visitMethod(MethodTree n,String ignored) {
                        Element e=trees.getElement(getCurrentPath());String owner=id(e,elements,types);
                        row("D",n,owner,"");annotations(n,e,owner);
                        if(e instanceof ExecutableElement m && m.getEnclosingElement() instanceof TypeElement t){
                            if(m.getKind()==ElementKind.METHOD){row("P",n,owner,"RETURN|"+typeName(m.getReturnType(),elements,types));
                                var queue=new ArrayDeque<TypeMirror>(types.directSupertypes(t.asType()));var seen=new HashSet<String>();
                                while(!queue.isEmpty()){
                                    var st=queue.remove();String tn=typeName(st,elements,types);if(!seen.add(tn))continue;
                                    if(seen.size()>500)throw new IllegalStateException("supertype limit");
                                    var se=types.asElement(st);if(se instanceof TypeElement sup){for(var x:sup.getEnclosedElements())if(x instanceof ExecutableElement old&&elements.overrides(m,old,t))row("O",n,owner,id(old,elements,types));queue.addAll(types.directSupertypes(st));}
                                }
                            }
                        }
                        return super.visitMethod(n,owner);
                    }
                    @Override public Void visitClass(ClassTree n,String ignored) {
                        Element e=trees.getElement(getCurrentPath());String owner=symbol(e,elements,types);row("T",n,owner,"");annotations(n,e,owner);
                        if(e instanceof TypeElement t)for(var sup:types.directSupertypes(t.asType())){
                            String name=typeName(sup,elements,types);row("S",n,owner,name);
                            if(sup instanceof DeclaredType d){int i=0;for(var arg:d.getTypeArguments())row("G",n,owner,name+"|"+(i++)+"|"+typeName(arg,elements,types));}
                        }
                        return super.visitClass(n,"");
                    }
                    @Override public Void visitVariable(VariableTree n,String owner){
                        var e=trees.getElement(getCurrentPath());if(e instanceof VariableElement v && (v.getKind()==ElementKind.FIELD||v.getKind()==ElementKind.PARAMETER)){
                            String id=symbol(v,elements,types);row(v.getKind()==ElementKind.FIELD?"F":"P",n,id,typeName(v.asType(),elements,types));annotations(n,e,id);
                        }
                        return super.visitVariable(n,owner);
                    }
                    @Override public Void visitMethodInvocation(MethodInvocationTree n,String owner) {
                        var e=trees.getElement(getCurrentPath());String target=id(e,elements,types);row("C",n,owner,target);
                        if(e instanceof ExecutableElement m && m.getKind()==ElementKind.METHOD && !m.getModifiers().contains(Modifier.STATIC)&&!m.getModifiers().contains(Modifier.PRIVATE)&&!m.getModifiers().contains(Modifier.FINAL)&&!m.getEnclosingElement().getModifiers().contains(Modifier.FINAL))row("V",n,owner,target);
                        return super.visitMethodInvocation(n,owner);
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
