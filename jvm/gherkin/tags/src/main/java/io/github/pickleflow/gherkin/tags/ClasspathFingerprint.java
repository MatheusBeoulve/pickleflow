package io.github.pickleflow.gherkin.tags;

import io.github.classgraph.ClassGraph;
import io.github.pickleflow.gherkin.model.vocabulary.Vocabularies;
import org.jspecify.annotations.Nullable;

import java.io.File;
import java.io.IOException;
import java.lang.module.ResolvedModule;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileVisitOption;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HexFormat;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.WeakHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Computes a deterministic SHA-256 fingerprint of classpath and module-path roots without opening {@code .jar}
 * archives or parsing class-file bytecode. Only {@code .jar}/archive root metadata and {@code .class} file sizes and
 * modification timestamps contribute to the digest: {@code @Meta} types are found by scanning class files.
 *
 * <p>A class loader with no file roots (classes defined in memory) gets an id of its own, unique in this JVM and
 * across runs, so its fingerprint matches no other loader's, while the same loader keeps the same one.</p>
 */
final class ClasspathFingerprint {

    private static final int MAX_DEPTH = 64;
    /** Tells this JVM's ids of opaque loaders from another run's. */
    private static final String RUN = UUID.randomUUID().toString();
    private static final AtomicLong NEXT_OPAQUE_ID = new AtomicLong();
    private static final Map<ClassLoader, Long> OPAQUE_IDS = Collections.synchronizedMap(new WeakHashMap<>());

    private record DirEntry(String relativePath, String signature) {}

    private ClasspathFingerprint() {}

    static String of(@Nullable ClassLoader loader) {
        MessageDigest digest = sha256();
        feed(digest, "pickleflow-vocab-fp:v2:format=" + Vocabularies.FORMAT + "\n");
        Set<ClassLoader> visited = Collections.newSetFromMap(new IdentityHashMap<>());
        if (loader != null) {
            feed(digest, "loader\n");
            hashLoaderChain(loader, digest, visited);
        } else {
            feed(digest, "loader:null\n");
        }
        hashJvmRoots(digest);
        if (loader == null) {
            ClassLoader context = Thread.currentThread().getContextClassLoader();
            if (context != null && !visited.contains(context)
                    && !context.equals(ClassLoader.getSystemClassLoader())
                    && !context.equals(ClassLoader.getPlatformClassLoader())) {
                feed(digest, "context\n");
                hashLoaderChain(context, digest, visited);
            }
        }
        return "sha256:" + HexFormat.of().formatHex(digest.digest());
    }

    static String ofPaths(Collection<Path> roots) {
        Objects.requireNonNull(roots, "roots");
        MessageDigest digest = sha256();
        feed(digest, "pickleflow-vocab-fp:v2:paths:format=" + Vocabularies.FORMAT + "\n");
        Set<Path> unique = new LinkedHashSet<>();
        for (Path root : roots) {
            Objects.requireNonNull(root, "root");
            unique.add(root.toAbsolutePath().normalize());
        }
        for (Path root : unique) {
            hashRoot(root, digest);
        }
        return "sha256:" + HexFormat.of().formatHex(digest.digest());
    }

    private static void hashLoaderChain(ClassLoader start, MessageDigest digest, Set<ClassLoader> visited) {
        ClassLoader system = ClassLoader.getSystemClassLoader();
        ClassLoader platform = ClassLoader.getPlatformClassLoader();
        for (ClassLoader current = start; current != null && visited.add(current);
                current = current.getParent()) {
            if (current.equals(system)) {
                feed(digest, "builtin:system\n");
            } else if (current.equals(platform)) {
                feed(digest, "builtin:platform\n");
            } else if (current instanceof URLClassLoader urlLoader) {
                feed(digest, "url-loader\n");
                Set<Path> seen = new LinkedHashSet<>();
                for (URL url : urlLoader.getURLs()) {
                    if ("file".equalsIgnoreCase(url.getProtocol())) {
                        Path path = toPath(url);
                        if (path != null) {
                            if (seen.add(path)) {
                                hashRoot(path, digest);
                            }
                            continue;
                        }
                    }
                    feed(digest, "url:" + url.toExternalForm() + "\n");
                }
            } else {
                // Identified by its type and the roots it reads, so the same project's loader, created again in
                // another JVM or after a reload, gets the same fingerprint.
                feed(digest, "custom-loader:" + current.getClass().getName() + "\n");
                Set<Path> seen = new LinkedHashSet<>();
                for (File file : new ClassGraph().overrideClassLoaders(current).ignoreParentClassLoaders()
                        .getClasspathFiles()) {
                    Path path = file.toPath().toAbsolutePath().normalize();
                    if (seen.add(path)) {
                        hashRoot(path, digest);
                    }
                }
                if (seen.isEmpty()) {
                    // No root to read (classes defined in memory, say): nothing tells two such loaders apart but
                    // their identity, so this one's fingerprint cannot match another's, even across runs.
                    long id = OPAQUE_IDS.computeIfAbsent(current, key -> NEXT_OPAQUE_ID.incrementAndGet());
                    feed(digest, "opaque-loader:" + RUN + ":" + id + "\n");
                }
            }
        }
    }

    private static void hashJvmRoots(MessageDigest digest) {
        feed(digest, "jvm\n");
        Set<Path> roots = new LinkedHashSet<>();
        String classpath = Objects.requireNonNullElse(System.getProperty("java.class.path"), "");
        if (!classpath.isEmpty()) {
            char sep = File.pathSeparatorChar;
            int start = 0;
            while (start <= classpath.length()) {
                int end = classpath.indexOf(sep, start);
                if (end < 0) {
                    end = classpath.length();
                }
                String entry = classpath.substring(start, end);
                if (!entry.isBlank()) {
                    roots.add(Path.of(entry).toAbsolutePath().normalize());
                }
                start = end + 1;
            }
        }
        List<Path> modulePaths = new ArrayList<>();
        for (ResolvedModule resolved : ModuleLayer.boot().configuration().modules()) {
            URI location = resolved.reference().location().orElse(null);
            if (location != null && "file".equalsIgnoreCase(location.getScheme())) {
                try {
                    modulePaths.add(Path.of(location).toAbsolutePath().normalize());
                } catch (RuntimeException ignored) {
                    // ignore non-filesystem module location
                }
            }
        }
        modulePaths.sort(Comparator.comparing(Path::toString));
        roots.addAll(modulePaths);
        for (Path root : roots) {
            hashRoot(root, digest);
        }
    }

    private static void hashRoot(Path root, MessageDigest digest) {
        feed(digest, root + "\n");
        try {
            BasicFileAttributes attrs = Files.readAttributes(root, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
            Path walked = root;
            if (attrs.isSymbolicLink()) {
                attrs = Files.readAttributes(root, BasicFileAttributes.class);
                // a walk does not follow the link it starts at, so it starts where the link leads
                walked = root.toRealPath();
            }
            if (attrs.isRegularFile()) {
                feed(digest, "file:" + attrs.size() + ":" + mtime(attrs) + "\n");
            } else if (attrs.isDirectory()) {
                hashDirectory(walked, digest);
            } else {
                feed(digest, "other\n");
            }
        } catch (NoSuchFileException e) {
            feed(digest, "missing\n");
        } catch (IOException e) {
            feed(digest, "error:" + e.getClass().getSimpleName() + "\n");
        }
    }

    private static void hashDirectory(Path root, MessageDigest digest) throws IOException {
        List<DirEntry> entries = new ArrayList<>();
        Files.walkFileTree(root, EnumSet.noneOf(FileVisitOption.class), MAX_DEPTH, new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
                String rel = root.relativize(file).toString().replace('\\', '/');
                if (rel.endsWith(".class")) {
                    entries.add(new DirEntry(rel, "class:" + attrs.size() + ":" + mtime(attrs)));
                }
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFileFailed(Path file, IOException exc) {
                String rel = root.relativize(file).toString().replace('\\', '/');
                entries.add(new DirEntry(rel, "err:" + exc.getClass().getSimpleName()));
                return FileVisitResult.CONTINUE;
            }
        });
        entries.sort(Comparator.comparing(DirEntry::relativePath));
        feed(digest, "dir:" + entries.size() + "\n");
        for (DirEntry entry : entries) {
            feed(digest, entry.relativePath());
            digest.update((byte) 0);
            feed(digest, entry.signature());
            digest.update((byte) 0);
        }
    }

    private static @Nullable Path toPath(URL url) {
        try {
            return Path.of(url.toURI()).toAbsolutePath().normalize();
        } catch (URISyntaxException | IllegalArgumentException e) {
            String raw = url.getPath();
            if (raw != null && !raw.isEmpty()) {
                try {
                    return Path.of(raw).toAbsolutePath().normalize();
                } catch (RuntimeException ignored) {
                    return null;
                }
            }
            return null;
        }
    }

    private static String mtime(BasicFileAttributes attrs) {
        Instant instant = attrs.lastModifiedTime().toInstant();
        return instant.getEpochSecond() + "." + instant.getNano();
    }

    private static MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 not available", e);
        }
    }

    private static void feed(MessageDigest digest, String value) {
        digest.update(value.getBytes(StandardCharsets.UTF_8));
    }
}
