package io.github.pickleflow.config.spring;

import org.junit.jupiter.api.Test;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.PropertySource;
import org.springframework.core.env.StandardEnvironment;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SpringConfigurationTest {

    @Test
    void readsTypedScalarsListsPrecedenceAndMissingKeys() {
        StandardEnvironment env = new StandardEnvironment();
        env.getPropertySources().addLast(new MapPropertySource("defaults", Map.of(
                "app.url", "https://default.test",
                "app.retries", "3",
                "app.tags", "smoke, fast",
                "app.empty", "   ",
                "app.ports", List.of("8080", "8443"),
                "app.nulls", Arrays.asList("a", null)
        )));
        env.getPropertySources().addFirst(new MapPropertySource("override", Map.of(
                "app.url", "https://override.test"
        )));

        SpringConfiguration config = SpringConfiguration.of(env);

        assertThat(config.unwrap()).isSameAs(env);
        assertThat(config.get("app.url", String.class)).contains("https://override.test");
        assertThat(config.get("app.retries", Integer.class)).contains(3);
        assertThat(config.get("app.missing", String.class)).isEmpty();
        assertThat(config.getList("app.tags", String.class)).containsExactly("smoke", "fast");
        assertThat(config.getList("app.empty", String.class)).isEmpty();
        assertThat(config.getList("app.ports", Integer.class)).containsExactly(8080, 8443);
        assertThat(config.getList("app.missing.list", String.class)).isEmpty();
        assertThatThrownBy(() -> config.getList("app.nulls", String.class))
                .isInstanceOf(ClassCastException.class);
    }

    @Test
    void wrapsConversionFailuresInClassCastException() {
        StandardEnvironment env = new StandardEnvironment();
        env.getPropertySources().addFirst(new MapPropertySource("bad", Map.of(
                "bad.int", "not-a-number",
                "bad.list", "1,two,3"
        )));

        SpringConfiguration config = SpringConfiguration.of(env);

        assertThatThrownBy(() -> config.get("bad.int", Integer.class))
                .isInstanceOf(ClassCastException.class);
        assertThatThrownBy(() -> config.getList("bad.list", Integer.class))
                .isInstanceOf(ClassCastException.class);
    }

    @Test
    void ignoresEmptySegmentsInCommaSeparatedLists() {
        StandardEnvironment env = new StandardEnvironment();
        env.getPropertySources().addFirst(new MapPropertySource("tags", Map.of("app.tags", "smoke,,fast,")));
        SpringConfiguration config = SpringConfiguration.of(env);

        assertThat(config.getList("app.tags", String.class)).containsExactly("smoke", "fast");
    }

    @Test
    void performsSinglePropertyLookupAndDirectCastForTypedValues() {
        AtomicInteger lookups = new AtomicInteger();
        Map<String, Object> backing = Map.of("app.count", 42, "app.name", "pickleflow");
        StandardEnvironment env = new StandardEnvironment();
        env.getPropertySources().addFirst(new PropertySource<>("counting") {
            @Override
            public Object getProperty(String name) {
                if (backing.containsKey(name)) {
                    lookups.incrementAndGet();
                    return backing.get(name);
                }
                return null;
            }
        });

        SpringConfiguration config = SpringConfiguration.of(env);
        assertThat(config.get("app.count", Integer.class)).contains(42);
        assertThat(lookups.get()).isEqualTo(1);

        lookups.set(0);
        assertThat(config.get("app.name", String.class)).contains("pickleflow");
        assertThat(lookups.get()).isEqualTo(1);
    }
}
