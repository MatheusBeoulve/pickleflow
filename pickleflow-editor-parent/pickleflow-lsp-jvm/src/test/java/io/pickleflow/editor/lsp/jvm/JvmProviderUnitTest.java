package io.pickleflow.editor.lsp.jvm;

import io.pickleflow.editor.lsp.api.GlueSnapshot;
import io.pickleflow.editor.lsp.api.SourceLocation;
import io.pickleflow.editor.lsp.api.WorkspaceContext;
import io.pickleflow.gherkin.model.step.StepType;
import io.pickleflow.gherkin.model.vocabulary.VocabularyProblem;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.tools.JavaCompiler;
import javax.tools.ToolProvider;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;

import static org.assertj.core.api.Assertions.assertThat;

class JvmProviderUnitTest {

    @Test
    void testsJvmWorkspaceRootsDiscoveryAndOptions(@TempDir Path tempDir) throws IOException {
        Path empty = Files.createDirectories(tempDir.resolve("empty"));
        JvmGlueProvider provider = new JvmGlueProvider();
        assertThat(provider.id()).isEqualTo("pickleflow-jvm");
        assertThat(provider.priority()).isEqualTo(100);
        assertThat(provider.watchPatterns()).containsExactly("**/*.class");
        assertThat(provider.supports(WorkspaceContext.of(List.of(empty)))).isFalse();
        assertThat(provider.load(WorkspaceContext.of(List.of(empty)))).isEqualTo(GlueSnapshot.EMPTY);

        // Multi-module discovery + ignored dirs (.git, node_modules)
        Path modA = Files.createDirectories(tempDir.resolve("mod-a/target/classes"));
        Path modB = Files.createDirectories(tempDir.resolve("mod-b/build/classes/java/main"));
        Files.createDirectories(tempDir.resolve(".git/target/classes"));
        Files.createDirectories(tempDir.resolve("node_modules/target/classes"));
        Path srcA = Files.createDirectories(tempDir.resolve("mod-a/src/main/java"));

        WorkspaceContext multiCtx = WorkspaceContext.of(List.of(tempDir, tempDir.resolve("nonexistent")));
        assertThat(JvmWorkspaceRoots.classRoots(multiCtx)).containsExactlyInAnyOrder(modA, modB);
        assertThat(JvmWorkspaceRoots.sourceRoots(multiCtx)).containsExactly(srcA);
        assertThat(provider.supports(multiCtx)).isTrue();

        Path regularFile = Files.writeString(tempDir.resolve("not-a-dir.jar"), "", StandardCharsets.UTF_8);

        // Explicit classpath/sourcepath options (relative, absolute, blank segments, missing)
        WorkspaceContext optCtx = new WorkspaceContext(
                List.of(tempDir),
                Map.of(
                        JvmWorkspaceRoots.OPTION_CLASSPATH,
                        "mod-a/target/classes" + File.pathSeparator + " " + File.pathSeparator
                                + modB + File.pathSeparator + "missing",
                        JvmWorkspaceRoots.OPTION_SOURCEPATH,
                        "mod-a/src/main/java" + File.pathSeparator + regularFile));
        assertThat(JvmWorkspaceRoots.classRoots(optCtx)).containsExactly(modA, modB);
        assertThat(JvmWorkspaceRoots.sourceRoots(optCtx)).containsExactly(srcA);
    }

    @Test
    void testsJavaSourceLocatorEdgeCases(@TempDir Path srcRoot) throws IOException {
        assertThat(JavaSourceLocator.findType(List.of(), "com.acme.Foo")).isEmpty();
        assertThat(JavaSourceLocator.findType(List.of(srcRoot), "com.acme.Missing")).isEmpty();

        Path pkgDir = Files.createDirectories(srcRoot.resolve("com/acme"));
        Path file = pkgDir.resolve("Outer.java");
        Files.writeString(file, """
                package com.acme;
                // class Outer comment
                /* comment */
                public class Outer {
                    public record Inner() {}
                    // void commented(int x) {}
                    public void helper() {
                        targetMethod();
                    }
                    public void targetMethod(
                            java.util.Map<String, Integer> map,
                            String name) {
                        return;
                    }
                    public void fallbackOnly() {}
                }
                """, StandardCharsets.UTF_8);

        assertThat(JavaSourceLocator.findType(List.of(srcRoot), "com.acme.Outer"))
                .map(SourceLocation::line).contains(4);
        assertThat(JavaSourceLocator.findType(List.of(srcRoot), "com.acme.Outer$Inner"))
                .map(SourceLocation::line).contains(5);
        assertThat(JavaSourceLocator.findMethod(List.of(srcRoot), "com.acme.Outer", "targetMethod", 2))
                .map(SourceLocation::line).contains(10);
        // Unknown param count falls back to first match; missing method falls back to type line
        assertThat(JavaSourceLocator.findMethod(List.of(srcRoot), "com.acme.Outer", "targetMethod", 9))
                .map(SourceLocation::line).contains(10);
        assertThat(JavaSourceLocator.findMethod(List.of(srcRoot), "com.acme.Outer", "targetMethod"))
                .map(SourceLocation::line).contains(10);
        assertThat(JavaSourceLocator.findMethod(List.of(srcRoot), "com.acme.Outer", "noSuchMethod", 0))
                .map(SourceLocation::line).contains(4);
    }

    @Test
    void testsPackageLevelLibraryGlueJarAndScannerProblems(@TempDir Path tempDir) throws IOException {
        assertThat(ClassFileGlueScanner.scan(List.of(), List.of())).isEqualTo(GlueSnapshot.EMPTY);

        // Package-level @Glue(visibility = LIBRARY) inside a JAR
        Path classesRoot = Path.of("target/test-classes").toAbsolutePath().normalize();
        String pkgPath = "io/pickleflow/editor/lsp/jvm/pkglib";
        Path pkgJar = tempDir.resolve("pkg-lib.jar");
        try (JarOutputStream jar = new JarOutputStream(Files.newOutputStream(pkgJar))) {
            for (String entry : List.of("package-info.class", "PkgLibraryStep.class")) {
                String name = pkgPath + "/" + entry;
                jar.putNextEntry(new JarEntry(name));
                jar.write(Files.readAllBytes(classesRoot.resolve(name)));
                jar.closeEntry();
            }
        }
        GlueSnapshot pkgSnapshot = ClassFileGlueScanner.scan(List.of(pkgJar), List.of());
        assertThat(pkgSnapshot.vocabulary().stepTypes())
                .extracting(StepType::pattern)
                .containsExactly("package library step");

        // Multi-line generic overload & direct DocString & explicit deprecated reason from SampleGlue
        GlueSnapshot sample = ClassFileGlueScanner.scan(
                List.of(classesRoot),
                List.of(Path.of("src/test/java").toAbsolutePath().normalize()));
        StepType mapOverload = sample.vocabulary().stepTypes().stream()
                .filter(s -> s.pattern().equals("overload map {word} and {word}"))
                .findFirst()
                .orElseThrow();
        assertThat(mapOverload.parameters()).hasSize(3);
        StepType docStep = sample.vocabulary().stepTypes().stream()
                .filter(s -> s.pattern().equals("raw docstring follows:"))
                .findFirst()
                .orElseThrow();
        assertThat(docStep.argument()).isEqualTo(StepType.Argument.DOC_STRING);
        StepType depStep = sample.vocabulary().stepTypes().stream()
                .filter(s -> s.pattern().equals("explicitly deprecated step"))
                .findFirst()
                .orElseThrow();
        assertThat(depStep.deprecatedReason()).isEqualTo("use new step");

        // Compile isolated broken glue class in @TempDir to test Scanner VocabularyProblems
        JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
        if (compiler != null) {
            Path srcDir = Files.createDirectories(tempDir.resolve("src/bad"));
            Path outDir = Files.createDirectories(tempDir.resolve("out"));
            Path badFile = srcDir.resolve("BadGlue.java");
            Files.writeString(badFile, """
                    package bad;
                    import io.pickleflow.glue.annotation.api.ParameterType;
                    import io.pickleflow.glue.annotation.api.Step;
                    public class BadGlue {
                        @ParameterType(value = "{dup}", regexps = "\\\\d+")
                        public int dup1(String s) { return 0; }
                        @ParameterType(value = "{dup}", regexps = "\\\\w+")
                        public int dup2(String s) { return 0; }
                        @ParameterType(value = "{badre}", regexps = "[unclosed")
                        public String badRe(String s) { return s; }
                        @Step("")
                        public void emptyStep() {}
                    }
                    """, StandardCharsets.UTF_8);
            int exit = compiler.run(null, null, null,
                    "-cp", System.getProperty("java.class.path"),
                    "-d", outDir.toString(),
                    badFile.toString());
            assertThat(exit).isZero();

            GlueSnapshot badSnap = ClassFileGlueScanner.scan(List.of(outDir), List.of(srcDir));
            assertThat(badSnap.problems())
                    .extracting(VocabularyProblem::code)
                    .contains(VocabularyProblem.Code.DUPLICATE, VocabularyProblem.Code.INVALID);
        }
    }
}
