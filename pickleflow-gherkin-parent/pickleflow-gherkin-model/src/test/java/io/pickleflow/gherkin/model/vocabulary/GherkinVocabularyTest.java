package io.pickleflow.gherkin.model.vocabulary;

import io.pickleflow.gherkin.model.ValueSyntax;
import io.pickleflow.gherkin.model.dialect.GherkinDialect;
import io.pickleflow.gherkin.model.dialect.GherkinDialects;
import io.pickleflow.gherkin.model.dialect.TestDialects;
import io.pickleflow.gherkin.model.step.ParameterTypeSchema;
import io.pickleflow.gherkin.model.step.StepType;
import io.pickleflow.gherkin.model.tag.MetaTarget;
import io.pickleflow.gherkin.model.tag.TagType;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class GherkinVocabularyTest {

    @Test
    void mergeOfEmptyCollectionReturnsStandard() {
        assertThat(GherkinVocabulary.merge(List.of())).isSameAs(GherkinVocabulary.standard());
        assertThatThrownBy(() -> GherkinVocabulary.merge(null)).isInstanceOf(NullPointerException.class);
    }

    @Test
    void mergeUnionsEntriesWithFirstWinsAndPreservesTagNameCollisions() {
        TagType firstRetry = new TagType("com.acme.Retry", "Retry", List.of(), "first",
                List.of(MetaTarget.values()), false, "", List.of());
        TagType duplicateIdRetry = new TagType("com.acme.Retry", "Retry", List.of(), "second",
                List.of(MetaTarget.values()), false, "", List.of());
        TagType collidingNameRetry = new TagType("com.other.Retry", "Retry", List.of(), "colliding",
                List.of(MetaTarget.values()), false, "", List.of());

        StepType firstStep = StepType.of("step.a", StepType.Kind.GIVEN, "step a");
        StepType duplicateIdStep = StepType.of("step.a", StepType.Kind.WHEN, "ignored");
        StepType secondStep = StepType.of("step.b", StepType.Kind.THEN, "step b");

        ParameterTypeSchema customIntFirst = new ParameterTypeSchema(
                "{int}", List.of("([0-9]+)"), 0, "", "CustomInt", "first");
        ParameterTypeSchema customIntSecond = new ParameterTypeSchema(
                "{int}", List.of("(\\d+)"), 0, "", "OtherInt", "second");
        ParameterTypeSchema customMoney = new ParameterTypeSchema("{money}", List.of("\\$(\\d+)"), 1, "", "Money", "");

        GherkinVocabulary first = GherkinVocabulary.builder()
                .dialects(GherkinDialects.standard().with(TestDialects.SPANISH, "espanol"))
                .tagTypes(List.of(firstRetry))
                .stepTypes(List.of(firstStep))
                .docStringTypes(List.of("JSON", "sql"))
                .variable("env.url", "first")
                .origin(new GherkinVocabulary.Origin("p1", "2026-01-01T00:00:00Z", "fp1"))
                .build();

        GherkinVocabulary second = GherkinVocabulary.builder()
                .dialects(TestDialects.all())
                .tagTypes(List.of(duplicateIdRetry, collidingNameRetry))
                .stepTypes(List.of(duplicateIdStep, secondStep))
                .parameterType(customIntFirst)
                .parameterType(customMoney)
                .docStringTypes(List.of("json", "yaml", "  "))
                .valueSyntax(ValueSyntax.builder().placeholder("{{", "}}").expression("<%", "%>").build())
                .variable("env.url", "second")
                .variable("env.token", "token")
                .origin(new GherkinVocabulary.Origin("p2", "2026-01-01T00:00:00Z", "fp2"))
                .build();

        GherkinVocabulary third = GherkinVocabulary.builder()
                .parameterType(customIntSecond)
                .valueSyntax(ValueSyntax.builder().placeholder("[[", "]]").expression("{%", "%}").build())
                .build();

        GherkinVocabulary merged = GherkinVocabulary.merge(List.of(first, second, third));

        assertThat(merged.origin()).isNull();
        assertThat(merged.dialects().find("espanol")).contains(TestDialects.SPANISH);
        assertThat(merged.dialects().find("pt")).contains(TestDialects.PORTUGUESE);
        assertThat(merged.dialects().aliases(TestDialects.SPANISH)).containsExactly("espanol");
        assertThat(merged.dialects().find("en")).contains(GherkinDialect.ENGLISH);

        assertThat(merged.tagTypes()).containsExactly(firstRetry, collidingNameRetry);
        assertThat(merged.stepTypes()).containsExactly(firstStep, secondStep);

        assertThat(merged.parameterType("{int}")).contains(customIntFirst);
        assertThat(merged.parameterType("{money}")).contains(customMoney);
        assertThat(merged.parameterType("{string}")).isPresent();

        assertThat(merged.docStringTypes()).containsExactly("JSON", "sql", "yaml");
        assertThat(merged.variables()).containsExactly(
                new GherkinVocabulary.Variable("env.url", "first"),
                new GherkinVocabulary.Variable("env.token", "token"));
        assertThat(merged.valueSyntax())
                .isEqualTo(ValueSyntax.builder().placeholder("{{", "}}").expression("<%", "%>").build());
    }
}
