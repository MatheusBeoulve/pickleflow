package io.pickleflow.editor.lsp.jvm;

import io.pickleflow.editor.lsp.api.GlueSnapshot;
import io.pickleflow.editor.lsp.api.SourceLocation;
import io.pickleflow.editor.lsp.api.WorkspaceContext;
import io.pickleflow.gherkin.model.step.ParameterTypeSchema;
import io.pickleflow.gherkin.model.step.StepType;
import io.pickleflow.gherkin.model.tag.TagType;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;

import static org.assertj.core.api.Assertions.assertThat;

class ClassFileGlueScannerTest {

    @Test
    void scansMetaTagsStepAnnotationsParameterTypesDocStringTypesAndSourceLocations() {
        Path classes = Path.of("target/test-classes").toAbsolutePath().normalize();
        Path sources = Path.of("src/test/java").toAbsolutePath().normalize();

        GlueSnapshot snapshot = ClassFileGlueScanner.scan(List.of(classes), List.of(sources));
        assertThat(snapshot.problems()).isEmpty();
        assertThat(snapshot.fingerprint()).startsWith("sha256:");

        // @Meta tag and its source location
        assertThat(snapshot.vocabulary().tagTypes())
                .extracting(TagType::name)
                .contains("Fast");
        TagType fastTag = snapshot.vocabulary().tagType("Fast").orElseThrow();
        SourceLocation tagLocation = snapshot.tagLocations().get(fastTag.id());
        assertThat(tagLocation).isNotNull();
        assertThat(tagLocation.uri().toString()).endsWith("FastTag.java");
        assertThat(tagLocation.line()).isGreaterThan(1);

        // @ParameterType and @DocStringType
        assertThat(snapshot.vocabulary().parameterType("{cents}"))
                .map(ParameterTypeSchema::type)
                .contains("long");
        assertThat(snapshot.vocabulary().docStringTypes()).contains("json", "application/json");

        // Steps: @Given/@When/@Then (meta-annotated over @Step), multi-hop @ArrangeStep, @DataTableType param,
        // @DocStringType param, repeatable @Step, @Deprecated, and overloaded methods
        assertThat(snapshot.vocabulary().stepTypes())
                .extracting(StepType::pattern)
                .contains(
                        "a cart worth {cents}",
                        "a customer with items:",
                        "these registered customers:",
                        "the order is submitted:",
                        "the receipt is ready",
                        "^the receipt shows (\\d+) cents$",
                        "everything is settled",
                        "overload zero",
                        "overload {int}");

        StepType arrange = stepByPattern(snapshot, "a customer with items:");
        assertThat(arrange.kind()).isEqualTo(StepType.Kind.GIVEN);
        assertThat(arrange.argument()).isEqualTo(StepType.Argument.DATA_TABLE);
        assertThat(arrange.description()).isEqualTo("Composed arrange step");

        StepType customers = stepByPattern(snapshot, "these registered customers:");
        assertThat(customers.kind()).isEqualTo(StepType.Kind.GIVEN);
        assertThat(customers.argument()).isEqualTo(StepType.Argument.DATA_TABLE);

        StepType submit = stepByPattern(snapshot, "the order is submitted:");
        assertThat(submit.argument()).isEqualTo(StepType.Argument.DOC_STRING);

        StepType settled = stepByPattern(snapshot, "everything is settled");
        assertThat(settled.deprecated()).isTrue();

        SourceLocation arrangeLoc = snapshot.stepLocations().get(arrange.id());
        assertThat(arrangeLoc).isNotNull();
        assertThat(arrangeLoc.uri().toString()).endsWith("SampleGlue.java");
        assertThat(arrangeLoc.line()).isGreaterThan(10);

        // Method overload disambiguation: 0-arg vs 1-arg overloads resolve to distinct lines
        StepType overloadZero = stepByPattern(snapshot, "overload zero");
        StepType overloadInt = stepByPattern(snapshot, "overload {int}");
        SourceLocation zeroLoc = snapshot.stepLocations().get(overloadZero.id());
        SourceLocation intLoc = snapshot.stepLocations().get(overloadInt.id());
        assertThat(zeroLoc).isNotNull();
        assertThat(intLoc).isNotNull();
        assertThat(intLoc.line()).isGreaterThan(zeroLoc.line());
    }

    @Test
    void filtersExternalJarStepsByGlueLibraryVisibility(@TempDir Path tempDir) throws IOException {
        Path classesRoot = Path.of("target/test-classes").toAbsolutePath().normalize();
        String pkgPath = "io/pickleflow/editor/lsp/jvm/jarfixtures";
        Path jarFile = tempDir.resolve("glue-lib.jar");
        try (JarOutputStream jar = new JarOutputStream(Files.newOutputStream(jarFile))) {
            for (String className : List.of("LibraryGlueFixture.class", "ProjectGlueFixture.class")) {
                String entryName = pkgPath + "/" + className;
                jar.putNextEntry(new JarEntry(entryName));
                jar.write(Files.readAllBytes(classesRoot.resolve(entryName)));
                jar.closeEntry();
            }
        }

        GlueSnapshot jarSnapshot = ClassFileGlueScanner.scan(List.of(jarFile), List.of());
        assertThat(jarSnapshot.vocabulary().stepTypes())
                .extracting(StepType::pattern)
                .containsExactly("library glue step");
    }

    @Test
    void jvmGlueProviderCachesUnchangedSnapshotByFingerprint() {
        Path classes = Path.of("target/test-classes").toAbsolutePath().normalize();
        Path sources = Path.of("src/test/java").toAbsolutePath().normalize();
        WorkspaceContext context = new WorkspaceContext(
                List.of(),
                Map.of(
                        JvmWorkspaceRoots.OPTION_CLASSPATH, classes.toString(),
                        JvmWorkspaceRoots.OPTION_SOURCEPATH, sources.toString()));

        JvmGlueProvider provider = new JvmGlueProvider();
        GlueSnapshot first = provider.load(context);
        GlueSnapshot second = provider.load(context);
        assertThat(second).isSameAs(first);
    }

    private static StepType stepByPattern(GlueSnapshot snapshot, String pattern) {
        return snapshot.vocabulary().stepTypes().stream()
                .filter(s -> s.pattern().equals(pattern))
                .findFirst()
                .orElseThrow();
    }
}
