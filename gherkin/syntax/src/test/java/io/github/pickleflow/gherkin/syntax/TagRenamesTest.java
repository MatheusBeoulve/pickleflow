package io.github.pickleflow.gherkin.syntax;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class TagRenamesTest {

    @Test
    void renamesTagNamesAndExplicitAttributeKeysAcrossDocument() {
        String source = """
                # extended: true
                @Owner(team = "core")
                Feature: Store
                  @owner(team = "payments", tier = 1)
                  Scenario: Pay
                    Given ready
                """;
        SyntaxTree tree = GherkinLanguage.standard().parse(source);

        String renamedTag = TextEdit.apply(source, TagRenames.renameTag(tree, "Owner", "Maintainer"));
        assertThat(renamedTag).contains("@Maintainer(team = \"core\")")
                .contains("@Maintainer(team = \"payments\", tier = 1)");

        String renamedAttr = TextEdit.apply(source, TagRenames.renameAttribute(tree, "Owner", "team", "squad"));
        assertThat(renamedAttr).contains("@Owner(squad = \"core\")")
                .contains("@owner(squad = \"payments\", tier = 1)");
    }
}
