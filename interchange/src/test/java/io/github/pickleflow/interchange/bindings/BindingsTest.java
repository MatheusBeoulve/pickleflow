package io.github.pickleflow.interchange.bindings;

import com.networknt.schema.SchemaRegistry;
import com.networknt.schema.SpecificationVersion;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** A bindings document is written in the published shape and reads back whole. */
class BindingsTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Test
    void bindingsOfEveryKindAreWrittenInThePublishedShapeAndReadBack() throws IOException {
        Bindings.Source hooks = new Bindings.Source("../glue/hooks.py", 4, 1, "hooks.with_browser");
        Bindings bindings = new Bindings("a Python collector", "fixture-1", List.of(
                Bindings.Binding.of(Bindings.Kind.AROUND, "hooks.with_browser").withScope("scenario", "around")
                        .withWhere("@web").withOrder(-1).withFeatureDirectories(List.of("shop", "")).withSource(hooks),
                Bindings.Binding.of(Bindings.Kind.OBSERVER, "hooks.log").withObserves("Finished"),
                Bindings.Binding.of(Bindings.Kind.POLICY, "Retry").withTag("Retry").withWhere("not @flaky"),
                Bindings.Binding.of(Bindings.Kind.CONFIGURER, "config.Payments").withWhere("@payments"),
                Bindings.Binding.of(Bindings.Kind.LOCK, "Database").withTag("Database")
                        .withResource("database", "write", 0).withAccessAttribute("mode"),
                Bindings.Binding.of(Bindings.Kind.POOL, "Browser").withTag("Browser").withResource("", "", 4)));

        Map<String, Object> data = bindings.write();
        try (InputStream in = Objects.requireNonNull(Bindings.class.getResourceAsStream(Bindings.SCHEMA))) {
            assertThat(SchemaRegistry.withDefaultDialect(SpecificationVersion.DRAFT_2020_12).getSchema(in)
                    .validate(JSON.valueToTree(data))).isEmpty();
        }
        Bindings.Reading reading = Bindings.read(JSON.readValue(JSON.writeValueAsString(data), Object.class));
        assertThat(reading.problems()).isEmpty();
        assertThat(reading.bindings()).isEqualTo(bindings);
    }

    @Test
    void aBindingOfAKindNotKnownIsLeftOutAndToldOf() {
        Bindings.Reading reading = Bindings.read(Map.of("format", 1, "producer", "later", "bindings", List.of(
                Map.of("kind", "timeout", "id", "t"), Map.of("kind", "around", "id", "a", "scope", "step",
                        "phase", "before", "extra", true))));
        assertThat(reading.bindings().bindings()).extracting(Bindings.Binding::id).containsExactly("a");
        assertThat(reading.problems()).singleElement().asString().startsWith("bindings[0]:");
    }

    @Test
    void rejectsMissingProducerAndLossyFloatOrderAndInvalidPoolSize() throws IOException {
        Bindings.Reading missingProducer = Bindings.read(Map.of("format", 1, "bindings", List.of()));
        assertThat(missingProducer.problems()).isNotEmpty();

        Bindings.Reading floatOrder = Bindings.read(Map.of("format", 1, "producer", "p", "bindings", List.of(
                Map.of("kind", "around", "id", "a", "scope", "step", "phase", "before", "order", 1.9))));
        assertThat(floatOrder.problems()).singleElement().asString().contains("bindings[0]");

        Bindings invalidPool = new Bindings("p", "", List.of(
                Bindings.Binding.of(Bindings.Kind.POOL, "Browser").withTag("Browser")));
        assertThatThrownBy(invalidPool::write).isInstanceOf(IllegalArgumentException.class);
    }
}
