package io.pickleflow.editor.lsp.jvm;

import io.pickleflow.editor.lsp.api.GlueSnapshot;
import io.pickleflow.editor.lsp.api.SourceLocation;
import io.pickleflow.editor.lsp.api.WorkspaceContext;
import io.pickleflow.gherkin.model.step.ParameterTypeSchema;
import io.pickleflow.gherkin.model.step.StepType;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.tools.JavaCompiler;
import javax.tools.ToolProvider;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class JvmAuditRegressionTest {

    @Test
    void supportsRepeatableComposedStepsFiltersJarConvertersAndPreservesGenerics(@TempDir Path tempDir)
            throws IOException {
        JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
        assumeTrue(compiler != null);

        Path src = Files.createDirectories(tempDir.resolve("src"));
        Path classes = Files.createDirectories(tempDir.resolve("classes"));
        Path pkg = Files.createDirectories(src.resolve("audit"));

        Path repeatedAnn = pkg.resolve("RepeatedGiven.java");
        Files.writeString(repeatedAnn, """
                package audit;
                import io.pickleflow.annotation.api.AliasFor;
                import io.pickleflow.gherkin.model.step.StepType;
                import io.pickleflow.glue.annotation.api.Step;
                import java.lang.annotation.Repeatable;
                import java.lang.annotation.Retention;
                import java.lang.annotation.RetentionPolicy;

                @Retention(RetentionPolicy.RUNTIME)
                @Repeatable(RepeatedGiven.List.class)
                @Step(kind = StepType.Kind.GIVEN)
                public @interface RepeatedGiven {
                    @AliasFor(annotation = Step.class)
                    String value();

                    @Retention(RetentionPolicy.RUNTIME)
                    @interface List {
                        RepeatedGiven[] value();
                    }
                }
                """, StandardCharsets.UTF_8);

        Path appGlue = pkg.resolve("AppGlue.java");
        Files.writeString(appGlue, """
                package audit;
                import io.pickleflow.glue.annotation.api.DataTableType;
                import io.pickleflow.glue.annotation.api.DocStringType;
                import io.pickleflow.glue.annotation.api.Step;
                import java.util.List;

                public class AppGlue {
                    public record UserRow(String name) {}

                    @DataTableType
                    public List<UserRow> convertUsers() { return List.of(); }

                    @DocStringType("yaml")
                    public String convertYaml(String raw) { return raw; }

                    @RepeatedGiven("first repeated step")
                    @RepeatedGiven("second repeated step")
                    public void repeatedMethod() {}

                    @Step("users exist:")
                    public void withUsers(List<UserRow> rows) {}

                    @Step("items {string} exist")
                    public void withStrings(List<String> items) {}

                    @Step("yaml {word} says")
                    public void withYamlString(String val) {}
                }
                """, StandardCharsets.UTF_8);

        Path jarGlue = pkg.resolve("HiddenJarGlue.java");
        Files.writeString(jarGlue, """
                package audit;
                import io.pickleflow.glue.annotation.api.DataTableType;
                import io.pickleflow.glue.annotation.api.DocStringType;
                import io.pickleflow.glue.annotation.api.ParameterType;

                public class HiddenJarGlue {
                    public record SecretTable(String v) {}
                    public record SecretDoc(String v) {}

                    @ParameterType(value = "{secret}", regexps = "SECRET")
                    public String secret(String s) { return s; }

                    @DataTableType
                    public SecretTable secretTable() { return new SecretTable(""); }

                    @DocStringType("secret-doc")
                    public SecretDoc secretDoc() { return new SecretDoc(""); }
                }
                """, StandardCharsets.UTF_8);

        int compiled = compiler.run(null, null, null,
                "-cp", System.getProperty("java.class.path"),
                "-d", classes.toString(),
                repeatedAnn.toString(), appGlue.toString(), jarGlue.toString());
        assertThat(compiled).isZero();

        // Package HiddenJarGlue into an external JAR without @Glue(visibility = LIBRARY)
        Path hiddenJar = tempDir.resolve("hidden.jar");
        try (JarOutputStream jar = new JarOutputStream(Files.newOutputStream(hiddenJar))) {
            for (String entry : List.of(
                    "audit/HiddenJarGlue.class",
                    "audit/HiddenJarGlue$SecretTable.class",
                    "audit/HiddenJarGlue$SecretDoc.class")) {
                jar.putNextEntry(new JarEntry(entry));
                jar.write(Files.readAllBytes(classes.resolve(entry)));
                jar.closeEntry();
            }
        }
        Files.delete(classes.resolve("audit/HiddenJarGlue.class"));
        Files.delete(classes.resolve("audit/HiddenJarGlue$SecretTable.class"));
        Files.delete(classes.resolve("audit/HiddenJarGlue$SecretDoc.class"));

        GlueSnapshot snap = ClassFileGlueScanner.scan(List.of(classes, hiddenJar), List.of(src));

        // 1. Repeatable composed annotation preserves both bindings
        assertThat(snap.vocabulary().stepTypes())
                .extracting(StepType::pattern)
                .contains("first repeated step", "second repeated step");

        // 2. Non-library external JAR does not leak @ParameterType or @DocStringType in Pass 1
        assertThat(snap.vocabulary().parameterTypes())
                .extracting(ParameterTypeSchema::placeholder)
                .doesNotContain("{secret}");
        assertThat(snap.vocabulary().docStringTypes()).doesNotContain("secret-doc");

        // 3. Parameterized List<UserRow> matches DATA_TABLE, while List<String> and String stay captures
        StepType usersStep = snap.vocabulary().stepTypes().stream()
                .filter(s -> s.pattern().equals("users exist:")).findFirst().orElseThrow();
        assertThat(usersStep.argument()).isEqualTo(StepType.Argument.DATA_TABLE);
        assertThat(usersStep.parameters()).isEmpty();

        StepType stringsStep = snap.vocabulary().stepTypes().stream()
                .filter(s -> s.pattern().equals("items {string} exist")).findFirst().orElseThrow();
        assertThat(stringsStep.argument()).isEqualTo(StepType.Argument.NONE);
        assertThat(stringsStep.parameters()).hasSize(1);

        StepType yamlStep = snap.vocabulary().stepTypes().stream()
                .filter(s -> s.pattern().equals("yaml {word} says")).findFirst().orElseThrow();
        assertThat(yamlStep.argument()).isEqualTo(StepType.Argument.NONE);
        assertThat(yamlStep.parameters()).hasSize(1);
    }

    @Test
    void locatesSingleLineAnnotatedMethodsQuotedOverloadsInnerClassesAndOversizedFiles(@TempDir Path srcRoot)
            throws IOException {
        Path pkg = Files.createDirectories(srcRoot.resolve("loc"));
        Path sample = pkg.resolve("Outer.java");
        Files.writeString(sample, """
                package loc;
                public class Outer {
                    @Given("single line") public void singleLine() {}

                    public void overloaded(@Param("a, b") String first /* , c */) {}
                    public void overloaded(String a, String b) {}

                    public void shared() {}

                    public static class Inner {
                        public void shared() {}
                    }
                }
                """, StandardCharsets.UTF_8);

        assertThat(JavaSourceLocator.findMethod(List.of(srcRoot), "loc.Outer", "singleLine", 0))
                .map(SourceLocation::line).contains(3);
        assertThat(JavaSourceLocator.findMethod(List.of(srcRoot), "loc.Outer", "overloaded", 2))
                .map(SourceLocation::line).contains(6);
        assertThat(JavaSourceLocator.findMethod(List.of(srcRoot), "loc.Outer", "overloaded", 1))
                .map(SourceLocation::line).contains(5);
        assertThat(JavaSourceLocator.findMethod(List.of(srcRoot), "loc.Outer$Inner", "shared", 0))
                .map(SourceLocation::line).contains(11);

        // Oversized Java source file should return empty/skip reading rather than OOMing
        Path huge = pkg.resolve("Huge.java");
        try (RandomAccessFile raf = new RandomAccessFile(huge.toFile(), "rw")) {
            raf.setLength(11L * 1024 * 1024);
        }
        assertThat(JavaSourceLocator.findType(List.of(srcRoot), "loc.Huge")).isEmpty();
    }

    @Test
    void workspaceDiscoveryHandlesDepth2ModulesWithoutDescendingIntoIgnoredDirs(@TempDir Path root)
            throws IOException {
        Path modDepth1 = Files.createDirectories(root.resolve("module-a/target/classes"));
        Path modDepth2 = Files.createDirectories(root.resolve("group/module-b/build/classes/java/main"));
        Files.createDirectories(root.resolve(".git/sub/target/classes"));
        Files.createDirectories(root.resolve("node_modules/pkg/target/classes"));

        List<Path> roots = JvmWorkspaceRoots.classRoots(WorkspaceContext.of(List.of(root)));
        assertThat(roots).containsExactlyInAnyOrder(modDepth1, modDepth2);
        try (Stream<Path> s = Files.list(root)) {
            assertThat(s).isNotEmpty();
        }

        // Relative jvm.classpath / jvm.sourcepath with empty workspace roots must not resolve against server CWD
        WorkspaceContext emptyRootsRel = new WorkspaceContext(
                List.of(),
                Map.of(
                        JvmWorkspaceRoots.OPTION_CLASSPATH, "target/classes",
                        JvmWorkspaceRoots.OPTION_SOURCEPATH, "src/main/java"));
        assertThat(JvmWorkspaceRoots.classRoots(emptyRootsRel)).isEmpty();
        assertThat(JvmWorkspaceRoots.sourceRoots(emptyRootsRel)).isEmpty();
    }

    @Test
    void inheritsLibraryVisibilityForNestedClassesInExternalJarsAndSkipsConditionCalls(@TempDir Path tempDir)
            throws IOException {
        JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
        assumeTrue(compiler != null);

        Path src = Files.createDirectories(tempDir.resolve("src"));
        Path classes = Files.createDirectories(tempDir.resolve("classes"));
        Path pkg = Files.createDirectories(src.resolve("nested"));

        Path outerLib = pkg.resolve("OuterLibrary.java");
        Files.writeString(outerLib, """
                package nested;
                import io.pickleflow.glue.annotation.api.Glue;
                import io.pickleflow.glue.annotation.api.Step;

                @Glue(visibility = Glue.Visibility.LIBRARY)
                public class OuterLibrary {
                    public static class InnerGlue {
                        public void helper() {
                            if (innerStep()) {
                                return;
                            }
                        }

                        @Step("nested library step")
                        public boolean innerStep() { return true; }
                    }
                }
                """, StandardCharsets.UTF_8);

        Path outerProject = pkg.resolve("OuterProject.java");
        Files.writeString(outerProject, """
                package nested;
                import io.pickleflow.glue.annotation.api.Step;

                public class OuterProject {
                    public static class InnerHidden {
                        @Step("hidden nested project step")
                        public void hidden() {}
                    }
                }
                """, StandardCharsets.UTF_8);

        int compiled = compiler.run(null, null, null,
                "-cp", System.getProperty("java.class.path"),
                "-d", classes.toString(),
                outerLib.toString(), outerProject.toString());
        assertThat(compiled).isZero();

        Path jarFile = tempDir.resolve("nested-lib.jar");
        try (JarOutputStream jar = new JarOutputStream(Files.newOutputStream(jarFile))) {
            for (String entry : List.of(
                    "nested/OuterLibrary.class",
                    "nested/OuterLibrary$InnerGlue.class",
                    "nested/OuterProject.class",
                    "nested/OuterProject$InnerHidden.class")) {
                jar.putNextEntry(new JarEntry(entry));
                jar.write(Files.readAllBytes(classes.resolve(entry)));
                jar.closeEntry();
            }
        }

        GlueSnapshot snap = ClassFileGlueScanner.scan(List.of(jarFile), List.of(src));
        assertThat(snap.vocabulary().stepTypes())
                .extracting(StepType::pattern)
                .containsExactly("nested library step");

        StepType nestedStep = snap.vocabulary().stepTypes().get(0);
        assertThat(snap.stepLocations().get(nestedStep.id()))
                .isNotNull()
                .extracting(SourceLocation::line)
                .isEqualTo(15);
    }
}
