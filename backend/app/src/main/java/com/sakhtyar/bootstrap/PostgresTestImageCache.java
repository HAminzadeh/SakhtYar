package com.sakhtyar.bootstrap;

import java.io.*;
import java.nio.channels.FileChannel;
import java.nio.channels.OverlappingFileLockException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.HexFormat;
import java.util.List;
import java.util.Properties;
import java.util.concurrent.TimeUnit;
import static java.nio.file.LinkOption.NOFOLLOW_LINKS;
import static java.nio.file.StandardOpenOption.*;

/** Offline-first cache of the official PostgreSQL image used by the isolated history tests.
 * Never starts a container, modifies a volume, or changes the application DB image. */
public final class PostgresTestImageCache {
    static final String IMAGE = "postgres:17";
    static final String REGISTRY_IMAGE = "docker.io/library/postgres:17";
    private static final Duration SHORT = Duration.ofSeconds(30), LONG = Duration.ofMinutes(30);
    private static final String ID_PATTERN = "sha256:[0-9a-f]{64}";
    private static final String HASH_PATTERN = "[0-9a-f]{64}";
    private final Path directory;
    private final Docker docker;

    record Result(int exit, String output) {}
    @FunctionalInterface interface Docker {
        Result run(Duration timeout, boolean live, String... args) throws IOException, InterruptedException;
    }
    record Identity(String id, String platform) {}
    record Entry(String id, String platform, String hash, long size) {
        String filename() { return "postgres17-" + hash + ".tar"; }
    }

    public PostgresTestImageCache(Path root) { this(root, new Cli(root)); }
    PostgresTestImageCache(Path root, Docker docker) {
        directory = root.toAbsolutePath().normalize().resolve(".local/docker-images/postgres17-test");
        this.docker = docker;
    }

    public void ensure(boolean allowPull) throws IOException, InterruptedException {
        // Reject symlinked cache components; the manifest is local trusted configuration, not a signature.
        for (Path p : List.of(directory.getParent().getParent(), directory.getParent(), directory)) {
            if (Files.exists(p, NOFOLLOW_LINKS) && !Files.isDirectory(p, NOFOLLOW_LINKS))
                throw new IOException("Unsafe cache directory: " + p.getFileName());
            Files.createDirectories(p);
        }
        Path lock = directory.resolve("cache.lock");
        if (Files.exists(lock, NOFOLLOW_LINKS) && !Files.isRegularFile(lock, NOFOLLOW_LINKS))
            throw new IOException("Unsafe cache lock");
        try (FileChannel channel = FileChannel.open(lock, CREATE, WRITE, NOFOLLOW_LINKS)) {
            java.nio.channels.FileLock held = null;
            long deadline = System.nanoTime() + Duration.ofMinutes(35).toNanos();
            while (held == null) {
                try { held = channel.tryLock(); } catch (OverlappingFileLockException ignored) { }
                if (held == null) {
                    if (System.nanoTime() >= deadline) throw new IOException("Image cache lock timeout");
                    log("Waiting for another image cache operation");
                    Thread.sleep(2000);
                }
            }
            try (var acquired = held) { ensureLocked(allowPull); }
        }
    }

    private void ensureLocked(boolean allowPull) throws IOException, InterruptedException {
        String platform = daemonPlatform();
        Identity current = inspect();
        Path manifest = directory.resolve("manifest.properties");
        if (Files.exists(manifest, NOFOLLOW_LINKS)) {
            Entry entry = readEntry(manifest);
            if (!entry.platform().equals(platform)) throw new IOException("Cached image platform mismatch; use the matching host or a separately reviewed cache");
            Path archive = directory.resolve(entry.filename());
            log("Checking archived image size and SHA-256");
            verifyArchive(archive, entry);
            if (current != null) {
                if (!current.id().equals(entry.id()) || !current.platform().equals(platform))
                    throw new IOException("Local postgres:17 differs from cached identity; refusing to replace an existing tag automatically");
                log("Image and archive already verified: " + entry.id());
                return;
            }
            log("Restoring missing postgres:17 from local archive (no network)");
            require(docker.run(LONG, true, "load", "--input", archive.toString()), "docker load");
            Identity restored = inspect();
            if (restored == null || !restored.id().equals(entry.id()) || !restored.platform().equals(platform))
                throw new IOException("Restored image identity mismatch; do not use this tag until reviewed");
            log("Restored and verified: " + restored.id());
            return;
        }
        if (current == null) {
            if (!allowPull) throw new IOException("Image and cache missing; network pull disabled");
            log("No local image/cache; pulling official " + REGISTRY_IMAGE);
            require(docker.run(LONG, true, "pull", REGISTRY_IMAGE), "docker pull");
            current = inspect();
            if (current == null) throw new IOException("Downloaded image not found under postgres:17");
        } else {
            log("Using existing local postgres:17 as first-use cache baseline");
        }
        if (!platform.equals(current.platform())) throw new IOException("Local image platform mismatch");
        save(current, manifest);
    }

    private String daemonPlatform() throws IOException, InterruptedException {
        Result result = docker.run(SHORT, false, "info", "--format", "{{.OSType}}/{{.Architecture}}");
        require(result, "Docker daemon check");
        return platform(result.output().strip());
    }
    private static String platform(String value) throws IOException {
        String normalized = value.replace("/x86_64", "/amd64").replace("/aarch64", "/arm64");
        if (!normalized.matches("linux/(amd64|arm64)")) throw new IOException("Unsupported Docker platform");
        return normalized;
    }
    private Identity inspect() throws IOException, InterruptedException {
        Result result = docker.run(SHORT, false, "image", "inspect", IMAGE, "--format", "{{.Id}}|{{.Os}}/{{.Architecture}}");
        if (result.exit() != 0) {
            // An arbitrary daemon/CLI error must not be interpreted as image absence.
            String s = result.output().toLowerCase(java.util.Locale.ROOT);
            if (s.contains("no such image") || s.contains("no such object")) return null;
            throw new IOException("Docker image inspection failed (exit " + result.exit() + ")");
        }
        String[] parts = result.output().strip().split("\\|", -1);
        if (parts.length != 2 || !parts[0].matches(ID_PATTERN)) throw new IOException("Invalid Docker image identity");
        return new Identity(parts[0], platform(parts[1]));
    }
    private void save(Identity expected, Path manifest) throws IOException, InterruptedException {
        Path temp = Files.createTempFile(directory, "image-", ".part");
        Path tempManifest = null;
        try {
            log("Saving Docker image archive (image layers only, no database data)");
            require(docker.run(LONG, true, "save", "--output", temp.toString(), IMAGE), "docker save");
            Identity after = inspect();
            if (!expected.equals(after)) throw new IOException("Image tag changed during save");
            long size = Files.size(temp);
            if (size <= 0) throw new IOException("Empty image archive");
            Entry entry = new Entry(expected.id(), expected.platform(), hash(temp), size);
            try (var f = FileChannel.open(temp, WRITE)) { f.force(true); }
            Path archive = directory.resolve(entry.filename());
            if (Files.exists(archive, NOFOLLOW_LINKS)) verifyArchive(archive, entry);
            else Files.move(temp, archive, StandardCopyOption.ATOMIC_MOVE);
            Properties props = new Properties();
            props.setProperty("format", "1"); props.setProperty("image", IMAGE);
            props.setProperty("imageId", entry.id()); props.setProperty("platform", entry.platform());
            props.setProperty("sha256", entry.hash()); props.setProperty("sizeBytes", Long.toString(entry.size()));
            tempManifest = Files.createTempFile(directory, "manifest-", ".part");
            try (var out = Files.newOutputStream(tempManifest, TRUNCATE_EXISTING)) { props.store(out, "SakhtYar PostgreSQL test image cache"); }
            try (var f = FileChannel.open(tempManifest, WRITE)) { f.force(true); }
            Files.move(tempManifest, manifest, StandardCopyOption.ATOMIC_MOVE);
            log("Archive saved: " + archive + " (" + size + " bytes)");
        } finally {
            Files.deleteIfExists(temp);
            if (tempManifest != null) Files.deleteIfExists(tempManifest);
        }
    }
    private static Entry readEntry(Path manifest) throws IOException {
        if (!Files.isRegularFile(manifest, NOFOLLOW_LINKS) || Files.size(manifest) > 8192) throw new IOException("Invalid image cache manifest");
        Properties props = new Properties();
        try (var in = Files.newInputStream(manifest, NOFOLLOW_LINKS)) { props.load(in); }
        String id = props.getProperty("imageId", ""), hash = props.getProperty("sha256", "");
        if (!"1".equals(props.getProperty("format")) || !IMAGE.equals(props.getProperty("image")) || !id.matches(ID_PATTERN) || !hash.matches(HASH_PATTERN))
            throw new IOException("Invalid image cache manifest fields");
        try {
            long size = Long.parseLong(props.getProperty("sizeBytes", ""));
            if (size <= 0) throw new NumberFormatException();
            return new Entry(id, platform(props.getProperty("platform", "")), hash, size);
        } catch (NumberFormatException e) { throw new IOException("Invalid archive size in manifest"); }
    }
    private static void verifyArchive(Path file, Entry entry) throws IOException {
        if (!Files.isRegularFile(file, NOFOLLOW_LINKS) || Files.size(file) != entry.size() || !hash(file).equals(entry.hash()))
            throw new IOException("Image archive missing or corrupted; refusing load/pull until reviewed");
    }
    private static String hash(Path file) throws IOException {
        try {
            var digest = MessageDigest.getInstance("SHA-256");
            try (var in = Files.newInputStream(file, NOFOLLOW_LINKS)) {
                byte[] buffer = new byte[1024 * 1024]; int n;
                while ((n = in.read(buffer)) != -1) digest.update(buffer, 0, n);
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (java.security.NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }
    private static void require(Result r, String operation) throws IOException {
        if (r.exit() != 0) throw new IOException(operation + " failed (exit " + r.exit() + ")");
    }
    private static void log(String message) { System.out.println("[SakhtYar PostgreSQL test image] " + message); }

    private record Cli(Path root) implements Docker {
        public Result run(Duration timeout, boolean live, String... args) throws IOException, InterruptedException {
            var command = new java.util.ArrayList<String>(); command.add("docker"); command.addAll(List.of(args));
            ProcessBuilder builder = new ProcessBuilder(command).directory(root.toFile());
            if (live) builder.redirectOutput(ProcessBuilder.Redirect.INHERIT).redirectError(ProcessBuilder.Redirect.INHERIT);
            Process process = builder.start();
            var output = new ByteArrayOutputStream();
            var errors = new ByteArrayOutputStream();
            Thread reader = live ? null : capture(process.getInputStream(), output);
            Thread errReader = live ? null : capture(process.getErrorStream(), errors);
            long start = System.nanoTime();
            try {
                while (!process.waitFor(5, TimeUnit.SECONDS)) {
                    long elapsed = System.nanoTime() - start;
                    if (elapsed >= timeout.toNanos()) throw new IOException("Docker " + args[0] + " timed out");
                    if (live) log("Docker " + args[0] + " running: " + Duration.ofNanos(elapsed).toSeconds() + "s");
                }
                if (reader != null) {
                    reader.join(5000); errReader.join(5000);
                    if (reader.isAlive() || errReader.isAlive()) throw new IOException("Docker output did not close");
                }
                int exit = process.exitValue();
                return new Result(exit, output.toString(StandardCharsets.UTF_8) + (exit == 0 ? "" : "\n" + errors.toString(StandardCharsets.UTF_8)));
            } finally {
                if (process.isAlive()) process.destroyForcibly();
                if (reader != null && reader.isAlive()) reader.interrupt();
                if (errReader != null && errReader.isAlive()) errReader.interrupt();
            }
        }
        private static Thread capture(InputStream stream, ByteArrayOutputStream target) {
            return Thread.startVirtualThread(() -> {
                try (var in = stream) {
                    byte[] b = new byte[4096]; int n;
                    while ((n = in.read(b)) != -1) if (target.size() < 65536) target.write(b, 0, Math.min(n, 65536-target.size()));
                } catch (IOException ignored) { }
            });
        }
    }

    /** Source-file CLI shares exactly the same implementation as application startup. */
    public static void main(String[] args) throws Exception {
        if (args.length < 1 || args.length > 2 || (args.length == 2 && !"--offline".equals(args[1])))
            throw new IllegalArgumentException("Usage: java PostgresTestImageCache.java <repository-root> [--offline]");
        Path root = Path.of(args[0]).toAbsolutePath().normalize();
        if (!Files.isRegularFile(root.resolve("compose.spring-local.yml"))) throw new IOException("SakhtYar repository root required");
        new PostgresTestImageCache(root).ensure(args.length == 1);
    }
}
