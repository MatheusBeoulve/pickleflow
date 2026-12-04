package io.pickleflow.gherkin.model.step;

import io.pickleflow.gherkin.model.vocabulary.GherkinVocabulary;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ParameterTypeSchemaTest {

    @Test
    void aParameterTypeIsWrittenAsCucumberWritesItUnlessItSaysOtherwise() {
        assertThat(ParameterTypeSchema.of("cents", "\\d+", "long"))
                .isEqualTo(new ParameterTypeSchema("cents", "{cents}", List.of("\\d+"), 0, "long", ""));
        assertThat(new ParameterTypeSchema("cents", "$cents", List.of("\\d+"), 0, "long", "").placeholder())
                .isEqualTo("$cents");
    }

    @Test
    void aBlankTypeIsAny() {
        assertThat(ParameterTypeSchema.of("x", ".+", "").type()).isEqualTo(ParameterTypeSchema.ANY);
        assertThat(ParameterTypeSchema.of("x", ".+", " ").type()).isEqualTo("any");
    }

    @Test
    void theDefaultsAreTheCucumberSet() {
        assertThat(ParameterTypeSchema.defaults()).extracting(ParameterTypeSchema::placeholder).containsExactly(
                "{int}", "{byte}", "{short}", "{long}", "{biginteger}", "{float}", "{double}", "{bigdecimal}",
                "{word}", "{string}", "{}");
        assertThat(ParameterTypeSchema.defaults()).extracting(ParameterTypeSchema::type).containsExactly(
                "int", "byte", "short", "long", "BigInteger", "float", "double", "BigDecimal", "String", "String",
                "any");
    }

    @Test
    void whatAParameterTypeNeeds() {
        assertThatThrownBy(() -> ParameterTypeSchema.of(" ", "x", "int"))
                .isInstanceOf(IllegalArgumentException.class).hasMessage("a parameter type needs a name");
        assertThatThrownBy(() -> new ParameterTypeSchema("n", " ", List.of("x"), 0, "int", ""))
                .hasMessage("parameter type n needs a placeholder");
        assertThatThrownBy(() -> new ParameterTypeSchema("n", "{\nn}", List.of("x"), 0, "int", ""))
                .hasMessage("the placeholder of parameter type n breaks a line");
        assertThatThrownBy(() -> ParameterTypeSchema.of("n", List.of(), "int"))
                .hasMessage("parameter type n needs at least one regexp");
        assertThatThrownBy(() -> ParameterTypeSchema.of("n", " ", "int"))
                .hasMessage("parameter type n cannot hold a blank regexp");
        assertThatThrownBy(() -> new ParameterTypeSchema("n", "{n}", List.of("(x)"), -1, "int", ""))
                .hasMessage("the value group of parameter type n is negative");
    }

    @Test
    void aVocabularyHoldsTheWholeSetStartingWithTheDefaults() {
        ParameterTypeSchema money = new ParameterTypeSchema("money", "$money", List.of("\\d+"), 0, "long", "");
        ParameterTypeSchema wholeInt = ParameterTypeSchema.of("int", "\\d+", "int");

        assertThat(GherkinVocabulary.standard().parameterTypes()).isEqualTo(ParameterTypeSchema.defaults());
        GherkinVocabulary added = GherkinVocabulary.builder().parameterType(money).parameterType(wholeInt).build();
        assertThat(added.parameterTypes()).hasSize(ParameterTypeSchema.defaults().size() + 1).contains(money);
        assertThat(added.parameterType("int")).as("in place of the default").contains(wholeInt);
        assertThat(GherkinVocabulary.builder().parameterTypes(List.of(money)).build().parameterTypes())
                .containsExactly(money);
        assertThatThrownBy(() -> GherkinVocabulary.builder()
                .parameterType(new ParameterTypeSchema("integer", "{int}", List.of("\\d+"), 0, "int", "")).build())
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Duplicate parameter type placeholder: {int}");
    }
}
