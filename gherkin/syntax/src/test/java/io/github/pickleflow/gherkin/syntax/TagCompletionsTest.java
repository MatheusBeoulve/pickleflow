package io.github.pickleflow.gherkin.syntax;

import io.github.pickleflow.gherkin.model.tag.AttributeType;
import io.github.pickleflow.gherkin.model.tag.MetaTarget;
import io.github.pickleflow.gherkin.model.tag.TagType;
import org.junit.jupiter.api.Test;

import java.util.List;

import static io.github.pickleflow.gherkin.model.tag.AttributeType.Kind.BOOLEAN;
import static io.github.pickleflow.gherkin.model.tag.AttributeType.Kind.INT;
import static io.github.pickleflow.gherkin.model.tag.AttributeType.Kind.STRING;
import static io.github.pickleflow.gherkin.model.testing.TagTypeBuilder.tagType;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.groups.Tuple.tuple;

/**
 * Tag completion: what ranks first, what a name matches, and what an accepted item writes, with the parts to fill in.
 */
class TagCompletionsTest {

    private static final TagType OWNER = tagType("Owner")
            .description("Who owns it")
            .targets(MetaTarget.FEATURE, MetaTarget.SCENARIO)
            .required(MetaTarget.SCENARIO)
            .attribute("team", AttributeType.of(STRING))
            .build();

    private static final TagType RETRY_POLICY = tagType("RetryPolicy")
            .description("Retries a flaky scenario")
            .targets(MetaTarget.SCENARIO)
            .attribute("attempts", AttributeType.of(INT), 2)
            .attribute("strict", AttributeType.of(BOOLEAN), false)
            .build();

    private static final TagType SEVERITY = tagType("Severity")
            .targets(MetaTarget.SCENARIO)
            .attribute("value", AttributeType.enumOf("Level", List.of("LOW", "MEDIUM", "HIGH")), "MEDIUM")
            .build();

    private static final TagType RERUN = tagType("Rerun")
            .targets(MetaTarget.SCENARIO)
            .deprecated("Use @RetryPolicy")
            .build();

    private static final TagType LOCK = tagType("Lock")
            .targets(MetaTarget.SCENARIO)
            .repeatable()
            .attribute("mode", AttributeType.enumOf("Mode", List.of("READ", "WRITE")), "WRITE")
            .attribute("value", AttributeType.of(STRING))
            .build();

    private static final TagType ENV = tagType("Env")
            .targets(MetaTarget.SCENARIO)
            .attribute("value", AttributeType.of(STRING).arrayOf(), List.of())
            .build();

    private static final GherkinLanguage LANGUAGE = GherkinLanguage.builder()
            .tagTypes(List.of(
                    OWNER,
                    RETRY_POLICY,
                    SEVERITY,
                    RERUN,
                    LOCK,
                    ENV))
            .build();

    /** Completes where {@code ^} is in a scenario's tag line, after a scenario that holds {@code before}. */
    private static List<Completions.Item> onScenario(String before, String tagLine) {
        return complete("# extended: true\nFeature: F\n" + before + "  " + tagLine + "\n  Scenario: B\n    Given b\n");
    }

    private static List<Completions.Item> complete(String textWithCaret) {
        int caret = textWithCaret.indexOf('^');
        String text = textWithCaret.replace("^", "");
        return LANGUAGE.complete(LANGUAGE.parse(text), caret);
    }

    private static Completions.Item item(List<Completions.Item> items, String label) {
        return items.stream().filter(i -> i.label().equals(label)).findFirst().orElseThrow();
    }

    @Test
    void tagsTheElementMustHaveComeFirstThenTheFilesOwnThenTheRestAndDeprecatedOnesLast() {
        List<Completions.Item> items = onScenario("  @Lock(\"db\")\n  Scenario: A\n    Given a\n", "@^");

        assertThat(items).extracting(Completions.Item::label)
                .containsExactly("@Owner", "@Lock", "@RetryPolicy", "@Severity", "@Env", "@Rerun");
        assertThat(item(items, "@Owner").detail()).isEqualTo("required here");
        assertThat(item(items, "@Lock").detail()).isEqualTo("used 1× in this file");
        assertThat(item(items, "@RetryPolicy").detail()).isEqualTo("Retries a flaky scenario");

        String inherited = "# extended: true\n@Owner(team = \"core\")\nFeature: F\n  @^\n  Scenario: B\n    Given b\n";
        assertThat(complete(inherited)).extracting(Completions.Item::label).as("the feature's @Owner holds")
                .startsWith("@Owner", "@RetryPolicy");
        assertThat(item(complete(inherited), "@Owner").detail()).isEqualTo("used 1× in this file");
    }

    @Test
    void namesMatchByPrefixThenByTheStartsOfTheirWordsThenAnywhere() {
        assertThat(onScenario("", "@rp^")).extracting(Completions.Item::label).containsExactly("@RetryPolicy");
        assertThat(onScenario("", "@pol^")).extracting(Completions.Item::label).containsExactly("@RetryPolicy");
        assertThat(onScenario("", "@er^")).extracting(Completions.Item::label)
                .containsExactly("@Owner", "@Severity", "@Rerun");
        assertThat(onScenario("", "@e^")).extracting(Completions.Item::label).as("one letter: no substrings")
                .containsExactly("@Env");
        assertThat(onScenario("", "@RetryPolicy(st^)")).extracting(Completions.Item::label)
                .containsExactly("strict");
        assertThat(onScenario("", "@Severity(value = med^)")).extracting(Completions.Item::label)
                .containsExactly("MEDIUM");
    }

    @Test
    void aTagShowsItsAttributesAndIsInsertedWithItsRequiredOnesToFillIn() {
        List<Completions.Item> items = onScenario("", "@^");
        assertThat(item(items, "@RetryPolicy").tail()).isEqualTo("(attempts: int = 2, strict: boolean = false)");
        assertThat(item(items, "@Severity").tail()).isEqualTo("(value: Level = MEDIUM)");
        assertThat(item(items, "@Rerun").tail()).isEmpty();

        Completions.Item owner = item(items, "@Owner");
        assertThat(owner.insertText()).isEqualTo("@Owner(team = \"\")");
        assertThat(owner.tabStops()).extracting(Completions.TabStop::offset, Completions.TabStop::end,
                Completions.TabStop::name).containsExactly(tuple(15, 15, "team"));

        Completions.Item lock = item(items, "@Lock");
        assertThat(lock.insertText()).as("a lone required value is written bare").isEqualTo("@Lock(\"\")");
        assertThat(lock.tabStops()).extracting(Completions.TabStop::offset).containsExactly(7);

        assertThat(item(items, "@Severity").insertText()).as("nothing required").isEqualTo("@Severity");
    }

    @Test
    void aTagReplacesItsWholeNameAndKeepsTheArgumentsItHas() {
        String text = "# extended: true\nFeature: F\n  @Lo^ck(\"db\")\n  Scenario: B\n    Given b\n";
        Completions.Item lock = item(complete(text), "@Lock");
        assertThat(lock.insertText()).isEqualTo("@Lock");
        assertThat(lock.tabStops()).isEmpty();
        int at = text.indexOf("@Lo");
        assertThat(lock.offset()).isEqualTo(at);
        assertThat(lock.end()).as("all of @Lock, though the caret is inside it").isEqualTo(at + "@Lock".length());
    }

    @Test
    void anAttributeIsInsertedWithItsValueToFillInUnlessItHasOne() {
        List<Completions.Item> items = onScenario("", "@Lock(^)");
        assertThat(items).extracting(Completions.Item::label).as("required first").startsWith("value", "mode");

        Completions.Item mode = item(items, "mode");
        assertThat(mode.insertText()).isEqualTo("mode = WRITE");
        assertThat(mode.tail()).isEqualTo(": Mode = WRITE");
        assertThat(mode.detail()).isEqualTo("optional");
        assertThat(mode.tabStops()).extracting(Completions.TabStop::offset, Completions.TabStop::end,
                Completions.TabStop::choices).containsExactly(tuple(7, 12, List.of("READ", "WRITE")));
        assertThat(item(items, "value").insertText()).isEqualTo("value = \"\"");

        String text = "# extended: true\nFeature: F\n  @RetryPolicy(att^empts = 5)\n  Scenario: B\n    Given b\n";
        Completions.Item attempts = item(complete(text), "attempts");
        assertThat(attempts.insertText()).isEqualTo("attempts");
        assertThat(attempts.end()).isEqualTo(text.indexOf("empts") - 1 + "empts".length());
    }

    @Test
    void valuesOfferTheDefaultAndWhatTheFileWritesMostUsedFirst() {
        String scenarios = """
                  @Lock("cache") @Lock("db")
                  Scenario: A
                    Given a
                  @Lock("db")
                  Scenario: C
                    Given c
                """;
        List<Completions.Item> lone = onScenario(scenarios, "@Lock(^)");
        assertThat(lone).extracting(Completions.Item::label, Completions.Item::tail)
                .containsExactly(tuple("value", ": String"), tuple("mode", ": Mode = WRITE"),
                        tuple("\"db\"", "used 2×"), tuple("\"cache\"", "used 1×"));

        String typed = "# extended: true\nFeature: F\n" + scenarios + "  @Lock(value = \"c^x\")\n  Scenario: B\n";
        Completions.Item cache = item(complete(typed), "\"cache\"");
        String clean = typed.replace("^", "");
        assertThat(cache.offset()).isEqualTo(clean.indexOf("\"cx\""));
        assertThat(cache.end()).as("the whole string").isEqualTo(clean.indexOf("\"cx\"") + 4);

        assertThat(onScenario("", "@Severity(value = ^)"))
                .extracting(Completions.Item::label, Completions.Item::tail)
                .containsExactly(tuple("LOW", ""), tuple("MEDIUM", "default"), tuple("HIGH", ""));
        assertThat(onScenario("  @Severity(HIGH)\n  Scenario: A\n    Given a\n", "@Severity(value = ^)"))
                .extracting(Completions.Item::label, Completions.Item::tail)
                .containsExactly(tuple("HIGH", "used 1×"), tuple("LOW", ""), tuple("MEDIUM", "default"));
    }

    @Test
    void anArrayIsInsertedAsAListToFillIn() {
        Completions.Item list = item(onScenario("", "@Env(value = ^)"), "[ ... ]");
        assertThat(list.insertText()).isEqualTo("[]");
        assertThat(list.tabStops()).extracting(Completions.TabStop::offset).containsExactly(1);

        assertThat(onScenario("  @Env([\"qa\"])\n  Scenario: A\n    Given a\n", "@Env([^])"))
                .extracting(Completions.Item::label).containsExactly("\"qa\"");
    }
}
