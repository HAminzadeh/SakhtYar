import com.sun.source.tree.*;
import com.sun.source.util.*;
import javax.tools.*;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.io.*;

/** Parse-only explicit JPA table declarations. No application classes executed. */
public class TraceAnnotations {
    static String enc(String x){return Base64.getUrlEncoder().withoutPadding().encodeToString(x.getBytes(StandardCharsets.UTF_8));}
    public static void main(String[] args) throws Exception {
        var compiler=ToolProvider.getSystemJavaCompiler();
        if(compiler==null||Runtime.version().feature()!=21)throw new IllegalStateException("JDK21 required");
        try(var in=new BufferedReader(new InputStreamReader(System.in,StandardCharsets.UTF_8));var fm=compiler.getStandardFileManager(null,Locale.ROOT,StandardCharsets.UTF_8)){
            for(String line;(line=in.readLine())!=null;){
                Path file=Path.of(new String(Base64.getUrlDecoder().decode(line),StandardCharsets.UTF_8));
                var diagnostics=new DiagnosticCollector<JavaFileObject>();
                var task=(JavacTask)compiler.getTask(new StringWriter(),fm,diagnostics,List.of("-proc:none","--source","21"),null,fm.getJavaFileObjects(file));
                var units=task.parse();
                if(diagnostics.getDiagnostics().stream().anyMatch(d->d.getKind()==Diagnostic.Kind.ERROR))continue;
                for(var unit:units){
                    var positions=Trees.instance(task).getSourcePositions();
                    Set<String> imports=new HashSet<>();
                    for(var imp:unit.getImports())if(!imp.isStatic())imports.add(imp.getQualifiedIdentifier().toString());
                    new TreeScanner<Void,Void>(){
                        String recognized(AnnotationTree a){
                            String name=a.getAnnotationType().toString();
                            for(String ns:List.of("jakarta.persistence.","javax.persistence.")){
                                if(name.startsWith(ns))return name.substring(ns.length());
                                if(imports.contains(ns+name))return name;
                            }
                            return "";
                        }
                        public Void visitClass(ClassTree c,Void v){
                            boolean entity=c.getModifiers().getAnnotations().stream().anyMatch(a->recognized(a).equals("Entity"));
                            if(entity)for(var a:c.getModifiers().getAnnotations())if(recognized(a).equals("Table")){
                                String table=null,schema=null;boolean invalid=false;
                                for(var arg:a.getArguments())if(arg instanceof AssignmentTree as){
                                    String key=as.getVariable().toString();
                                    if(key.equals("name")||key.equals("schema")){
                                        if(as.getExpression() instanceof LiteralTree lit && lit.getValue() instanceof String x && x.matches("[a-z_][a-z0-9_]{0,127}")){
                                            if(key.equals("name"))table=x;else schema=x;
                                        }else invalid=true;
                                    }
                                }
                                if(table!=null&&!invalid){
                                    long start=positions.getStartPosition(unit,a),end=positions.getEndPosition(unit,a);
                                    if(start>=0&&end>start)System.out.printf("TABLE\t%s\t%d\t%d\t%s%n",enc(file.toString()),unit.getLineMap().getLineNumber(start),unit.getLineMap().getLineNumber(end-1),enc((schema==null?"":schema+".")+table));
                                }
                            }
                            return super.visitClass(c,v);
                        }
                    }.scan(unit,null);
                }
            }
        }
    }
}
