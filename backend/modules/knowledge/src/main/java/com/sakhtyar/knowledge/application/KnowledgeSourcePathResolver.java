package com.sakhtyar.knowledge.application;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.LinkOption;

/** Physical corpus location may change; persisted document identity must not. */
public final class KnowledgeSourcePathResolver {
    private static final String LEGACY = "DocumentationOfLawsAndRegulations";
    private static final String CURRENT = "knowledge/raw-documents";

    private KnowledgeSourcePathResolver() { }

    public static Path defaultRoot(Path repo) {
        Path current = repo.resolve(CURRENT);
        return Files.isDirectory(current) ? current : repo.resolve(LEGACY);
    }

    public static boolean isCorpusPath(Path repo, Path requested) {
        Path root = repo.toAbsolutePath().normalize();
        Path absolute = (requested.isAbsolute() ? requested : root.resolve(requested)).toAbsolutePath().normalize();
        return absolute.startsWith(root.resolve(LEGACY)) || absolute.startsWith(root.resolve(CURRENT));
    }

    /** Only alias the exact repository corpus prefix; never search by filename. */
    public static Path physical(Path repo, Path requested) {
        Path root = repo.toAbsolutePath().normalize();
        Path absolute = (requested.isAbsolute() ? requested : root.resolve(requested)).toAbsolutePath();
        for (Path part : absolute) {
            if (part.toString().equals("..")) throw new IllegalArgumentException("Parent traversal in source path");
        }
        Path normalized = absolute.normalize();
        Path oldRoot = root.resolve(LEGACY);
        Path newRoot = root.resolve(CURRENT);
        Path candidate = normalized;
        if (normalized.startsWith(oldRoot) && Files.isDirectory(newRoot)) {
            if (Files.exists(oldRoot, LinkOption.NOFOLLOW_LINKS))
                throw new IllegalArgumentException("Ambiguous legacy and current corpus roots");
            candidate = newRoot.resolve(oldRoot.relativize(normalized));
        }
        try {
            Path realRoot = root.toRealPath();
            Path real = candidate.toRealPath();
            if (!real.startsWith(realRoot)) throw new IllegalArgumentException("Source outside repository");
            if (candidate.startsWith(newRoot) && !real.startsWith(newRoot.toRealPath()))
                throw new IllegalArgumentException("Source outside corpus");
            return real;
        } catch (IOException e) {
            throw new IllegalArgumentException("Source cannot be resolved: " + requested, e);
        }
    }

    /** Stable key for existing rows keyed on the legacy absolute path. Not a filesystem read. */
    public static Path historicalKey(Path repo, Path physical) {
        Path root = repo.toAbsolutePath().normalize();
        Path current = root.resolve(CURRENT);
        Path absolute = physical.toAbsolutePath().normalize();
        return absolute.startsWith(current) ? root.resolve(LEGACY).resolve(current.relativize(absolute)) : absolute;
    }
}
