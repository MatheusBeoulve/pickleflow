package io.pickleflow.gherkin.syntax;

import io.pickleflow.gherkin.jvm.TagTypes;
import io.pickleflow.gherkin.model.tag.Meta;
import org.junit.jupiter.api.Test;

import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** A tag written over several lines may carry comments between its attributes, as any Gherkin line may. */
class TagCommentsTest {

    enum Mode { READ, WRITE }

    @Meta
    @Retention(RetentionPolicy.RUNTIME)
    @interface Lock {
        Mode mode();

        String name();
    }

    private static final GherkinLanguage LANGUAGE = GherkinLanguage.builder()
            .tagTypes(List.of(TagTypes.of(Lock.class))).build();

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
