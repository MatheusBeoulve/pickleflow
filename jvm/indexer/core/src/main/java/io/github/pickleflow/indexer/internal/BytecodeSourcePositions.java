package io.github.pickleflow.indexer.internal;

import io.github.pickleflow.gherkin.model.Location;
import io.github.pickleflow.gherkin.model.SourceLocation;
import io.github.pickleflow.glue.rules.GlueExports;
import io.github.pickleflow.interchange.bindings.Bindings;
import io.github.pickleflow.interchange.diagnostic.DiagnosticReport;
import org.jboss.jandex.ClassInfo;
import org.jboss.jandex.DotName;
import org.jboss.jandex.MethodInfo;
import org.jspecify.annotations.Nullable;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.Label;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Lazily reads {@code SourceFile} and {@code LineNumberTable} attributes from compiled JVM bytecode via ASM
 * ({@link ClassReader#SKIP_FRAMES}) so vocabulary entries, bindings, and glue diagnostics carry source locations across
 * Java, Kotlin, Groovy, and Scala without source parsing.
 */
public final class BytecodeSourcePositions implements GlueExports.Positions<ClassInfo, MethodInfo> {

    private final List<Path> classesDirs;
    private final JandexAnnotationModel.ClassBytesLookup fallback;
    private final Map<DotName, @Nullable ClassPositions> cache = new HashMap<>();

    public BytecodeSourcePositions(List<Path> classesDirs, JandexAnnotationModel.ClassBytesLookup fallback) {
        this.classesDirs = List.copyOf(classesDirs);
        this.fallback = fallback;
    }

    @Override
    public @Nullable SourceLocation forClass(ClassInfo type) {
        DotName owner = type.name();
        ClassPositions pos = positions(owner);
        if (pos == null) {
            return null;
        }
        Location at = pos.classLine > 0 ? new Location(pos.classLine, 1) : Location.UNKNOWN;
        return new SourceLocation(pos.uri, at, simpleName(owner));
    }

    @Override
    public @Nullable SourceLocation forMethod(ClassInfo type, MethodInfo method) {
        DotName owner = type.name();
        ClassPositions pos = positions(owner);
        if (pos == null) {
            return null;
        }
        int line = pos.lineOf(method);
        Location at = line > 0 ? new Location(line, 1) : Location.UNKNOWN;
        return new SourceLocation(pos.uri, at, simpleName(owner) + "." + method.name());
    }

    @Override
    public Bindings.@Nullable Source bindingSource(ClassInfo type, @Nullable MethodInfo method) {
        DotName owner = type.name();
        ClassPositions pos = positions(owner);
        if (pos == null) {
            return null;
        }
        if (method != null) {
            int line = pos.lineOf(method);
            return new Bindings.Source(pos.uri, line, line > 0 ? 1 : 0, simpleName(owner) + "." + method.name());
        }
        int line = pos.classLine;
        return new Bindings.Source(pos.uri, line, line > 0 ? 1 : 0, simpleName(owner));
    }

    @Override
    public DiagnosticReport.@Nullable Location diagnosticLocation(ClassInfo type, @Nullable MethodInfo method) {
        ClassPositions pos = positions(type.name());
        if (pos == null) {
            return null;
        }
        int line = method != null ? pos.lineOf(method) : pos.classLine;
        DiagnosticReport.Region region = line > 0 ? new DiagnosticReport.Region(line, 1, line, 1) : null;
        return new DiagnosticReport.Location(pos.uri, region);
    }

    private @Nullable ClassPositions positions(DotName owner) {
        if (cache.containsKey(owner)) {
            return cache.get(owner);
        }
        ClassPositions loaded = read(owner);
        cache.put(owner, loaded);
        return loaded;
    }

    private @Nullable ClassPositions read(DotName owner) {
        String resourcePath = owner.toString().replace('.', '/') + ".class";
        byte[] bytes = readBytes(resourcePath);
        if (bytes == null) {
            return null;
        }
        @Nullable String[] sourceFile = new @Nullable String[1];
        Map<String, Integer> methodLines = new HashMap<>();
        int[] minClassLine = {Integer.MAX_VALUE};
        ClassReader reader = new ClassReader(bytes);
        reader.accept(new ClassVisitor(Opcodes.ASM9) {
            @Override
            public void visitSource(@Nullable String source, @Nullable String debug) {
                sourceFile[0] = source;
            }

            @Override
            public MethodVisitor visitMethod(int access, String name, String descriptor,
                                             @Nullable String signature, String @Nullable [] exceptions) {
                String key = name + descriptor;
                return new MethodVisitor(Opcodes.ASM9) {
                    private int minLine = Integer.MAX_VALUE;

                    @Override
                    public void visitLineNumber(int line, Label start) {
                        if (line > 0 && line < minLine) {
                            minLine = line;
                        }
                    }

                    @Override
                    public void visitEnd() {
                        if (minLine != Integer.MAX_VALUE) {
                            methodLines.put(key, minLine);
                            if (minLine < minClassLine[0]) {
                                minClassLine[0] = minLine;
                            }
                        }
                    }
                };
            }
        }, ClassReader.SKIP_FRAMES);

        String uri = toUri(owner, sourceFile[0]);
        if (uri == null) {
            return null;
        }
        int classLine = minClassLine[0] == Integer.MAX_VALUE ? 0 : minClassLine[0];
        return new ClassPositions(uri, classLine, methodLines);
    }

    private byte @Nullable [] readBytes(String resourcePath) {
        for (Path dir : classesDirs) {
            Path file = dir.resolve(resourcePath);
            if (Files.isRegularFile(file)) {
                try {
                    return Files.readAllBytes(file);
                } catch (IOException ignored) {
                    // fall through to next entry
                }
            }
        }
        try (InputStream in = fallback.open(resourcePath)) {
            return in == null ? null : in.readAllBytes();
        } catch (IOException ignored) {
            return null;
        }
    }

    private static @Nullable String toUri(DotName owner, @Nullable String sourceFile) {
        if (sourceFile == null || sourceFile.isBlank()) {
            return null;
        }
        String pkg = owner.packagePrefix();
        String combined = pkg == null || pkg.isEmpty() ? sourceFile : pkg.replace('.', '/') + "/" + sourceFile;
        String normalized = combined.replace('\\', '/');
        try {
            new URI(normalized);
            return normalized;
        } catch (URISyntaxException ignored) {
            return null;
        }
    }

    private static String simpleName(DotName owner) {
        String name = owner.toString();
        int sep = Math.max(name.lastIndexOf('.'), name.lastIndexOf('$'));
        return sep >= 0 ? name.substring(sep + 1) : name;
    }

    private record ClassPositions(String uri, int classLine, Map<String, Integer> methodLines) {
        int lineOf(MethodInfo method) {
            Integer line = methodLines.get(method.name() + BytecodeBridgeWriter.methodDescriptor(method));
            return line != null ? line : 0;
        }
    }
}
