package io.pickleflow.config.smallrye;

import io.pickleflow.config.api.Configuration;
import io.pickleflow.config.api.ConfigurationSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.ServiceLoader;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SmallRyeConfigurationTest {

    @Test
    void loadsClasspathDefaultsProfilesAndOverrides() {
        ClassLoader loader = SmallRyeConfigurationTest.class.getClassLoader();
        SmallRyeConfiguration config = SmallRyeConfiguration.defaults(loader, Map.of(
                "pickleflow.profile", "staging",
                "env.override", "from-override"
        ));

        assertThat(config.get("pickleflow.base", String.class)).contains("from-pickleflow-properties");
        assertThat(config.get("pickleflow.env.url", String.class)).contains("https://staging.example.test");
        assertThat(config.get("env.override", String.class)).contains("from-override");
        assertThat(config.get("junit.setting", String.class)).contains("from-junit-platform");
        assertThat(config.get("missing.key", String.class)).isEmpty();
        assertThat(config.get("retries", Integer.class)).contains(3);
        assertThat(config.getList("tags", String.class)).containsExactly("smoke", "fast");
        assertThat(config.getList("missing.list", String.class)).isEmpty();
        assertThat(config.unwrap()).isNotNull();
        assertThat(SmallRyeConfiguration.of(config.unwrap()).get("retries", Integer.class)).contains(3);

        SmallRyeConfiguration missingProfile = SmallRyeConfiguration.defaults(
                loader, Map.of("pickleflow.profile", "nonexistent-profile"));
        assertThat(missingProfile.get("pickleflow.base", String.class)).contains("from-pickleflow-properties");
    }

    @Test
    void throwsClassCastExceptionOnInvalidConversion() {
        ClassLoader loader = SmallRyeConfigurationTest.class.getClassLoader();
        SmallRyeConfiguration config = SmallRyeConfiguration.defaults(loader, Map.of(
                "bad.number", "not-an-int",
                "bad.list", "1,two,3"
        ));

        assertThatThrownBy(() -> config.get("bad.number", Integer.class))
                .isInstanceOf(ClassCastException.class);
        assertThatThrownBy(() -> config.getList("bad.list", Integer.class))
                .isInstanceOf(ClassCastException.class);
    }

    @Test
    void loadsFileAndClasspathPropertiesThroughConfigurationSource(@TempDir Path tempDir) throws IOException {
        Path file = tempDir.resolve("custom.properties");
        Files.writeString(file, "app.name=pickleflow-test\napp.ports=8080,8443\n");

        ConfigurationSource source = ServiceLoader.load(ConfigurationSource.class).findFirst().orElseThrow();
        assertThat(source.accepts(file.toUri())).isTrue();
        assertThat(source.accepts(URI.create("classpath:pickleflow.properties"))).isTrue();
        assertThat(source.accepts(URI.create("http://example.com/config.properties"))).isFalse();
        assertThat(source.accepts(URI.create("file:///tmp/config.yaml"))).isFalse();

        Configuration fromFile = source.get(file.toUri());
        assertThat(fromFile.get("app.name", String.class)).contains("pickleflow-test");
        assertThat(fromFile.getList("app.ports", Integer.class)).containsExactly(8080, 8443);

        Configuration fromClasspath = source.get(URI.create("classpath:/pickleflow.properties"));
        assertThat(fromClasspath.get("pickleflow.base", String.class)).contains("from-pickleflow-properties");
    }
}
