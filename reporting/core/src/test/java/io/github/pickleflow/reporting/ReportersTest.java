package io.github.pickleflow.reporting;

import io.github.pickleflow.interchange.events.Failure;
import io.github.pickleflow.reporting.api.ReportSession;
import io.github.pickleflow.reporting.api.ReportSettings;
import io.github.pickleflow.reporting.api.Reporter;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static io.github.pickleflow.interchange.events.testing.RunEventsBuilder.failure;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ReportersTest {

    private static final Reporter OPT_IN = reporter("optin", false);
    private static final Reporter ON = reporter("on", true);

    @Test
    void anIdsOwnSettingComesFirstThenTheDenylistThenTheAllowlistThenTheReporter() {
        assertThat(Reporters.enabled(ON, settings(Map.of()))).isTrue();
        assertThat(Reporters.enabled(OPT_IN, settings(Map.of()))).isFalse();
        assertThat(Reporters.enabled(OPT_IN, settings(Map.of(Reporter.ENABLED_KEY, "optin, other")))).isTrue();
        assertThat(Reporters.enabled(ON, settings(Map.of(Reporter.ENABLED_KEY, "optin")))).isFalse();
        assertThat(Reporters.enabled(ON, settings(Map.of(Reporter.ENABLED_KEY, "on", Reporter.DISABLED_KEY, "on"))))
                .isFalse();
        assertThat(Reporters.enabled(ON, settings(Map.of(Reporter.DISABLED_KEY, "on",
                "pickleflow.reporting.on.enabled", "YES")))).isTrue();
        assertThat(Reporters.enabled(OPT_IN, settings(Map.of("pickleflow.reporting.optin.enabled", " ")))).isFalse();
    }

    @Test
    void readsListsTextsAndFlags() {
        ReportSettings listed = new ReportSettings() {
            @Override
            public Optional<String> get(String key) {
                return Optional.of("ignored");
            }

            @Override
            public List<String> list(String key) {
                return List.of(" a , , b", "a", "c");
            }
        };
        assertThat(Reporters.ids(listed, Reporter.ENABLED_KEY)).containsExactly("a", "b", "c");
        assertThat(Reporters.text(settings(Map.of("k", "  v ")), "k")).contains("v");
        assertThat(Reporters.text(settings(Map.of("k", "  ")), "k")).isEmpty();
        assertThat(Reporters.flag(settings(Map.of("k", "off")), "k")).contains(false);
        assertThatThrownBy(() -> Reporters.flag(settings(Map.of("k", "maybe")), "k"))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("maybe");
    }

    @Test
    void aFailuresMessageIsItsTypeWhenItHasNone() {
        assertThat(Reporters.message(failure("boom"), "Failed")).isEqualTo("boom");
        assertThat(Reporters.message(null, "Failed")).isEqualTo("Failed");
        assertThat(Reporters.message(new Failure("x", " ", "IllegalStateException", "", null, List.of()), "Failed"))
                .isEqualTo("IllegalStateException");
    }

    private static ReportSettings settings(Map<String, String> values) {
        return new ReportSettings() {
            @Override
            public Optional<String> get(String key) {
                return Optional.ofNullable(values.get(key));
            }

            @Override
            public List<String> list(String key) {
                return List.of();
            }
        };
    }

    private static Reporter reporter(String id, boolean enabled) {
        return new Reporter() {
            @Override
            public String id() {
                return id;
            }

            @Override
            public int order() {
                return 0;
            }

            @Override
            public boolean enabled(ReportSettings settings) {
                return enabled;
            }

            @Override
            public ReportSession open(ReportSettings settings) {
                throw new UnsupportedOperationException();
            }
        };
    }
}
