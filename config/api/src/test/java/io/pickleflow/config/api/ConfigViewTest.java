package io.pickleflow.config.api;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

class ConfigViewTest {

    @Test
    void readsTypedValuesDefaultsHasAndToString() {
        Map<String, Object> values = Map.of(
                "env", "staging",
                "retries", 4,
                "timeout", 2500L,
                "ratio", 0.75d,
                "dryRun", true,
                "wait", Duration.ofSeconds(12),
                "tags", List.of("smoke", "fast")
        );
        Configuration configuration = new Configuration() {
            @Override
            public <T> Optional<T> get(String key, Class<T> clazz) {
                Object raw = values.get(key);
                return clazz.isInstance(raw) ? Optional.of(clazz.cast(raw)) : Optional.empty();
            }

            @Override
            public <T> List<T> getList(String key, Class<T> elementType) {
                Object raw = values.get(key);
                if (raw instanceof List<?> list && elementType == String.class) {
                    return list.stream().map(elementType::cast).toList();
                }
                return List.of();
            }
        };

        ConfigView view = ConfigView.of(configuration);
        assertThat(view.has("env")).isTrue();
        assertThat(view.has("missing")).isFalse();
        assertThat(view.string("env")).isEqualTo("staging");
        assertThat(view.string("missing", "local")).isEqualTo("local");
        assertThat(view.integer("retries")).isEqualTo(4);
        assertThat(view.integer("missing", 1)).isEqualTo(1);
        assertThat(view.longValue("timeout")).isEqualTo(2500L);
        assertThat(view.longValue("missing", 9L)).isEqualTo(9L);
        assertThat(view.doubleValue("ratio")).isEqualTo(0.75d);
        assertThat(view.doubleValue("missing", 1.5d)).isEqualTo(1.5d);
        assertThat(view.bool("dryRun")).isTrue();
        assertThat(view.bool("missing", false)).isFalse();
        assertThat(view.duration("wait")).isEqualTo(Duration.ofSeconds(12));
        assertThat(view.duration("missing", Duration.ofMillis(50))).isEqualTo(Duration.ofMillis(50));
        assertThat(view.list("tags")).containsExactly("smoke", "fast");
        assertThat(view.toString()).isEqualTo("ConfigView");
    }
}
