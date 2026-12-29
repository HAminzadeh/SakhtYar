package ukg03;

import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import spoon.Launcher;
import spoon.reflect.code.CtInvocation;
import spoon.reflect.declaration.*;
import spoon.reflect.visitor.filter.TypeFilter;
import org.jgrapht.graph.DefaultDirectedGraph;
import org.jgrapht.graph.DefaultEdge;
import org.jgrapht.alg.connectivity.KosarajuStrongConnectivityInspector;

/** Private, compile-time only. Source declarations are distinguished from external/unknown targets. */
public final class SemanticGraph {
    record Site(String file, int firstLine, int lastLine, String executable) {}
    record Call(Site site, String target, String status) {}
    record Result(List<Site> declarations, List<Call> calls, int cycles, int edges) {}
    static String id(CtExecutable<?> method) {
        CtType<?> type = method.getParent(CtType.class);
        if (type == null) return null;
        return type.getQualifiedName() + "#" + method.getSignature();
    }
    static Site site(CtElement element, Path root, String symbol) {
        var p = element.getPosition();
        if (!p.isValidPosition() || p.getFile() == null) return null;
        Path file;
        try {
            file = p.getFile().toPath().toRealPath();
        } catch (java.io.IOException e) {
            return null;
        }
        if (!file.startsWith(root)) return null;
        return new Site(root.relativize(file).toString().replace('\\','/'), p.getLine(), p.getEndLine(), symbol);
    }
    static Result analyze(Path source, List<String> classpath) {
        Path root;
        try {
            root = source.toRealPath();
        } catch (java.io.IOException e) {
            throw new IllegalArgumentException("Invalid source root", e);
        }
        Launcher launcher = new Launcher();
        launcher.getEnvironment().setComplianceLevel(21);
        launcher.getEnvironment().setNoClasspath(false);
        launcher.getEnvironment().setAutoImports(false);
        launcher.getEnvironment().setSourceClasspath(classpath.toArray(String[]::new));
        launcher.addInputResource(root.toString());
        var model = launcher.buildModel();
        Map<String, Site> symbols = new TreeMap<>();
        Set<String> duplicates = new HashSet<>();
        var graph = new DefaultDirectedGraph<String, DefaultEdge>(DefaultEdge.class);
        for (CtExecutable<?> method : model.getElements(new TypeFilter<>(CtExecutable.class))) {
            if (!(method instanceof CtMethod<?> || method instanceof CtConstructor<?>)) continue;
            String symbol = id(method);
            if (symbol == null) continue;
            Site evidence = site(method, root, symbol);
            if (evidence == null) continue;
            if (symbols.putIfAbsent(symbol, evidence) != null) duplicates.add(symbol);
            if (symbols.size() > 150000) throw new IllegalStateException("symbol limit");
        }
        duplicates.forEach(symbols::remove);
        symbols.keySet().forEach(graph::addVertex);
        List<Call> calls = new ArrayList<>();
        for (CtInvocation<?> call : model.getElements(new TypeFilter<>(CtInvocation.class))) {
            CtExecutable<?> caller = call.getParent(CtExecutable.class);
            if (caller == null) continue;
            String from = id(caller);
            if (!symbols.containsKey(from)) continue;
            Site evidence = site(call, root, from);
            if (evidence == null) continue;
            // getDeclaration does not reflectively load external application classes.
            CtExecutable<?> decl = call.getExecutable().getDeclaration();
            String target = decl == null ? null : id(decl);
            if (target != null && symbols.containsKey(target)) {
                calls.add(new Call(evidence, target, "STATIC_SOURCE_TARGET"));
                // Static target is not a proof of runtime dispatch. Deduplicate edges.
                if (!graph.containsEdge(from,target)) graph.addEdge(from,target);
            } else calls.add(new Call(evidence,"","EXTERNAL_OR_UNRESOLVED"));
            if (calls.size() > 150000) throw new IllegalStateException("call limit");
        }
        int cycles = (int)new KosarajuStrongConnectivityInspector<>(graph).stronglyConnectedSets().stream()
            .filter(s -> s.size() > 1 || (s.size() == 1 && graph.containsEdge(s.iterator().next(),s.iterator().next()))).count();
        calls.sort(Comparator.comparing((Call c)->c.site.file).thenComparingInt(c->c.site.firstLine).thenComparing(c->c.target));
        return new Result(List.copyOf(symbols.values()),List.copyOf(calls),cycles,graph.edgeSet().size());
    }
    public static void main(String[] args) throws Exception {
        if (args.length != 2) throw new IllegalArgumentException("source root and classpath-list required");
        Path root = Path.of(args[0]);
        List<String> cp = Files.readAllLines(Path.of(args[1]), StandardCharsets.UTF_8).stream().filter(s->!s.isBlank()).toList();
        if (cp.size()>5000 || cp.stream().anyMatch(p->!Path.of(p).isAbsolute() || !Files.exists(Path.of(p)))) throw new IllegalArgumentException("invalid classpath");
        Result r = analyze(root,cp);
        long resolved = r.calls.stream().filter(c->c.status.equals("STATIC_SOURCE_TARGET")).count();
        // Output only counts. Source paths and graph symbols remain in-process.
        System.out.printf("UKG03_SEMANTIC declarations=%d callSites=%d sourceTargets=%d externalOrUnresolved=%d callEdges=%d callCycles=%d%n", r.declarations.size(),r.calls.size(),resolved,r.calls.size()-resolved,r.edges,r.cycles);
    }
}
