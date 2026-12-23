package io.github.pickleflow.gherkin.syntax;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.Arrays;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/** Every syntax problem a tool can act on: its code, the text its range marks, its arguments and related range. */
class ProblemsTest {

    private static final GherkinSyntaxParser PARSER = new GherkinSyntaxParser(TestDialects.all());

    /**
     * A text with one problem.
     *
     * @param tags      whether the text is only tags
     * @param marked    the text the problem's range marks
     * @param related   the text its related range marks, or {@code null} for none
     * @param arguments its text arguments, as keys and values
     * @param lists     its list arguments
     */
    record Case(Problem problem, boolean tags, String text, String marked, String related, List<String> arguments,
                Map<String, List<String>> lists) {

        static Case of(Problem problem, boolean tags, String text, String marked, String related, String... arguments) {
            return new Case(problem, tags, text, marked, related, List.of(arguments), Map.of());
        }

        Case withList(String name, String... items) {
            Map<String, List<String>> more = new LinkedHashMap<>(lists);
            more.put(name, List.of(items));
            return new Case(problem, tags, text, marked, related, arguments, more);
        }

        @Override
        public String toString() {
            return problem + ": " + text.replace("\n", "\\n");
        }
    }

    static Stream<Case> cases() {
        String scenario = "Feature: F\n  Scenario: S\n    Given a\n";
        String extended = "# extended: true\n";
        return Stream.of(
                Case.of(Problem.UNEXPECTED_TEXT, false, scenario + "    loose words\n", "loose words", null,
                        "text", "loose words"),
                Case.of(Problem.UNEXPECTED_STEP, false, "    Given orphan\n", "Given orphan", null, "text", "orphan"),
                Case.of(Problem.UNEXPECTED_HEADER, false, "Scenario Outline: early\n", "Scenario Outline: early", null,
                        "keyword", "outline"),
                Case.of(Problem.UNEXPECTED_TABLE, false, "Feature: F\n  | a |\n  | b |\n", "| a |\n  | b |", null),
                Case.of(Problem.UNEXPECTED_DOCSTRING, false, "Feature: F\n  \"\"\"\n  x\n  \"\"\"\n",
                        "\"\"\"\n  x\n  \"\"\"", null),
                Case.of(Problem.BACKGROUND_MISPLACED, false, "Feature: F\n  Background:\n  Scenario: S\n  Background: again\n",
                        "Background: again", "Background:", "scope", "feature"),
                Case.of(Problem.STEP_AFTER_EXAMPLES, false,
                        "Feature: F\n  Scenario Outline: S\n    Examples:\n      | a |\n    Given late\n", "Given late",
                        "Examples:"),
                Case.of(Problem.ARGUMENT_REPEATED, false, scenario + "      | a |\n      \"\"\"\n      x\n      \"\"\"\n",
                        "\"\"\"\n      x\n      \"\"\"", "| a |"),
                Case.of(Problem.ARGUMENT_WITHOUT_STEP, false, "Feature: F\n  Background:\n    | a |\n", "| a |", null),
                Case.of(Problem.ROW_NOT_CLOSED, false, scenario + "      | a | b\n", "| a | b", null),
                Case.of(Problem.ROW_WIDTH, false, scenario + "      | a | b |\n      | c |\n", "| c |", "| a | b |",
                        "cells", "1", "width", "2"),
                Case.of(Problem.DOCSTRING_NOT_CLOSED, false, scenario + "      ```json\n      open\n", "```json", null,
                        "fence", "```"),
                Case.of(Problem.TAGS_WITHOUT_ELEMENT, false, "Feature: F\n  @dangling\n", "@dangling", null),
                Case.of(Problem.TAGS_WITHOUT_ELEMENT, false, "Feature: F\n  @t\n  Given a\n", "@t", "Given a"),
                Case.of(Problem.TAGS_ON_BACKGROUND, false, "Feature: F\n  @t\n  Background:\n", "Background:", "@t"),
                Case.of(Problem.UNKNOWN_LANGUAGE, false, "# language: xx\nFeature: F\n", "# language: xx", null,
                        "language", "xx").withList("known", "en", "es", "pt"),
                Case.of(Problem.EXTENDED_FLAG_INVALID, false, "# extended: maybe\nFeature: F\n", "# extended: maybe", null,
                        "value", "maybe"),
                Case.of(Problem.TAG_NOT_CLOSED, false, extended + "@Owner(\n  team = \"x\"\nFeature: F\n",
                        "@Owner(\n  team = \"x\"", null),
                Case.of(Problem.TAGS_NOT_SEPARATED, true, "@A(1)@B", "@B", null),
                Case.of(Problem.NOT_A_TAG, false, "@a Smoke\nFeature: F\n", "Smoke", null, "text", "Smoke"),
                Case.of(Problem.NOT_A_TAG, true, "@A(1) 2)", "2)", null, "text", "2"),
                Case.of(Problem.TAG_WITHOUT_NAME, true, "@ @B", "@", null),
                Case.of(Problem.ATTRIBUTE_REPEATED, true, "@A(x = 1, x = 2)", "x", "x", "name", "x"),
                Case.of(Problem.TAG_INCOMPLETE, true, "@A(", "@A(", null).withList("expected", "VALUE"),
                Case.of(Problem.TAG_INCOMPLETE, true, "@A(x = 1", "@A(x = 1", null)
                        .withList("expected", "COMMA", "RPAREN"),
                Case.of(Problem.UNEXPECTED_TOKEN, true, "@A(x = 1 y = 2)", "y", null, "found", "y")
                        .withList("expected", "COMMA", "RPAREN"),
                Case.of(Problem.UNEXPECTED_TOKEN, true, "@A([1, 2})", "}", null, "found", "}")
                        .withList("expected", "COMMA", "RBRACKET"),
                Case.of(Problem.NULL_VALUE, true, "@A(null)", "null", null),
                Case.of(Problem.STRING_NOT_CLOSED, true, "@A(\"open)", "\"open)", null),
                Case.of(Problem.ESCAPE_INVALID, true, "@A(\"\\q\")", "\\q", null, "escape", "\\q"),
                Case.of(Problem.ESCAPE_INVALID, true, "@A(\"\\u12\")", "\\u12", null, "escape", "\\u12"),
                Case.of(Problem.TAG_TOO_DEEP, true, "@A(" + "[".repeat(TagGrammar.MAX_NESTING + 1) + "1"
                        + "]".repeat(TagGrammar.MAX_NESTING + 1) + ")", "[", null, "max",
                        String.valueOf(TagGrammar.MAX_NESTING)));
    }

    @ParameterizedTest
    @MethodSource("cases")
    void reportsWhatAndWhere(Case problem) {
        SyntaxTree tree = problem.tags() ? PARSER.parseTags(problem.text()) : PARSER.parse(problem.text());
        assertThat(tree.errors()).as("problems").hasSize(1);
        Diagnostic diagnostic = tree.errors().get(0);
        String text = problem.text();
        assertThat(diagnostic.problem()).isEqualTo(problem.problem());
        assertThat(diagnostic.end()).as("a range that marks something").isGreaterThan(diagnostic.offset());
        assertThat(text.substring(diagnostic.offset(), diagnostic.end())).isEqualTo(problem.marked());
        assertThat(diagnostic.arguments()).isEqualTo(Diagnostic.argumentMap(problem.arguments().toArray(String[]::new)));
        assertThat(diagnostic.lists()).isEqualTo(problem.lists());
        assertThat(diagnostic.related()).hasSize(problem.related() == null ? 0 : 1);
        if (problem.related() != null) {
            Diagnostic.Range related = diagnostic.related().get(0);
            assertThat(text.substring(related.offset(), related.end())).isEqualTo(problem.related());
        }
        assertThat(diagnostic.message()).as("no argument missing").isNotBlank().doesNotContain("'null'", " null ");
    }

    @Test
    void hasACaseForEverySyntaxProblem() {
        Set<Problem> syntax = EnumSet.allOf(Problem.class);
        syntax.removeIf(problem -> problem.group() != Problem.Group.SYNTAX);
        assertThat(cases().map(Case::problem).collect(Collectors.toSet())).isEqualTo(syntax);
    }

    @Test
    void wordsProblemsFromTheirArguments() {
        assertThat(Problem.ROW_WIDTH.message(Map.of("cells", "1", "width", "2")))
                .isEqualTo("This row has 1 cell, the table has 2");
        assertThat(Problem.ROW_WIDTH.message(Map.of("cells", "3", "width", "2")))
                .isEqualTo("This row has 3 cells, the table has 2");
        assertThat(Problem.UNEXPECTED_TOKEN.message(Map.of("found", "y"), Map.of("expected", List.of("COMMA", "RPAREN"))))
                .isEqualTo("Expected ',' or ')' but found 'y'");
        assertThat(Problem.UNKNOWN_LANGUAGE.message(Map.of("language", "xx"), Map.of("known", List.of("en", "es"))))
                .isEqualTo("No dialect for language 'xx'; known: en, es");
        assertThat(Arrays.stream(Problem.values()).filter(p -> p.severity() == Diagnostic.Severity.WARNING).toList())
                .containsExactlyInAnyOrder(Problem.META_TAG_DEPRECATED, Problem.OUTLINE_UNKNOWN_PARAMETER,
                        Problem.STEP_UNIMPLEMENTED, Problem.STEP_FILTERED_OUT, Problem.STEP_DEPRECATED,
                        Problem.STEP_KEYWORD_MISMATCH,
                        Problem.STEP_ARGUMENT_INVALID,
                        Problem.EXTENDED_SYNTAX_WITHOUT_HEADER, Problem.NO_FEATURE, Problem.NAME_MISSING,
                        Problem.FEATURE_NAME_REPEATED, Problem.SCENARIO_WITHOUT_STEPS,
                        Problem.OUTLINE_WITHOUT_EXAMPLES);
        assertThat(Problem.OUTLINE_WITHOUT_EXAMPLES.message(Map.of("name", "Pay")))
                .isEqualTo("Scenario outline 'Pay' has no Examples");
        assertThat(Problem.OUTLINE_WITHOUT_EXAMPLES.message(Map.of("name", "")))
                .isEqualTo("The scenario outline has no Examples");
        assertThat(Problem.STEP_UNIMPLEMENTED.message(Map.of("text", "an unknown step")))
                .isEqualTo("No step definition matches 'an unknown step'");
        assertThat(Problem.STEP_AMBIGUOUS.message(Map.of("text", "x"),
                Map.of("patterns", List.of("a", "a"), "definitions", List.of("S#one", "S#two"))))
                .isEqualTo("Step 'x' matches more than one step definition: a (S#one), a (S#two)");
        assertThat(Problem.STEP_FILTERED_OUT.message(Map.of("text", "x"),
                Map.of("definitions", List.of("S#web"), "filters", List.of("@web"))))
                .isEqualTo("No step definition applies here: 'x' matches only definitions whose filters leave this"
                        + " scenario out: S#web (@web)");
        assertThat(Problem.STEP_FILTERED_OUT.group()).isEqualTo(Problem.Group.STEP);
        assertThat(Problem.STEP_ARGUMENT_MISMATCH.message(
                Map.of("pattern", "x", "expected", "table", "found", "none")))
                .isEqualTo("Step 'x' requires a table, but none was given");
        assertThat(Problem.STEP_ARGUMENT_MISMATCH.message(
                Map.of("pattern", "x", "expected", "none", "found", "docString")))
                .isEqualTo("Step 'x' takes no table or DocString, but a DocString was given");
        assertThat(Problem.STEP_DEPRECATED.message(Map.of("pattern", "x", "reason", "use y")))
                .isEqualTo("Step 'x' is deprecated: use y");
        assertThat(Problem.STEP_KEYWORD_MISMATCH.message(
                Map.of("text", "y", "pattern", "x", "kind", "given", "keyword", "then")))
                .isEqualTo("Step 'x' is for Given steps, but is used as a Then step");
        assertThat(Problem.STEP_KEYWORD_MISMATCH.group()).isEqualTo(Problem.Group.STEP);
        assertThat(Problem.STEP_ARGUMENT_INVALID.message(Map.of("value", "x", "parameterType", "{sku}",
                "sample", "", "description", ""), Map.of("regexps", List.of("[A-Z]+", "\\d+"))))
                .isEqualTo("'x' is not a {sku}: expected text matching [A-Z]+ or \\d+");
        assertThat(Problem.META_TAG_AMBIGUOUS.group()).isEqualTo(Problem.Group.META_TAG);
        assertThat(Problem.META_TAG_AMBIGUOUS.message(Map.of("tag", "Owner"),
                Map.of("types", List.of("a.Owner", "b.Owner"))))
                .isEqualTo("@Owner is ambiguous; declared by more than one @Meta annotation: a.Owner, b.Owner");
        assertThat(List.of(Problem.values())).doesNotHaveDuplicates();
    }
}
