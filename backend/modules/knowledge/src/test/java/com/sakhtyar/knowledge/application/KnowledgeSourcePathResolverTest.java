package com.sakhtyar.knowledge.application;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.Files;
import java.nio.file.Path;
import static org.junit.jupiter.api.Assertions.*;

class KnowledgeSourcePathResolverTest {
    @TempDir Path directory;

    @Test void oldAbsoluteAndRelativePathsResolveToSamePhysicalDocument() throws Exception {
        Path repo = directory.toRealPath();
        Path current = Files.createDirectories(repo.resolve("knowledge/raw-documents/قوانین"));
        Path document = Files.writeString(current.resolve("سند.pdf"), "synthetic");
        Path legacy = repo.resolve("DocumentationOfLawsAndRegulations/قوانین/سند.pdf");
        assertEquals(document, KnowledgeSourcePathResolver.physical(repo, legacy));
        assertEquals(document, KnowledgeSourcePathResolver.physical(repo,
                Path.of("DocumentationOfLawsAndRegulations/قوانین/سند.pdf")));
        assertEquals(legacy, KnowledgeSourcePathResolver.historicalKey(repo, document));
    }

    @Test void rejectsAmbiguityMissingDocumentsAndTraversal() throws Exception {
        Path repo = Files.createDirectory(directory.resolve("repo")).toRealPath();
        Files.createDirectories(repo.resolve("knowledge/raw-documents"));
        Path legacy = repo.resolve("DocumentationOfLawsAndRegulations");
        assertThrows(IllegalArgumentException.class, () -> KnowledgeSourcePathResolver.physical(repo, legacy.resolve("missing.pdf")));
        assertThrows(IllegalArgumentException.class, () -> KnowledgeSourcePathResolver.physical(repo, legacy.resolve("../outside.pdf")));
        Path outside = Files.writeString(directory.resolve("outside.pdf"), "outside");
        assertThrows(IllegalArgumentException.class, () -> KnowledgeSourcePathResolver.physical(repo, outside));
        Files.createDirectory(legacy);
        assertThrows(IllegalArgumentException.class, () -> KnowledgeSourcePathResolver.physical(repo, legacy));
    }
}
