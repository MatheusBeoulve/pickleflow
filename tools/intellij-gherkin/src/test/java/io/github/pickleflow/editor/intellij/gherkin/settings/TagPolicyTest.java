package io.github.pickleflow.editor.intellij.gherkin.settings;

import io.github.pickleflow.gherkin.syntax.Diagnostic;
import io.github.pickleflow.gherkin.syntax.GherkinLanguage;
import io.github.pickleflow.gherkin.syntax.QueryAnalysis;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

import java.util.Properties;

import static org.assertj.core.api.Assertions.assertThat;

class TagPolicyTest {

    private static final TagPolicy SETTINGS = new TagPolicy(TagPolicy.Strictness.WARNING, true);

    @Test
    void theFileSaysEachSettingIgnoringCaseAndSpaces() {
        TagPolicy policy = TagPolicy.fromProperties(
                properties(" ERROR ", " False "), SETTINGS);

        assertThat(policy).isEqualTo(new TagPolicy(TagPolicy.Strictness.ERROR, false));
    }

    @Test
    void aKeyTheFileLacksOrMisspellsKeepsTheSetting() {
        assertThat(TagPolicy.fromProperties(new Properties(), SETTINGS)).isEqualTo(SETTINGS);
        assertThat(TagPolicy.fromProperties(properties("strict", "yes"), SETTINGS)).isEqualTo(SETTINGS);
        assertThat(TagPolicy.fromProperties(properties("off", null), SETTINGS))
                .isEqualTo(new TagPolicy(TagPolicy.Strictness.OFF, true));
    }

    @Test
    void reportsUnknownTagsInQueriesAsItReportsTheirUse() {
        assertThat(new TagPolicy(TagPolicy.Strictness.OFF, false).unknownQueryTags())
                .isEqualTo(QueryAnalysis.UnknownTags.IGNORED);
        assertThat(SETTINGS.unknownQueryTags()).isEqualTo(QueryAnalysis.UnknownTags.REPORTED_WHEN_FILTERED);
        assertThat(new TagPolicy(TagPolicy.Strictness.ERROR, false).unknownQueryTags())
                .isEqualTo(QueryAnalysis.UnknownTags.REPORTED);
    }

    @Test
    void appliesItsStrictnessToALanguage() {
        GherkinLanguage off = new TagPolicy(TagPolicy.Strictness.OFF, true).applyTo(GherkinLanguage.builder()).build();
        GherkinLanguage warning = SETTINGS.applyTo(GherkinLanguage.builder()).build();
        GherkinLanguage error = new TagPolicy(TagPolicy.Strictness.ERROR, false).applyTo(GherkinLanguage.builder())
                .build();

        assertThat(off.strictTags()).isFalse();
        assertThat(warning.strictTags()).isTrue();
        assertThat(warning.strictTagsSeverity()).isEqualTo(Diagnostic.Severity.WARNING);
        assertThat(error.strictTags()).isTrue();
        assertThat(error.strictTagsSeverity()).isEqualTo(Diagnostic.Severity.ERROR);
    }

    private static Properties properties(@Nullable String strict, @Nullable String allowFlags) {
        Properties properties = new Properties();
        if (strict != null) {
            properties.setProperty(TagPolicy.STRICT_KEY, strict);
        }
        if (allowFlags != null) {
            properties.setProperty(TagPolicy.ALLOW_FLAGS_KEY, allowFlags);
        }
        return properties;
    }
}
