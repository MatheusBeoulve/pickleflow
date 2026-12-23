package io.github.pickleflow.gherkin.syntax;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TableEditsTest {

    private static final String TABLE_FEATURE = """
            Feature: Tables
              Scenario: Aligned
                Given users:
                  | name | role |
                  | Alice | ADMIN |
            """;

    @Test
    void formatsTableOnlyAndNavigatesCells() {
        SyntaxTree tree = GherkinLanguage.standard().parse(TABLE_FEATURE);
        int aliceOffset = TABLE_FEATURE.indexOf("Alice");

        TextEdit format = TableEdits.formatTableAt(tree, aliceOffset).orElseThrow();
        String updated = TextEdit.apply(TABLE_FEATURE, List.of(format));
        assertThat(updated).isEqualTo("""
                Feature: Tables
                  Scenario: Aligned
                    Given users:
                      | name  | role  |
                      | Alice | ADMIN |
                """);

        SyntaxTree formattedTree = GherkinLanguage.standard().parse(updated);
        TableEdits.CellPosition first = TableEdits.nextCell(formattedTree, updated.indexOf("name")).orElseThrow();
        assertThat(first.row()).isZero();
        assertThat(first.column()).isEqualTo(1);
        TableEdits.CellPosition back = TableEdits.previousCell(formattedTree, first.offset()).orElseThrow();
        assertThat(back.row()).isZero();
        assertThat(back.column()).isZero();
    }

    @Test
    void insertsRowAndColumn() {
        SyntaxTree tree = GherkinLanguage.standard().parse(TABLE_FEATURE);
        int headerOffset = TABLE_FEATURE.indexOf("name");

        TextEdit rowEdit = TableEdits.insertRowAfter(tree, headerOffset).orElseThrow();
        String withRow = TextEdit.apply(TABLE_FEATURE, List.of(rowEdit));
        assertThat(withRow).contains("      | name | role |\n      |  |  |\n      | Alice | ADMIN |");

        TextEdit colEdit = TableEdits.insertColumnAfter(tree, headerOffset, "active").orElseThrow();
        String withCol = TextEdit.apply(TABLE_FEATURE, List.of(colEdit));
        assertThat(withCol).contains("| name  | active | role  |");
    }

    @Test
    void convertsScenarioToOutlinePreservingExistingPlaceholders() {
        String source = """
                Feature: Convert
                  Scenario: Buy item
                    Given user <user> has 10 <item>
                """;
        SyntaxTree tree = GherkinLanguage.standard().parse(source);
        TextEdit edit = TableEdits.convertToOutline(tree, source.indexOf("Buy item")).orElseThrow();
        String outline = TextEdit.apply(source, List.of(edit));
        assertThat(outline).contains("Scenario Outline: Buy item")
                .contains("Examples:")
                .contains("| user | item |");
        assertThat(TableEdits.convertToOutline(GherkinLanguage.standard().parse(outline), 25)).isEmpty();
    }

    @Test
    void formatTableAtPreservesCommentsAndInsertColumnEscapesTrailingBackslash() {
        String withComment = """
                Feature: Tables
                  Scenario: Commented
                    Given users:
                      | name | role |
                      # keep this comment
                      | Alice | ADMIN |
                """;
        SyntaxTree tree = GherkinLanguage.standard().parse(withComment);
        TextEdit format = TableEdits.formatTableAt(tree, withComment.indexOf("Alice")).orElseThrow();
        assertThat(TextEdit.apply(withComment, List.of(format))).contains("# keep this comment");

        SyntaxTree plainTree = GherkinLanguage.standard().parse(TABLE_FEATURE);
        assertThatThrownBy(() -> TableEdits.insertColumnAfter(plainTree, TABLE_FEATURE.indexOf("name"), "path\\"))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
