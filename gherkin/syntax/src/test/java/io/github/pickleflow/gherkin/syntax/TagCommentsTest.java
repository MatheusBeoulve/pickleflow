package io.github.pickleflow.gherkin.syntax;

import io.github.pickleflow.gherkin.model.tag.AttributeType;
import io.github.pickleflow.gherkin.model.tag.TagType;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.util.List;

import static io.github.pickleflow.gherkin.model.tag.AttributeType.Kind.STRING;
import static io.github.pickleflow.gherkin.model.testing.TagTypeBuilder.tagType;
import static org.assertj.core.api.Assertions.assertThat;

/** A tag written over several lines may carry comments between its attributes, as any Gherkin line may. */
class TagCommentsTest {

    enum Mode { READ, WRITE }

    private static final TagType LOCK = tagType("Lock")
            .attribute("mode", AttributeType.enumOf("Mode", List.of("READ", "WRITE")))
            .attribute("name", AttributeType.of(STRING))
            .build();

    private static final GherkinLanguage LANGUAGE = GherkinLanguage.builder()
            .tagTypes(List.of(LOCK)).build();

    private static String feature(String tag) {
        return "# extended: true\nFeature: F\n" + tag + "  Scenario: S\n    Given x\n";
    }

    @Test
    void commentsBetweenAttributesAreNoError() {
        String text = feature("""
                  @Lock(
                    mode = READ, # who may read
                    name = 'orders' # the table
                  )
                """);

        assertThat(LANGUAGE.diagnostics(LANGUAGE.parse(text))).isEmpty();
    }

    @Test
    void aCommentAfterTheOpeningParenthesisIsNoError() {
        assertThat(LANGUAGE.diagnostics(LANGUAGE.parse(feature("""
                  @Lock( # the lock
                    mode = READ,
                    name = 'x')
                """)))).isEmpty();
    }

    @Test
    void aHashInsideAStringIsNoComment() {
        SyntaxTree tree = LANGUAGE.parse(feature("  @Lock(mode = READ, name = '#orders')\n"));

        assertThat(LANGUAGE.diagnostics(tree)).isEmpty();
    }

    @Test
    void anUnknownAttributeBesideACommentIsRemovedLeavingTheComment() {
        String text = feature("""
                  @Lock(
                    mode = READ, # who may read
                    bogus = 1,
                    name = 'x'
                  )
                """);

        SyntaxTree tree = LANGUAGE.parse(text);
        assertThat(LANGUAGE.diagnostics(tree)).extracting(Diagnostic::problem)
                .containsExactly(Problem.META_TAG_UNKNOWN_ATTRIBUTE);
        String fixed = TextEdit.apply(text, LANGUAGE.quickFixes(tree).get(0).edits());
        assertThat(fixed).contains("# who may read").doesNotContain("bogus");
        assertThat(LANGUAGE.diagnostics(LANGUAGE.parse(fixed))).isEmpty();
    }

    @Test
    void aMissingAttributeIsAddedWithoutSwallowingAComment() {
        String text = feature("  @Lock(mode = READ # only the mode\n  )\n");

        SyntaxTree tree = LANGUAGE.parse(text);
        assertThat(LANGUAGE.diagnostics(tree)).extracting(Diagnostic::problem)
                .containsExactly(Problem.META_TAG_ATTRIBUTE_MISSING);
        String fixed = TextEdit.apply(text, LANGUAGE.quickFixes(tree).get(0).edits());
        assertThat(fixed).contains("# only the mode").contains("name = ");
        assertThat(LANGUAGE.diagnostics(LANGUAGE.parse(fixed))).isEmpty();
    }

    /** Removing an attribute takes its own line comment with it and leaves every other comment where it was. */
    @ParameterizedTest(name = "{0}")
    @CsvSource(delimiter = '|', textBlock = """
            in the middle            | (⏎mode = READ,⏎bogus = 1, # bad⏎name = 'x'⏎)  | (⏎mode = READ,⏎name = 'x'⏎)
            first                    | (⏎bogus = 1, # bad⏎mode = READ, # m⏎name = 'x'⏎) | (⏎mode = READ, # m⏎name = 'x'⏎)
            last                     | (⏎mode = READ,⏎name = 'x',⏎bogus = 1 # bad⏎)  | (⏎mode = READ,⏎name = 'x'⏎)
            last after a comment     | (⏎mode = READ,⏎name = 'x', # n⏎bogus = 1⏎)    | (⏎mode = READ,⏎name = 'x' # n⏎)
            last with trailing comma | (⏎mode = READ,⏎name = 'x', # n⏎bogus = 1, # bad⏎) | (⏎mode = READ,⏎name = 'x', # n⏎)
            commas leading           | (⏎mode = READ # m⏎, bogus = 1 # bad⏎, name = 'x'⏎) | (⏎mode = READ # m⏎, name = 'x'⏎)
            no comma on its line     | (⏎mode = READ, # m⏎bogus = 1 # bad⏎, name = 'x'⏎) | (⏎mode = READ, # m⏎name = 'x'⏎)
            sharing a line           | (mode = READ, bogus = 1, # bad⏎name = 'x')      | (mode = READ, # bad⏎name = 'x')
            """)
    void removingAnAttributeTakesOnlyItsOwnComment(String layout, String tag, String expected) {
        String text = feature(lockLines(tag));

        String fixed = apply(text, QuickFixes.Kind.REMOVE_ATTRIBUTE);

        assertThat(fixed).isEqualTo(feature(lockLines(expected)));
        assertThat(LANGUAGE.diagnostics(LANGUAGE.parse(fixed))).isEmpty();
    }

    @Test
    void removingTheOnlyAttributeKeepsTheParenthesesWhileTheyHoldAnotherComment() {
        assertThat(apply(feature(lockLines("( # c⏎bogus = 1⏎)")), QuickFixes.Kind.REMOVE_ATTRIBUTE))
                .isEqualTo(feature(lockLines("( # c⏎)")));
        assertThat(apply(feature(lockLines("(⏎bogus = 1 # bad⏎)")), QuickFixes.Kind.REMOVE_ATTRIBUTE))
                .isEqualTo(feature("  @Lock\n"));
    }

    /** An added attribute goes on a line of its own, below the last one, whose comment stays with it. */
    @ParameterizedTest(name = "{0}")
    @CsvSource(delimiter = '|', textBlock = """
            after a comment        | (⏎mode = READ # m⏎)   | (⏎mode = READ, # m⏎name = ""⏎)
            after a trailing comma | (⏎mode = READ, # m⏎)  | (⏎mode = READ, # m⏎name = "",⏎)
            before the parenthesis | (⏎mode = READ)        | (⏎mode = READ,⏎name = "")
            into commented parens  | ( # c⏎)               | ( # c⏎mode = READ⏎)
            """)
    void anAddedAttributeLeavesTheCommentsWhereTheyAre(String layout, String tag, String expected) {
        String fixed = apply(feature(lockLines(tag)), QuickFixes.Kind.ADD_MISSING_ATTRIBUTE);

        assertThat(fixed).isEqualTo(feature(lockLines(expected)));
        assertThat(LANGUAGE.parse(fixed).errors()).isEmpty();
    }

    @Test
    void anAddedAttributeTakesTheLineSeparatorOfTheText() {
        String text = feature(lockLines("(⏎mode = READ # m⏎)")).replace("\n", "\r\n");

        assertThat(apply(text, QuickFixes.Kind.ADD_MISSING_ATTRIBUTE))
                .isEqualTo(feature(lockLines("(⏎mode = READ, # m⏎name = \"\"⏎)")).replace("\n", "\r\n"));
    }

    /**
     * {@code @Lock} with the given arguments, {@code ⏎} breaking lines: a line holding only {@code )} is indented as
     * the tag, every other continuation line one level more.
     */
    private static String lockLines(String arguments) {
        StringBuilder out = new StringBuilder("  @Lock");
        String[] lines = arguments.strip().split("⏎", -1);
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i].strip();
            if (i > 0) {
                out.append('\n').append(line.equals(")") ? "  " : "    ");
            }
            out.append(line);
        }
        return out.append('\n').toString();
    }

    private static String apply(String text, QuickFixes.Kind kind) {
        List<QuickFixes.Fix> fixes = LANGUAGE.quickFixes(LANGUAGE.parse(text)).stream()
                .filter(fix -> fix.kind() == kind).toList();
        assertThat(fixes).as("%s fixes for%n%s", kind, text).isNotEmpty();
        return TextEdit.apply(text, fixes.get(0).edits());
    }

    @Test
    void formattingKeepsTheComments() {
        String text = feature("""
                    @Lock(
                  mode = READ,   # who may read
                        name = 'orders'
                    )
                """);

        String once = LANGUAGE.format(LANGUAGE.parse(text));
        assertThat(once).contains("# who may read");
        assertThat(LANGUAGE.format(LANGUAGE.parse(once))).isEqualTo(once);
        assertThat(LANGUAGE.diagnostics(LANGUAGE.parse(once))).isEmpty();
    }

    @Test
    void aCommentedTagIsIndentedByItsBrackets() {
        String text = feature("""
                    @Lock(
                  mode = READ,   # who may read
                        name = 'orders'
                    )
                """);

        assertThat(LANGUAGE.format(LANGUAGE.parse(text))).isEqualTo("""
                # extended: true
                Feature: F

                  @Lock(
                    mode = READ, # who may read
                    name = 'orders'
                  )
                  Scenario: S
                    Given x
                """);
    }

    @Test
    void nestedListsAndObjectsIndentOneLevelMore() {
        String text = feature("""
                  @Owner( # who
                  team = "checkout",    # the team
                  members = [
                  "ana", # lead
                     "bo"
                       ]
                    )
                """);

        assertThat(LANGUAGE.format(LANGUAGE.parse(text))).endsWith("""
                Feature: F

                  @Owner( # who
                    team = "checkout", # the team
                    members = [
                      "ana", # lead
                      "bo"
                    ]
                  )
                  Scenario: S
                    Given x
                """);
    }

    @Test
    void aFlagBeforeACommentedTagIsWrittenOnce() {
        String text = feature("  @smoke @Lock( # c\n    mode = READ, name = 'x')\n");

        String formatted = LANGUAGE.format(LANGUAGE.parse(text));
        assertThat(formatted).endsWith("""
                Feature: F

                  @smoke
                  @Lock( # c
                    mode = READ, name = 'x')
                  Scenario: S
                    Given x
                """);
        assertThat(LANGUAGE.format(LANGUAGE.parse(formatted))).isEqualTo(formatted);
    }
}
