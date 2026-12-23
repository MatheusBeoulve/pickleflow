package io.github.pickleflow.gherkin.model.step;

import io.github.pickleflow.gherkin.model.vocabulary.GherkinVocabulary;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ParameterTypeSchemaTest {

    @Test
    void aParameterTypeKeepsWhatItIsGivenAndCopiesItsList() {
        List<String> regexps = new ArrayList<>(List.of("\\d+"));
        ParameterTypeSchema cents = new ParameterTypeSchema("$cents", regexps, 0, "", "long", "in cents");
        regexps.add("x");

        assertThat(cents).extracting(ParameterTypeSchema::placeholder, ParameterTypeSchema::regexps,
                ParameterTypeSchema::valueGroup, ParameterTypeSchema::escape, ParameterTypeSchema::type,
                ParameterTypeSchema::description)
                .containsExactly("$cents", List.of("\\d+"), 0, "", "long", "in cents");
    }

    @Test
    void aBlankTypeIsAny() {
        assertThat(new ParameterTypeSchema("{x}", List.of(".+"), 0, "", "", "").type())
                .isEqualTo(ParameterTypeSchema.ANY);
        assertThat(new ParameterTypeSchema("{x}", List.of(".+"), 0, "", " ", "").type()).isEqualTo("any");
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
        assertThatThrownBy(() -> new ParameterTypeSchema(" ", List.of("x"), 0, "", "int", ""))
                .isInstanceOf(IllegalArgumentException.class).hasMessage("a parameter type needs a placeholder");
        assertThatThrownBy(() -> new ParameterTypeSchema("{\nn}", List.of("x"), 0, "", "int", ""))
                .hasMessage("a parameter type's placeholder cannot break a line");
        assertThatThrownBy(() -> new ParameterTypeSchema("{n}", List.of(), 0, "", "int", ""))
                .hasMessage("parameter type {n} needs at least one regexp");
        assertThatThrownBy(() -> new ParameterTypeSchema("{n}", List.of(" "), 0, "", "int", ""))
                .hasMessage("parameter type {n} cannot hold a blank regexp");
        assertThatThrownBy(() -> new ParameterTypeSchema("{n}", List.of("(x)"), -1, "", "int", ""))
                .hasMessage("the value group of parameter type {n} is negative");
    }

    @Test
    void anExampleMustMatchOneOfItsRegularExpressions() {
        ParameterTypeSchema sku = new ParameterTypeSchema("{sku}", List.of("[A-Z]{3}-\\d{4}", "\\d{6}"), 0, "", "Sku",
                "", "123456");
        assertThat(sku.example()).isEqualTo("123456");
        assertThat(new ParameterTypeSchema("{sku}", List.of("[A-Z]{3}"), 0, "", "Sku", "").example())
                .as("none by default").isEmpty();
        assertThatThrownBy(() -> new ParameterTypeSchema("{sku}", List.of("[A-Z]{3}-\\d{4}"), 0, "", "Sku", "",
                "abc"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("the example 'abc' of parameter type {sku} matches none of its regexps");
    }

    @Test
    void itsRegularExpressionsAreCheckedWhenItIsMade() {
        assertThatThrownBy(() -> new ParameterTypeSchema("{bad}", List.of("[oops"), 0, "", "String", ""))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageStartingWith("parameter type {bad} has an invalid regexp '[oops': ");
        assertThatThrownBy(() -> new ParameterTypeSchema("{code}", List.of("#(\\w+)", "\\w+"), 1, "", "String", ""))
                .as("every alternative needs the value group")
                .hasMessage("parameter type {code} has no group 1 in its regexp '\\w+'");
        assertThatThrownBy(() -> new ParameterTypeSchema("{code}", List.of("[(](\\w)(?:x)"), 2, "", "String", ""))
                .as("brackets and non-capturing groups are no groups").hasMessageContaining("has no group 2");
        ParameterTypeSchema percent = new ParameterTypeSchema("{pct}", List.of("(a|b)-(?<n>\\d+)%"), 2, "", "int", "");
        assertThat(percent.valueGroup()).as("a named group counts in order").isEqualTo(2);
        assertThatThrownBy(() -> new ParameterTypeSchema("{n}", List.of("x"), 0, "\\\\", "int", ""))
                .hasMessage("the escape of parameter type {n} is more than one character");
    }

    @ParameterizedTest
    @ValueSource(strings = {"(\\w)\\1", "(a)(b)\\2", "(?<c>\\w)\\k<c>", "(?x) a # note", "(?ix:a b)", "(?s)(?x)a",
            "^\\d+$", "\\d+$", "(?:^a|b)", "\\Aa", "a\\z", "a\\Z", "\\Ga"})
    void aRegexpThatCannotStandInsideAStepPatternIsRejected(String regexp) {
        assertThatThrownBy(() -> new ParameterTypeSchema("{p}", List.of(regexp), 0, "", "String", ""))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageStartingWith("parameter type {p} cannot use ")
                .hasMessageEndingWith(" in its regexp '" + regexp + "'");
    }

    @ParameterizedTest
    @ValueSource(strings = {"\\\\1", "\\Q\\1 (?x)\\E", "[\\\\]1", "(?-x)a b", "(?i)abc", "(?<n>\\d)(?<=a)",
            "[^a]+", "[$^]", "\\$\\^", "\\Q^$\\E", "\\\\A"})
    void lookalikesOfThoseAreAllowed(String regexp) {
        assertThat(new ParameterTypeSchema("{p}", List.of(regexp), 0, "", "String", "").regexps())
                .containsExactly(regexp);
    }

    @Test
    void theStringDefaultTakesTheTextInsideItsQuotesWithBackslashEscapes() {
        ParameterTypeSchema string = GherkinVocabulary.standard().parameterType("{string}").orElseThrow();

        assertThat(string.escape()).isEqualTo("\\");
        assertThat(string.valueGroup()).isEqualTo(1);
    }

    @Test
    void aVocabularyHoldsTheWholeSetStartingWithTheDefaultsEachPlaceholderOnce() {
        ParameterTypeSchema money = new ParameterTypeSchema("$money", List.of("\\d+"), 0, "", "long", "");
        ParameterTypeSchema wholeInt = new ParameterTypeSchema("{int}", List.of("\\d+"), 0, "", "int", "");

        assertThat(GherkinVocabulary.standard().parameterTypes()).isEqualTo(ParameterTypeSchema.defaults());
        GherkinVocabulary added = GherkinVocabulary.builder().parameterType(money).parameterType(wholeInt).build();
        assertThat(added.parameterTypes()).hasSize(ParameterTypeSchema.defaults().size() + 1).contains(money);
        assertThat(added.parameterType("{int}")).as("in place of the default").contains(wholeInt);
        assertThat(added.parameterType("int")).as("known by its placeholder").isEmpty();
        assertThat(GherkinVocabulary.builder().replaceParameterTypes(List.of(money)).build().parameterTypes())
                .containsExactly(money);
        assertThatThrownBy(() -> GherkinVocabulary.builder().replaceParameterTypes(List.of(money, money)).build())
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Duplicate parameter type placeholder: $money");
    }
}
