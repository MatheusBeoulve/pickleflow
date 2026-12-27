package io.github.pickleflow.intellij.gherkin.settings;

import io.github.pickleflow.gherkin.syntax.Diagnostic;
import io.github.pickleflow.gherkin.syntax.GherkinLanguage;
import io.github.pickleflow.gherkin.syntax.QueryAnalysis;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.Properties;

import static org.assertj.core.api.Assertions.assertThat;

class TagPolicyTest {

    private static final TagPolicy SETTINGS = new TagPolicy(TagPolicy.Strictness.WARNING, true);

    @Test
    void theFileSaysEachSettingIgnoringCaseAndSpaces() {
        TagPolicy.Loaded loaded = TagPolicy.fromPropertiesDetailed(
                properties(" ERROR ", " False "), SETTINGS);

        assertThat(loaded.policy()).isEqualTo(new TagPolicy(TagPolicy.Strictness.ERROR, false));
        assertThat(loaded.strictFromFile()).isTrue();
        assertThat(loaded.allowFlagsFromFile()).isTrue();
    }

    @Test
    void aKeyTheFileLacksOrMisspellsKeepsTheSetting() {
        TagPolicy.Loaded empty = TagPolicy.fromPropertiesDetailed(new Properties(), SETTINGS);
        assertThat(empty.policy()).isEqualTo(SETTINGS);
        assertThat(empty.strictFromFile()).isFalse();
        assertThat(empty.allowFlagsFromFile()).isFalse();

        assertThat(TagPolicy.fromProperties(properties("strict", "yes"), SETTINGS)).isEqualTo(SETTINGS);

        TagPolicy.Loaded partial = TagPolicy.fromPropertiesDetailed(properties("off", null), SETTINGS);
        assertThat(partial.policy()).isEqualTo(new TagPolicy(TagPolicy.Strictness.OFF, true));
        assertThat(partial.strictFromFile()).isTrue();
        assertThat(partial.allowFlagsFromFile()).isFalse();
    }

    @Test
    void readsJsonBooleanAndStringStrictTags() {
        TagPolicy.Loaded boolTrue = TagPolicy.fromJsonDetailed(
                json("{\"strictTags\": true}"), SETTINGS);
        assertThat(boolTrue.policy()).isEqualTo(new TagPolicy(TagPolicy.Strictness.ERROR, true));
        assertThat(boolTrue.strictFromFile()).isTrue();
        assertThat(boolTrue.allowFlagsFromFile()).isFalse();

        TagPolicy.Loaded boolFalse = TagPolicy.fromJsonDetailed(
                json("{\"strictTags\": false, \"allowFlags\": false}"), SETTINGS);
        assertThat(boolFalse.policy()).isEqualTo(new TagPolicy(TagPolicy.Strictness.OFF, false));
        assertThat(boolFalse.strictFromFile()).isTrue();
        assertThat(boolFalse.allowFlagsFromFile()).isTrue();

        TagPolicy.Loaded stringWarning = TagPolicy.fromJsonDetailed(
                json("{\"strictTags\": \"warning\"}"), new TagPolicy(TagPolicy.Strictness.OFF, false));
        assertThat(stringWarning.policy()).isEqualTo(new TagPolicy(TagPolicy.Strictness.WARNING, false));
        assertThat(stringWarning.strictFromFile()).isTrue();
        assertThat(stringWarning.allowFlagsFromFile()).isFalse();
    }

    @Test
    void recognizesJsonFiles() {
        assertThat(TagPolicy.isJsonFile("pickleflow.json")).isTrue();
        assertThat(TagPolicy.isJsonFile("config/PICKLEFLOW.JSON ")).isTrue();
        assertThat(TagPolicy.isJsonFile("pickleflow.properties")).isFalse();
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

    private static ByteArrayInputStream json(String text) {
        return new ByteArrayInputStream(text.getBytes(StandardCharsets.UTF_8));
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
