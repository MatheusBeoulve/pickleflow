package io.pickleflow.platform;

import io.pickleflow.config.api.Configuration;
import io.pickleflow.config.api.ConfigurationSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.ServiceLoader;

import static org.assertj.core.api.Assertions.assertThat;

class ConfigurationTest {

    @TempDir
    Path tempDir;

    @Test
    void composesConfigurationLayersWithFallbackAndDefaults() {
        Configuration empty = Configuration.empty();
        assertThat(empty.get("missing", String.class)).isEmpty();
        assertThat(empty.getList("missing", String.class)).isEmpty();
        assertThat(empty.getOrDefault("retries", Integer.class, 3)).isEqualTo(3);

        Configuration top = PropertiesConfiguration.of(Map.of("env", "prod", "tags", "smoke,fast"));
        Configuration mid = PropertiesConfiguration.of(Map.of("env", "staging", "timeout", "15"));
        Configuration base = PropertiesConfiguration.of(Map.of("timeout", "5", "retries", "2"));

        Configuration composite = Configuration.composite(empty, top.withFallback(mid), base);
        assertThat(composite.get("env", String.class)).contains("prod");
        assertThat(composite.get("timeout", Integer.class)).contains(15);
        assertThat(composite.get("retries", Integer.class)).contains(2);
        assertThat(composite.getList("tags", String.class)).containsExactly("smoke", "fast");
        assertThat(composite.getOrDefault("missing", Boolean.class, true)).isTrue();
    }

    @Test
    void propertiesConfigurationReadsSuppliedResourcesWithoutSystemPropertiesLeak() throws Exception {
        Path baseFile = tempDir.resolve("base.properties");
        Path overrideFile = tempDir.resolve("override.properties");
        Files.writeString(baseFile, "app.env=base\nbase.only=yes\n");
        Files.writeString(overrideFile, "app.env=override\n");

        String sysOnlyKey = "pickleflow.test.sys.isolated";
        System.setProperty(sysOnlyKey, "should-not-leak");
        System.setProperty("app.env", "sys-override");
        try {
            PropertiesConfiguration loaded = PropertiesConfiguration.load(
                    ConfigurationTest.class.getClassLoader(),
                    List.of(baseFile.toUri().toString(), overrideFile.toUri().toString()));
            assertThat(loaded.get("app.env", String.class)).contains("override");
            assertThat(loaded.get("base.only", String.class)).contains("yes");
            assertThat(loaded.get(sysOnlyKey, String.class)).isEmpty();

            List<ConfigurationSource> spiSources = ServiceLoader.load(ConfigurationSource.class).stream()
                    .map(ServiceLoader.Provider::get)
                    .toList();
            URI propsUri = overrideFile.toUri();
            ConfigurationSource matched = spiSources.stream()
                    .filter(s -> s.accepts(propsUri))
                    .findFirst()
                    .orElseThrow();
            assertThat(matched.get(propsUri).get("app.env", String.class)).contains("override");
        } finally {
            System.clearProperty(sysOnlyKey);
            System.clearProperty("app.env");
        }
    }
}
