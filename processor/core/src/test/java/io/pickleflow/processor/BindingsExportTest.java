package io.pickleflow.processor;

import io.pickleflow.interchange.bindings.Bindings;
import jakarta.json.Json;
import jakarta.json.JsonArray;
import jakarta.json.JsonObject;
import jakarta.json.JsonReader;
import jakarta.json.JsonString;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.tools.Diagnostic;
import java.io.IOException;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** The processor writes its bindings in the interchange format, for tools that know no Java. */
class BindingsExportTest {

    @TempDir
    Path directory;

    @Test
    void everyBindingIsWrittenWithWhereItAppliesAndWhereItIsDeclared() throws IOException {
        Compilation compilation = new Compilation(directory)
                .source("tags.Tags", """
                        package tags;

                        import io.pickleflow.gherkin.model.tag.Meta;
                        import io.pickleflow.glue.annotation.api.Where;
                        import io.pickleflow.processor.api.Group;
                        import io.pickleflow.processor.api.PolicyBy;
                        import io.pickleflow.processor.api.SharedResource;
                        import java.lang.annotation.*;

                        public final class Tags {
                            private Tags() {
                            }

                            @Meta(repeatable = true)
                            @SharedResource(accessAttribute = "mode")
                            @Retention(RetentionPolicy.RUNTIME)
                            public @interface ResourceLock {
                                enum Mode { READ, WRITE }

                                String value();

                                Mode mode() default Mode.WRITE;
                            }

                            @Meta
                            @Group(value = "browsers", strategy = Group.Strategy.POOL, concurrency = 2)
                            @Retention(RetentionPolicy.RUNTIME)
                            public @interface Browser {
                            }

                            @Meta
                            @PolicyBy(value = RetryPolicy.class, order = 2)
                            @Where("not @flaky")
                            @Retention(RetentionPolicy.RUNTIME)
                            public @interface Retry {
                            }
                        }
                        """)
                .source("tags.RetryPolicy", """
                        package tags;

                        import io.pickleflow.platform.api.Execution;
                        import io.pickleflow.platform.api.Middleware;

                        public final class RetryPolicy implements Middleware {
                            public RetryPolicy(Tags.Retry retry) {
                            }

                            @Override
                            public void execute(Execution execution) throws Throwable {
                                execution.proceed();
                            }
                        }
                        """)
                .source("features.shop.Hooks", """
                        package features.shop;

                        import io.pickleflow.glue.annotation.api.*;
                        import io.pickleflow.platform.api.Completed;
                        import io.pickleflow.platform.api.Execution;

                        @Glue(visibility = Glue.Visibility.PACKAGE)
                        class Hooks {
                            @Around(scope = "scenario", order = -1)
                            @Where("@web")
                            void browser(Execution scenario) throws Throwable {
                                scenario.proceed();
                            }

                            @Observer
                            void completed(Completed completed) {
                            }

                            @Given("a step")
                            void step() {
                            }
                        }
                        """)
                .feature("features/shop/shop.feature", """
                        Feature: Shop
                          @web @Retry @Browser @ResourceLock("db")
                          Scenario: Paying
                            Given a step
                        """)
                .compile();

        assertThat(compilation.success()).as(compilation.messages(Diagnostic.Kind.ERROR).toString())
                .isTrue();
        Path file = compilation.classes().resolve(PickleFlowProcessor.BINDINGS);
        assertThat(PublishedSchemas.errors(Bindings.class, Bindings.SCHEMA, file)).isEmpty();
        JsonObject document;
        try (JsonReader reader = Json.createReader(new StringReader(Files.readString(file, StandardCharsets.UTF_8)))) {
            document = reader.readObject();
        }
        JsonObject vocabulary;
        try (JsonReader reader = Json.createReader(new StringReader(Files.readString(
                compilation.classes().resolve("META-INF/pickleflow/vocabulary.json"), StandardCharsets.UTF_8)))) {
            vocabulary = reader.readObject();
        }
        assertThat(document.getString("fingerprint"))
                .isEqualTo(vocabulary.getJsonObject("origin").getString("fingerprint"));

        JsonArray bindings = document.getJsonArray("bindings");
        JsonObject around = find(bindings, "around");
        assertThat(around.getString("id")).isEqualTo("features.shop.Hooks#browser");
        assertThat(Map.of("scope", around.getString("scope"), "phase", around.getString("phase"),
                "where", around.getString("where"), "order", around.getInt("order")))
                .isEqualTo(Map.of("scope", "scenario", "phase", "around", "where", "(@web)", "order", -1));
        JsonObject source = around.getJsonObject("source");
        assertThat(Path.of(file.getParent().toUri().resolve(source.getString("uri"))))
                .isEqualTo(directory.resolve("src/features/shop/Hooks.java"));
        assertThat(source.getString("symbol")).isEqualTo("features.shop.Hooks#browser");
        // package glue reaches the directories of its package's features, as their paths are written
        assertThat(around.getJsonArray("featureDirectories").getValuesAs(JsonString.class))
                .extracting(JsonString::getString).containsExactly("features/shop");

        assertThat(find(bindings, "observer").getString("observes")).isEqualTo("Completed");
        JsonObject policy = find(bindings, "policy");
        assertThat(policy.getString("tag")).isEqualTo("Retry");
        assertThat(policy.getString("where")).isEqualTo("(not @flaky)");
        assertThat(policy.getJsonObject("source").getString("symbol")).isEqualTo("tags.RetryPolicy");
        JsonObject lock = find(bindings, "lock");
        assertThat(List.of(lock.getString("tag"), lock.getString("access"), lock.getString("accessAttribute")))
                .containsExactly("ResourceLock", "write", "mode");
        assertThat(lock.containsKey("resource")).as("each tag names its own").isFalse();
        JsonObject pool = find(bindings, "pool");
        assertThat(List.of(pool.getString("resource"), String.valueOf(pool.getInt("size"))))
                .containsExactly("browsers", "2");
    }

    private static JsonObject find(JsonArray bindings, String kind) {
        return bindings.getValuesAs(JsonObject.class).stream()
                .filter(binding -> binding.getString("kind").equals(kind)).findFirst().orElseThrow();
    }
}
