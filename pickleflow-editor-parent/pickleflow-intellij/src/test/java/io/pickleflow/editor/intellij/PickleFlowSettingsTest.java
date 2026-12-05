package io.pickleflow.editor.intellij;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class PickleFlowSettingsTest {

    @Test
    void serializesDefaultsAndOptionalLspOptions() {
        PickleFlowSettings settings = new PickleFlowSettings();
        Map<String, Object> defaults = settings.toLspOptions(null, null);
        assertThat(defaults)
                .containsEntry("dialects", "standard")
                .containsEntry("strictTags", false)
                .containsEntry("allowFlags", false)
                .containsEntry("codeLens", false)
                .doesNotContainKeys("disabledProviders", "vocabulary.json", "jvm.classpath", "jvm.sourcepath");

        PickleFlowSettings.State custom = new PickleFlowSettings.State();
        custom.dialects = "builtIn";
        custom.strictTags = true;
        custom.allowFlags = true;
        custom.codeLens = true;
        custom.disabledProviders = " vocabulary-json ";
        custom.vocabularyJsonPath = " config/vocab.json ";
        settings.loadState(custom);

        Map<String, Object> full = settings.toLspOptions("/app/target/classes:/lib.jar", "/app/src/main/java");
        assertThat(full)
                .containsEntry("dialects", "builtIn")
                .containsEntry("strictTags", true)
                .containsEntry("allowFlags", true)
                .containsEntry("codeLens", true)
                .containsEntry("disabledProviders", "vocabulary-json")
                .containsEntry("vocabulary.json", "config/vocab.json")
                .containsEntry("jvm.classpath", "/app/target/classes:/lib.jar")
                .containsEntry("jvm.sourcepath", "/app/src/main/java");
    }
}
