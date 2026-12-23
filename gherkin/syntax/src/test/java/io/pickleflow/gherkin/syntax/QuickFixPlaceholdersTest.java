package io.pickleflow.gherkin.syntax;

import io.pickleflow.gherkin.annotation.api.Meta;
import io.pickleflow.gherkin.jvm.TagTypes;
import org.junit.jupiter.api.Test;

import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** A missing required attribute is added with a value of its type, so the fixed tag is valid at once. */
class QuickFixPlaceholdersTest {

    enum Mode { READ, WRITE }

    @Meta
    @Retention(RetentionPolicy.RUNTIME)
    @interface Lock {
        Mode mode();

        String name();
    }

    @Meta
    @Retention(RetentionPolicy.RUNTIME)
    @interface Who {
        String id();

        String role() default "viewer";
    }

    @Meta
    @Retention(RetentionPolicy.RUNTIME)
    @interface Audit {
        Who by();
    }

    private static final GherkinLanguage LANGUAGE = GherkinLanguage.builder().tagTypes(List.of(
            TagTypes.of(Lock.class), TagTypes.of(Audit.class), TagTypes.of(Who.class))).build();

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
