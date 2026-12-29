import com.sun.source.tree.*;
import com.sun.source.util.*;
import javax.tools.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.io.*;

/** Syntax ONLY; never analyze, generate, load classes, or invoke annotation processors. */
public final class JavaSyntax {
    static String encode(String v) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(v.getBytes(StandardCharsets.UTF_8));
    }
    static String type(Tree t) {
        if (t == null) return "";
        String s = t.toString().replaceAll("\\s+", "");
        return s.length() <= 300 && s.matches("[\\p{L}\\p{N}_$.,<>?&\\[\\]@]+") ? s : "<unresolved>";
    }
    public static void main(String[] args) throws Exception {
        var compiler = ToolProvider.getSystemJavaCompiler();
        if (compiler == null || Runtime.version().feature() != 21) throw new IllegalStateException("JDK 21 required");
        try (var in = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8));
             var fm = compiler.getStandardFileManager(null, Locale.ROOT, StandardCharsets.UTF_8)) {
            for (String line; (line = in.readLine()) != null;) {
                Path p = Path.of(new String(Base64.getUrlDecoder().decode(line), StandardCharsets.UTF_8));
                var diagnostics = new DiagnosticCollector<JavaFileObject>();
                var task = (JavacTask) compiler.getTask(new StringWriter(), fm, diagnostics,
                    List.of("-proc:none", "--source", "21"), null, fm.getJavaFileObjects(p));
                var units = task.parse();
                boolean error = diagnostics.getDiagnostics().stream().anyMatch(d -> d.getKind() == Diagnostic.Kind.ERROR);
                System.out.println("FILE\t" + line + "\t" + (error ? "PARSE_ERROR" : "NO_CLASSPATH"));
                if (error) continue;
                for (var unit : units) new Scanner(unit, Trees.instance(task).getSourcePositions()).scan(unit, null);
            }
        }
    }
    static final class Scanner extends TreePathScanner<Void,Void> {
        final CompilationUnitTree unit;
        final SourcePositions pos;
        final Deque<String> owners = new ArrayDeque<>();
        Scanner(CompilationUnitTree u, SourcePositions p) { unit=u;pos=p; }
        String owner() { return owners.isEmpty() ? "" : owners.peek(); }
        void emit(String kind, Tree tree, String id, String target) {
            long a=pos.getStartPosition(unit,tree), b=pos.getEndPosition(unit,tree);
            if(a<0 || b<=a) return;
            long first=unit.getLineMap().getLineNumber(a), last=unit.getLineMap().getLineNumber(b-1);
            System.out.printf("FACT\t%s\t%d\t%d\t%d\t%d\t%s\t%s\t%s%n",
                kind, first, last, a, b, encode(id), encode(owner()), encode(target));
        }
        void annotations(ModifiersTree mods, String id) {
            for(var a:mods.getAnnotations()) {
                String full=type(a.getAnnotationType()), simple=full.substring(full.lastIndexOf('.')+1);
                emit("ANNOTATION",a,id,full);
                if (Set.of("RequestMapping","GetMapping","PostMapping","PutMapping","PatchMapping","DeleteMapping").contains(simple)) {
                    // Only simple static path literals; never arbitrary annotation text.
                    for (var raw:a.getArguments()) {
                        ExpressionTree value=raw;
                        if(raw instanceof AssignmentTree as) {
                            if(!Set.of("path","value").contains(as.getVariable().toString())) continue;
                            value=as.getExpression();
                        }
                        if(value instanceof LiteralTree lit && lit.getValue() instanceof String path && path.matches("/[A-Za-z0-9_/{}/.-]{0,240}"))
                            emit("ROUTE_"+simple.toUpperCase(Locale.ROOT),a,id,path);
                        else emit("ROUTE_UNRESOLVED",a,id,"");
                    }
                }
            }
        }
        @Override public Void visitClass(ClassTree t, Void v) {
            String name=t.getSimpleName().toString();
            if(name.isEmpty()) name="<anonymous>@"+pos.getStartPosition(unit,t);
            // Local types require position disambiguation; never assume binary names.
            if(owner().contains("#")) name += "@"+pos.getStartPosition(unit,t);
            String id=owner().isEmpty() ? (unit.getPackageName()==null?"":unit.getPackageName()+".")+name : owner()+"$"+name;
            emit("TYPE",t,id,t.getKind().name());
            annotations(t.getModifiers(),id);
            if(t.getExtendsClause()!=null) emit("EXTENDS",t,id,type(t.getExtendsClause()));
            for(var i:t.getImplementsClause()) emit("IMPLEMENTS",t,id,type(i));
            owners.push(id);
            try { return super.visitClass(t,v); } finally { owners.pop(); }
        }
        @Override public Void visitMethod(MethodTree t, Void v) {
            String id=owner()+"#"+t.getName()+"("+String.join(",", t.getParameters().stream().map(p->type(p.getType())).toList())+")";
            emit("METHOD",t,id,type(t.getReturnType()));
            annotations(t.getModifiers(),id);
            owners.push(id);
            try{return super.visitMethod(t,v);}finally{owners.pop();}
        }
        @Override public Void visitVariable(VariableTree t, Void v) {
            // Fields only; locals/parameters are not class members.
            if(!owners.isEmpty() && getCurrentPath().getParentPath().getLeaf() instanceof ClassTree) {
                String id=owner()+"#"+t.getName();
                emit("FIELD",t,id,type(t.getType())); annotations(t.getModifiers(),id);
            }
            return super.visitVariable(t,v);
        }
        @Override public Void visitImport(ImportTree t, Void v) {
            emit("IMPORT",t,"",type(t.getQualifiedIdentifier())); return super.visitImport(t,v);
        }
        @Override public Void visitMethodInvocation(MethodInvocationTree t,Void v) {
            var sel=t.getMethodSelect();
            String name=sel instanceof MemberSelectTree m?m.getIdentifier().toString():sel instanceof IdentifierTree i?i.getName().toString():"<dynamic>";
            emit("CALL_UNRESOLVED",t,owner(),name+"/"+t.getArguments().size());
            return super.visitMethodInvocation(t,v);
        }
        @Override public Void visitLambdaExpression(LambdaExpressionTree t,Void v) {
            emit("LAMBDA_UNRESOLVED",t,owner(),""); return super.visitLambdaExpression(t,v);
        }
        @Override public Void visitMemberReference(MemberReferenceTree t,Void v) {
            emit("REFERENCE_UNRESOLVED",t,owner(),t.getName().toString());return super.visitMemberReference(t,v);
        }
    }
}
