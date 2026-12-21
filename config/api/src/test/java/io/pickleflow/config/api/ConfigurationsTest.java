package io.pickleflow.config.api;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ConfigurationsTest {

    @Test
    void normalizesKeysToEnvironmentVariableNames() {
        assertThat(Configurations.toEnvironmentVariable("pickleflow.spring.web-application-type"))
                .isEqualTo("PICKLEFLOW_SPRING_WEB_APPLICATION_TYPE");
        assertThat(Configurations.toEnvironmentVariable("PICKLEFLOW_RESULTS"))
                .isEqualTo("PICKLEFLOW_RESULTS");
        assertThat(Configurations.toEnvironmentVariable("app.a/b:c"))
                .isEqualTo("APP_A_B_C");
    }

    @Test
    void layersPropertiesProfilesEnvironmentSystemPropertiesAndOverrides(@TempDir Path tempDir) throws Exception {
        Files.writeString(tempDir.resolve(Configurations.JUNIT_PLATFORM_PROPERTIES), """
                layer.junit=junit
                layer.pickle=junit
                layer.profile=junit
                layer.env=junit
                layer.sys=junit
                layer.override=junit
                """, StandardCharsets.UTF_8);
        Files.writeString(tempDir.resolve(Configurations.PICKLEFLOW_PROPERTIES), """
                pickleflow.profile=staging
                layer.pickle=pickle
                layer.profile=pickle
                layer.env=pickle
                layer.sys=pickle
                layer.override=pickle
                """, StandardCharsets.UTF_8);
        Files.writeString(tempDir.resolve("pickleflow-staging.properties"), """
                layer.profile=staging
                layer.env=staging
                layer.sys=staging
                layer.override=staging
                """, StandardCharsets.UTF_8);

        Map<String, String> env = Map.of(
                "LAYER_ENV", "env",
                "LAYER_SYS", "env",
                "LAYER_OVERRIDE", "env"
        );
        Map<String, String> sys = Map.of(
                "layer.sys", "sys",
                "layer.override", "sys"
        );
        Map<String, String> overrides = Map.of(
                "layer.override", "override",
                "layer.env", "   "
        );

        try (URLClassLoader loader = new URLClassLoader(new URL[] {tempDir.toUri().toURL()}, null)) {
            Configuration config = Configurations.defaults(loader, overrides, sys::get, env::get);

            assertThat(config.get("layer.junit", String.class)).contains("junit");
            assertThat(config.get("layer.pickle", String.class)).contains("pickle");
            assertThat(config.get("layer.profile", String.class)).contains("staging");
            assertThat(config.get("layer.env", String.class)).contains("   ");
            assertThat(config.get("layer.sys", String.class)).contains("sys");
            assertThat(config.get("layer.override", String.class)).contains("override");
        }
    }

    @Test
    void supportsExactEnvironmentVariableAndProfileFromEnvironment(@TempDir Path tempDir) throws Exception {
        Files.writeString(tempDir.resolve("pickleflow-ci.properties"), "ci.flag=true\n", StandardCharsets.UTF_8);
        Map<String, String> env = Map.of(
                "PICKLEFLOW_PROFILE", "ci",
                "exact.env.key", "exact-value"
        );

        try (URLClassLoader loader = new URLClassLoader(new URL[] {tempDir.toUri().toURL()}, null)) {
            Configuration config = Configurations.defaults(loader, Map.of(), key -> null, env::get);

            assertThat(config.get("ci.flag", Boolean.class)).contains(true);
            assertThat(config.get("exact.env.key", String.class)).contains("exact-value");
        }
    }

    @Test
    void convertsSupportedTypesListsAndReportsFailures() {
        Configuration config = Configurations.ofMap(Map.of(
                "str", "hello",
                "int", " 42 ",
                "long", "9876543210",
                "double", "0.25",
                "bool", "true",
                "duration", "PT5S",
                "path", "build/out",
                "ints", "1, 2, , 3",
                "blank", "   ",
                "bad", "nope"
        ));

        assertThat(config.get("str", String.class)).contains("hello");
        assertThat(config.get("int", Integer.class)).contains(42);
        assertThat(config.get("long", Long.class)).contains(9876543210L);
        assertThat(config.get("double", Double.class)).contains(0.25);
        assertThat(config.get("bool", Boolean.class)).contains(true);
        assertThat(config.get("duration", Duration.class)).contains(Duration.ofSeconds(5));
        assertThat(config.get("path", Path.class)).contains(Path.of("build/out"));
        assertThat(config.getList("ints", Integer.class)).containsExactly(1, 2, 3);
        assertThat(config.getList("blank", String.class)).isEmpty();
        assertThat(config.getList("missing", String.class)).isEmpty();

        assertThatThrownBy(() -> config.get("bad", Integer.class))
                .isInstanceOf(ClassCastException.class)
                .hasCauseInstanceOf(NumberFormatException.class);
        assertThatThrownBy(() -> config.get("bad", Long.class))
                .isInstanceOf(ClassCastException.class)
                .hasCauseInstanceOf(NumberFormatException.class);
        assertThatThrownBy(() -> config.get("bad", Double.class))
                .isInstanceOf(ClassCastException.class)
                .hasCauseInstanceOf(NumberFormatException.class);
        assertThatThrownBy(() -> config.get("bad", Duration.class))
                .isInstanceOf(ClassCastException.class);
        assertThatThrownBy(() -> config.get("str", Object.class))
                .isInstanceOf(ClassCastException.class);
    }
}
