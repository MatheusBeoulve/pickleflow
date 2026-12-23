package io.github.pickleflow.gherkin.syntax;

import io.github.pickleflow.gherkin.model.tag.AttributeType;
import io.github.pickleflow.gherkin.model.tag.TagType;
import org.junit.jupiter.api.Test;

import java.util.List;

import static io.github.pickleflow.gherkin.model.tag.AttributeType.Kind.STRING;
import static io.github.pickleflow.gherkin.model.testing.TagTypeBuilder.tagType;
import static org.assertj.core.api.Assertions.assertThat;

/** A missing required attribute is added with a value of its type, so the fixed tag is valid at once. */
class QuickFixPlaceholdersTest {

    enum Mode { READ, WRITE }

    private static final TagType LOCK = tagType("Lock")
            .attribute("mode", AttributeType.enumOf("Mode", List.of("READ", "WRITE")))
            .attribute("name", AttributeType.of(STRING))
            .build();

    private static final TagType WHO = tagType("Who")
            .attribute("id", AttributeType.of(STRING))
            .attribute("role", AttributeType.of(STRING), "viewer")
            .build();

    private static final TagType AUDIT = tagType("Audit")
            .attribute("by", AttributeType.tagOf("Who", WHO))
            .build();

    private static final GherkinLanguage LANGUAGE = GherkinLanguage.builder().tagTypes(List.of(
            LOCK, AUDIT, WHO)).build();

    private static String fixed(String tags) {
        String text = "# extended: true\nFeature: F\n  " + tags + "\n  Scenario: S\n    Given x\n";
        SyntaxTree tree = LANGUAGE.parse(text);
        List<QuickFixes.Fix> fixes = LANGUAGE.quickFixes(tree);
        assertThat(fixes).as("one fix for " + tags).hasSize(1);
        assertThat(fixes.get(0).preferred()).isTrue();
        String result = TextEdit.apply(text, fixes.get(0).edits());
        assertThat(LANGUAGE.diagnostics(LANGUAGE.parse(result))).as("the fixed text is valid").isEmpty();
        return result.lines().toList().get(2).strip();
    }

    @Test
    void anEnumGetsItsFirstConstant() {
        assertThat(fixed("@Lock(name = 'x')")).isEqualTo("@Lock(name = 'x', mode = READ)");
    }

    @Test
    void aNestedTagGetsItsRequiredAttributesOnly() {
        assertThat(fixed("@Audit()")).isEqualTo("@Audit(by = { id = \"\" })");
    }
}
