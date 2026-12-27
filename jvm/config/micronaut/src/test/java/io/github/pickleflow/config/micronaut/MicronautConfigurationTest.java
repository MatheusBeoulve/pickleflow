package io.github.pickleflow.config.micronaut;

import io.micronaut.core.convert.ArgumentConversionContext;
import io.micronaut.core.value.MapPropertyResolver;
import io.micronaut.core.value.PropertyResolver;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class MicronautConfigurationTest {

    @Test
    void readsTypedScalarsListsAndMissingKeys() {
        Map<String, Object> values = new LinkedHashMap<>();
        values.put("app.url", "https://micronaut.test");
        values.put("app.retries", "3");
        values.put("app.tags", "smoke, fast");
        values.put("app.empty", "   ");
        values.put("app.ports", List.of("8080", "8443"));
        values.put("app.nulls", Arrays.asList("a", null));

        MapPropertyResolver resolver = new MapPropertyResolver(values);
        MicronautConfiguration config = MicronautConfiguration.of(resolver);

        assertThat(config.unwrap()).isSameAs(resolver);
        assertThat(config.get("app.url", String.class)).contains("https://micronaut.test");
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
        MapPropertyResolver resolver = new MapPropertyResolver(Map.of(
                "bad.int", "not-a-number",
                "bad.list", "1,two,3"
        ));

        MicronautConfiguration config = MicronautConfiguration.of(resolver);

        assertThatThrownBy(() -> config.get("bad.int", Integer.class))
                .isInstanceOf(ClassCastException.class);
        assertThatThrownBy(() -> config.getList("bad.list", Integer.class))
                .isInstanceOf(ClassCastException.class);
    }

    @Test
    void ignoresEmptySegmentsInCommaSeparatedLists() {
        MapPropertyResolver resolver = new MapPropertyResolver(Map.of("app.tags", "smoke,,fast,"));
        MicronautConfiguration config = MicronautConfiguration.of(resolver);

        assertThat(config.getList("app.tags", String.class)).containsExactly("smoke", "fast");
    }

    @Test
    void performsSinglePropertyLookupAndDirectCastForTypedValues() {
        AtomicInteger lookups = new AtomicInteger();
        MapPropertyResolver delegate = new MapPropertyResolver(Map.of("app.count", 42, "app.name", "pickleflow"));
        PropertyResolver counting = new PropertyResolver() {
            @Override
            public boolean containsProperty(String name) {
                lookups.incrementAndGet();
                return delegate.containsProperty(name);
            }

            @Override
            public boolean containsProperties(String name) {
                return delegate.containsProperties(name);
            }

            @Override
            public <T> Optional<T> getProperty(String name, ArgumentConversionContext<T> context) {
                lookups.incrementAndGet();
                return delegate.getProperty(name, context);
            }

            @Override
            public Collection<String> getPropertyEntries(String name) {
                return delegate.getPropertyEntries(name);
            }

            @Override
            public Map<String, Object> getProperties(String name) {
                return delegate.getProperties(name);
            }

            @Override
            public Collection<List<String>> getPropertyPathMatches(String pathPattern) {
                return delegate.getPropertyPathMatches(pathPattern);
            }
        };

        MicronautConfiguration config = MicronautConfiguration.of(counting);
        assertThat(config.get("app.count", Integer.class)).contains(42);
        assertThat(lookups.get()).isEqualTo(1);

        lookups.set(0);
        assertThat(config.get("app.name", String.class)).contains("pickleflow");
        assertThat(lookups.get()).isEqualTo(1);
    }
}
