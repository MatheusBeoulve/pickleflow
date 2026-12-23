package io.github.pickleflow.gherkin.syntax;

import io.github.pickleflow.gherkin.model.tag.AttributeType;
import io.github.pickleflow.gherkin.model.tag.MetaTarget;
import io.github.pickleflow.gherkin.model.tag.TagAttribute;
import io.github.pickleflow.gherkin.model.tag.TagType;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * What formatting promises for any text that reads without syntax errors: formatting again changes nothing, every
 * token but whitespace stays as it was, in order, and the text means what it meant, with the same diagnostics. Texts
 * are random edits of features, from a fixed seed, so a failure reproduces.
 */
class FormattingPropertiesTest {

    private static final String TAGS = """
            # extended: true
            @Owner( # who
              team = "checkout", # the team
              members = [
                "ana", # lead
                "bo"
              ]
            )
            Feature: Locks
              @smoke @Lock(
                mode = READ, # who may read
                name = 'orders'
              ) @Lock(mode = WRITE, name = "x")
              Scenario: S
                Given x
            """;

    private static final String STEPS = """
            Feature: Shop
              Background:
                Given a shop

              # about the rule
              Rule: Refunds
                @fast
                Scenario Outline: Refund <kind>
                  Given a <kind> cart
                    | sku | qty |
                    # one row
                    | A   | 1   |
                  When I pay:
                    \"""json
                    {"a": 1}
                    \"""
                  Then it is paid

                  Examples: E
                    | kind |
                    | card |
            """;

    /** What edits insert: the characters that open, close or switch constructs, and some words. */
    private static final String ALPHABET = "@#()[]{},='\"|:\n \t<>*-abcGivenScenario";

    private static final int ROUNDS = 2500;

    private static final GherkinLanguage LANGUAGE = GherkinLanguage.builder().tagTypes(List.of(
            tagType("Lock", TagAttribute.of("mode", AttributeType.enumOf("Mode", List.of("READ", "WRITE")), null),
                    TagAttribute.of("name", AttributeType.of(AttributeType.Kind.STRING), null)),
            tagType("Owner", TagAttribute.of("team", AttributeType.of(AttributeType.Kind.STRING), null),
                    TagAttribute.of("members", new AttributeType(AttributeType.Kind.STRING, true, "String", List.of(),
                            null), List.of())))).build();

    @ParameterizedTest
    @ValueSource(strings = {TAGS, STEPS})
    void formattingSettlesAtOnceAndKeepsWhatTheTextSays(String sample) {
        Random random = new Random(7);
        int formatted = 0;
        for (int round = 0; round < ROUNDS; round++) {
            String text = edit(sample, random);
            SyntaxTree tree = LANGUAGE.parse(text);
            if (!tree.errors().isEmpty()) {
                continue;
            }
            formatted++;
            String once = LANGUAGE.format(tree);
            SyntaxTree onceTree = LANGUAGE.parse(once);

            assertThat(LANGUAGE.format(onceTree)).as("formatting again\n%s", text).isEqualTo(once);
            assertThat(significant(onceTree)).as("the tokens of\n%s\nformatted as\n%s", text, once)
                    .isEqualTo(significant(tree));
            assertThat(problems(onceTree)).as("the diagnostics of\n%s\nformatted as\n%s", text, once)
                    .isEqualTo(problems(tree));
        }
        assertThat(formatted).as("edits that read without errors").isGreaterThan(ROUNDS / 10);
    }

    @ParameterizedTest
    @ValueSource(strings = {TAGS, STEPS,
            "Feature: F\n  Scenario: S\n\n\n    | a |\n", "Feature: F\n  Scenario: S\n\n\n    ```\n",
            "Feature: F\n\n\n  | a |\n", "Scenario Outline:\n\n\r```", "Feature: F\n  Scenario: S\n\n\n    # c\n"})
    void formattingSettlesAtOnceEvenWithErrors(String sample) {
        Random random = new Random(11);
        for (int round = 0; round < ROUNDS; round++) {
            String text = round == 0 ? sample : edit(sample, random);
            String once = LANGUAGE.format(LANGUAGE.parse(text));

            assertThat(LANGUAGE.format(LANGUAGE.parse(once))).as("formatting again\n%s", text).isEqualTo(once);
        }
    }

    private static List<String> significant(SyntaxTree tree) {
        List<String> tokens = new ArrayList<>();
        for (SyntaxToken token : tree.root().tokens()) {
            String text = token.text().strip();
            if (token.kind() != TokenKind.WHITESPACE && token.kind() != TokenKind.NEWLINE && !text.isEmpty()) {
                tokens.add(token.kind() + " " + text);
            }
        }
        return tokens;
    }

    private static List<Problem> problems(SyntaxTree tree) {
        return LANGUAGE.diagnostics(tree).stream().map(Diagnostic::problem).toList();
    }

    private static String edit(String sample, Random random) {
        StringBuilder text = new StringBuilder(sample);
        for (int edits = 1 + random.nextInt(4); edits > 0; edits--) {
            int at = random.nextInt(text.length() + 1);
            char c = ALPHABET.charAt(random.nextInt(ALPHABET.length()));
            switch (random.nextInt(3)) {
                case 0 -> text.insert(at, c);
                case 1 -> {
                    if (at < text.length()) {
                        text.deleteCharAt(at);
                    }
                }
                default -> {
                    if (at < text.length()) {
                        text.setCharAt(at, c);
                    }
                }
            }
        }
        return text.toString();
    }

    private static TagType tagType(String name, TagAttribute... attributes) {
        return new TagType("com.acme." + name, name, List.of(), name, List.of(MetaTarget.values()), false, "",
                List.of(attributes));
    }
}
