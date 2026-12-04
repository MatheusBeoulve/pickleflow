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
                .isEqualTo(new ParameterTypeSchema("cents", "{cents}", List.of("\\d+"), 0, "", "long", ""));
        assertThat(new ParameterTypeSchema("cents", "$cents", List.of("\\d+"), 0, "", "long", "").placeholder())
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
        assertThatThrownBy(() -> new ParameterTypeSchema("n", " ", List.of("x"), 0, "", "int", ""))
                .hasMessage("parameter type n needs a placeholder");
        assertThatThrownBy(() -> new ParameterTypeSchema("n", "{\nn}", List.of("x"), 0, "", "int", ""))
                .hasMessage("the placeholder of parameter type n breaks a line");
        assertThatThrownBy(() -> ParameterTypeSchema.of("n", List.of(), "int"))
                .hasMessage("parameter type n needs at least one regexp");
        assertThatThrownBy(() -> ParameterTypeSchema.of("n", " ", "int"))
                .hasMessage("parameter type n cannot hold a blank regexp");
        assertThatThrownBy(() -> new ParameterTypeSchema("n", "{n}", List.of("(x)"), -1, "", "int", ""))
                .hasMessage("the value group of parameter type n is negative");
    }

    @Test
    void itsRegularExpressionsAreCheckedWhenItIsMade() {
        assertThatThrownBy(() -> ParameterTypeSchema.of("bad", "[oops", "String"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageStartingWith("parameter type bad has an invalid regexp '[oops': ");
        assertThatThrownBy(() -> new ParameterTypeSchema("code", "{code}", List.of("#(\\w+)", "\\w+"), 1, "", "String",
                ""))
                .as("every alternative needs the value group")
                .hasMessage("parameter type code has no group 1 in its regexp '\\w+'");
        assertThatThrownBy(() -> new ParameterTypeSchema("code", "{code}", List.of("[(](\\w)(?:x)"), 2, "", "String",
                "")).as("brackets and non-capturing groups are no groups").hasMessageContaining("has no group 2");
        ParameterTypeSchema percent = new ParameterTypeSchema("pct", "{pct}", List.of("(a|b)-(?<n>\\d+)%"), 2, "", "int",
                "");
        assertThat(percent.valueGroup()).as("a named group counts in order").isEqualTo(2);
        assertThatThrownBy(() -> new ParameterTypeSchema("n", "{n}", List.of("x"), 0, "\\\\", "int", ""))
                .hasMessage("the escape of parameter type n is more than one character");
    }

    @Test
    void unescapingDropsEachEscapeKeepingWhatItEscapes() {
        ParameterTypeSchema string = ParameterTypeSchema.defaults().stream()
                .filter(type -> type.name().equals("string")).findFirst().orElseThrow();

        assertThat(string.escape()).isEqualTo("\\");
        assertThat(string.valueGroup()).isEqualTo(1);
        assertThat(string.unescape("say \\\"hi\\\" \\\\ \\n")).isEqualTo("say \"hi\" \\ n");
        assertThat(string.unescape("trailing \\")).as("a last escape stays").isEqualTo("trailing \\");
        assertThat(string.unescape("plain")).isEqualTo("plain");
        assertThat(ParameterTypeSchema.of("w", "\\S+", "String").unescape("a\\b")).as("no escape").isEqualTo("a\\b");
    }

    @Test
    void aVocabularyHoldsTheWholeSetStartingWithTheDefaults() {
        ParameterTypeSchema money = new ParameterTypeSchema("money", "$money", List.of("\\d+"), 0, "", "long", "");
        ParameterTypeSchema wholeInt = ParameterTypeSchema.of("int", "\\d+", "int");

        assertThat(GherkinVocabulary.standard().parameterTypes()).isEqualTo(ParameterTypeSchema.defaults());
        GherkinVocabulary added = GherkinVocabulary.builder().parameterType(money).parameterType(wholeInt).build();
        assertThat(added.parameterTypes()).hasSize(ParameterTypeSchema.defaults().size() + 1).contains(money);
        assertThat(added.parameterType("int")).as("in place of the default").contains(wholeInt);
        assertThat(GherkinVocabulary.builder().replaceParameterTypes(List.of(money)).build().parameterTypes())
                .containsExactly(money);
        assertThatThrownBy(() -> GherkinVocabulary.builder()
                .parameterType(new ParameterTypeSchema("integer", "{int}", List.of("\\d+"), 0, "", "int", "")).build())
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Duplicate parameter type placeholder: {int}");
    }
}
