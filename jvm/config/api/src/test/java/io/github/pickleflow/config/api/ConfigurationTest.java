package io.github.pickleflow.config.api;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ConfigurationTest {

    @Test
    void getReturnsOptionalAndPropagatesClassCastException() {
        Configuration config = backing(Map.of("retries", 3, "invalid", "not-a-number"));

        assertThat(config.get("retries", Integer.class)).contains(3);
        assertThat(config.get("missing", String.class)).isEmpty();
        assertThatThrownBy(() -> config.get("invalid", Integer.class))
                .isInstanceOf(ClassCastException.class);
    }

    @Test
    void getOrDefaultReturnsConfiguredValueOrFallbackAndRejectsNullDefault() {
        Configuration config = backing(Map.of("retries", 3, "invalid", "not-a-number"));

        assertThat(config.getOrDefault("retries", Integer.class, 1)).isEqualTo(3);
        assertThat(config.getOrDefault("missing", Integer.class, 5)).isEqualTo(5);
        assertThatThrownBy(() -> config.getOrDefault("invalid", Integer.class, 5))
                .isInstanceOf(ClassCastException.class);
        assertThatThrownBy(() -> config.getOrDefault("missing", String.class, null))
                .isInstanceOf(NullPointerException.class);
    }

    @Test
    void getListReturnsElementsOrEmptyListAndPropagatesClassCastException() {
        Configuration config = backing(Map.of("tags", List.of("smoke", "fast"), "retries", 3));

        assertThat(config.getList("tags", String.class)).containsExactly("smoke", "fast");
        assertThat(config.getList("missing", String.class)).isEmpty();
        assertThatThrownBy(() -> config.getList("tags", Integer.class))
                .isInstanceOf(ClassCastException.class);
        assertThatThrownBy(() -> config.getList("retries", String.class))
                .isInstanceOf(ClassCastException.class);
    }

    private static Configuration backing(Map<String, Object> values) {
        return new Configuration() {
            @Override
            public <T> Optional<T> get(String key, Class<T> clazz) {
                Object raw = values.get(key);
                if (raw == null) {
                    return Optional.empty();
                }
                return Optional.of(clazz.cast(raw));
            }

            @Override
            public <T> List<T> getList(String key, Class<T> elementType) {
                Object raw = values.get(key);
                if (raw == null) {
                    return List.of();
                }
                if (!(raw instanceof List<?> list)) {
                    throw new ClassCastException("Expected List for key: " + key);
                }
                return list.stream().map(elementType::cast).toList();
            }
        };
    }
}
