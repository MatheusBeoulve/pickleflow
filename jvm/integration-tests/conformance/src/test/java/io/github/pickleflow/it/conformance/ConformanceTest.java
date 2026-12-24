package io.github.pickleflow.it.conformance;

import io.github.pickleflow.conformance.Conformance;
import io.github.pickleflow.conformance.ConformanceCase;
import io.github.pickleflow.conformance.ExpectedNode;
import io.github.pickleflow.injection.guice.GuiceObjectContainer;
import io.github.pickleflow.interchange.events.RunEvent;
import io.github.pickleflow.interchange.results.JsonLine;
import io.github.pickleflow.platform.interchange.InterchangeEvents;
import io.github.pickleflow.platform.api.Node;
import io.github.pickleflow.runner.PickleFlowRuntime;
import jakarta.json.Json;
import jakarta.json.JsonArray;
import jakarta.json.JsonNumber;
import jakarta.json.JsonObject;
import jakarta.json.JsonReader;
import jakarta.json.JsonString;
import jakarta.json.JsonValue;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.TestFactory;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.net.URI;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/** Runs each conformance case through the JVM runtime, one scenario at a time, and checks the run's events. */
class ConformanceTest {

    @TestFactory
    Stream<DynamicTest> everyCaseRunsAsItExpects() {
        List<?> names = (List<?>) Objects.requireNonNull(json(Conformance.INDEX));
        assertThat(names).isNotEmpty();
        return names.stream().map(name -> {
            ConformanceCase conformanceCase = ConformanceCase.read((String) name,
                    json(Conformance.CASES + name + "/case.json"));
            return DynamicTest.dynamicTest(conformanceCase.name() + ": " + conformanceCase.description(),
                    () -> check(conformanceCase));
        });
    }

    private static void check(ConformanceCase conformanceCase) {
        List<String> files = conformanceCase.features().stream()
                .map(feature -> conformanceCase.name() + "/" + feature)
                .toList();
        ConformanceSteps.newRun();
        List<RunEvent> events = new CopyOnWriteArrayList<>();
        InterchangeEvents listener = new InterchangeEvents(events::add);
        Map<String, String> settings = new HashMap<>();
        settings.put(PickleFlowRuntime.PARALLELISM_KEY, Integer.toString(conformanceCase.parallelism()));
        if (conformanceCase.query() != null) {
            settings.put(PickleFlowRuntime.QUERY_KEY, conformanceCase.query());
        }
        PickleFlowRuntime.builder(ConformanceTest.class.getClassLoader())
                .overrides(settings)
                .objects(new GuiceObjectContainer())
                .select(node -> inOneOf(node, files))
                .listener(listener)
                .build()
                .run();

        ExpectedNode observed = Conformance.observed(events);
        assertThat(Conformance.differences(conformanceCase.run(), observed))
                .as("the run was %s", JsonLine.write(Conformance.write(observed)))
                .isEmpty();
    }

    /** Whether {@code node} comes from one of the case's {@code files}: a class path feature's URI is classpath:path. */
    private static boolean inOneOf(Node node, List<String> files) {
        URI uri = node.descriptor().uri();
        return uri != null && files.contains(uri.getSchemeSpecificPart());
    }

    private static Object json(String resource) {
        try (InputStream in = Objects.requireNonNull(ConformanceTest.class.getClassLoader().getResourceAsStream(
                resource), resource); JsonReader reader = Json.createReader(in)) {
            return plain(reader.readValue());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static Object plain(JsonValue value) {
        return switch (value.getValueType()) {
            case OBJECT -> {
                Map<String, Object> map = new LinkedHashMap<>();
                ((JsonObject) value).forEach((key, item) -> map.put(key, plain(item)));
                yield map;
            }
            case ARRAY -> {
                List<Object> list = new ArrayList<>();
                ((JsonArray) value).forEach(item -> list.add(plain(item)));
                yield list;
            }
            case STRING -> ((JsonString) value).getString();
            case NUMBER -> ((JsonNumber) value).numberValue();
            case TRUE -> Boolean.TRUE;
            case FALSE -> Boolean.FALSE;
            case NULL -> "";
        };
    }
}
