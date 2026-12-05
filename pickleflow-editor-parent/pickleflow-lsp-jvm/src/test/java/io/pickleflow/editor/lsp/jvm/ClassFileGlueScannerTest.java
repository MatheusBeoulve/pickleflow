package io.pickleflow.editor.lsp.jvm;

import io.pickleflow.editor.lsp.api.GlueSnapshot;
import io.pickleflow.editor.lsp.api.SourceLocation;
import io.pickleflow.gherkin.model.step.ParameterTypeSchema;
import io.pickleflow.gherkin.model.step.StepType;
import io.pickleflow.gherkin.model.tag.TagType;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.List;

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
        // @DocStringType param, repeatable @Step, @Deprecated
        assertThat(snapshot.vocabulary().stepTypes())
                .extracting(StepType::pattern)
                .contains(
                        "a cart worth {cents}",
                        "a customer with items:",
                        "these registered customers:",
                        "the order is submitted:",
                        "the receipt is ready",
                        "^the receipt shows (\\d+) cents$",
                        "everything is settled");

        StepType arrange = snapshot.vocabulary().stepTypes().stream()
                .filter(s -> s.pattern().equals("a customer with items:"))
                .findFirst()
                .orElseThrow();
        assertThat(arrange.kind()).isEqualTo(StepType.Kind.GIVEN);
        assertThat(arrange.argument()).isEqualTo(StepType.Argument.DATA_TABLE);
        assertThat(arrange.description()).isEqualTo("Composed arrange step");

        StepType customers = snapshot.vocabulary().stepTypes().stream()
                .filter(s -> s.pattern().equals("these registered customers:"))
                .findFirst()
                .orElseThrow();
        assertThat(customers.kind()).isEqualTo(StepType.Kind.GIVEN);
        assertThat(customers.argument()).isEqualTo(StepType.Argument.DATA_TABLE);

        StepType submit = snapshot.vocabulary().stepTypes().stream()
                .filter(s -> s.pattern().equals("the order is submitted:"))
                .findFirst()
                .orElseThrow();
        assertThat(submit.argument()).isEqualTo(StepType.Argument.DOC_STRING);

        StepType settled = snapshot.vocabulary().stepTypes().stream()
                .filter(s -> s.pattern().equals("everything is settled"))
                .findFirst()
                .orElseThrow();
        assertThat(settled.deprecated()).isTrue();

        SourceLocation arrangeLoc = snapshot.stepLocations().get(arrange.id());
        assertThat(arrangeLoc).isNotNull();
        assertThat(arrangeLoc.uri().toString()).endsWith("SampleGlue.java");
        assertThat(arrangeLoc.line()).isGreaterThan(10);
    }
}
