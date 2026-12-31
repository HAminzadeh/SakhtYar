package ukg03;

import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

/** Private structured bridge for the existing Spoon/JGraphT analyzer. No application execution. */
public final class SemanticEvidence {
    private static String enc(String s) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(s.getBytes(StandardCharsets.UTF_8));
    }
    private static String site(SemanticGraph.Site s) {
        return enc(s.file()) + "\t" + s.firstLine() + "\t" + s.lastLine() + "\t" + enc(s.executable());
    }
    public static void main(String[] args) throws Exception {
        if (args.length != 2) throw new IllegalArgumentException("root and classpath required");
        Path root = Path.of(args[0]).toRealPath();
        List<String> cp = Files.readAllLines(Path.of(args[1]), StandardCharsets.UTF_8).stream().filter(s -> !s.isBlank()).toList();
        if (cp.size() > 5000 || cp.stream().anyMatch(p -> !Path.of(p).isAbsolute() || !Files.exists(Path.of(p))))
            throw new IllegalArgumentException("invalid classpath");
        var result = SemanticGraph.analyze(root, cp);
        for (var s : result.declarations()) System.out.println("D\t" + site(s));
        for (var c : result.calls()) System.out.println("C\t" + site(c.site()) + "\t" + enc(c.target()) + "\t" + c.status());
        System.out.printf("END\t%d\t%d\t%d\t%d%n", result.declarations().size(), result.calls().size(), result.edges(), result.cycles());
    }
}
