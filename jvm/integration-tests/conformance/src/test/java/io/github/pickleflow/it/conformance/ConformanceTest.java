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
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.TestFactory;

import java.net.URI;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/** Runs each run case of the conformance kit through the JVM's runner, with its parallelism and query, and checks its events. */
class ConformanceTest {

    @TestFactory
    Stream<DynamicTest> everyCaseRunsAsItExpects() {
        List<?> names = (List<?>) Objects.requireNonNull(CaseFiles.json(Conformance.INDEX));
        assertThat(names).isNotEmpty();
        return names.stream()
                .map(name -> ConformanceCase.read((String) name, CaseFiles.json(Conformance.CASES + name + "/case.json")))
                .filter(conformanceCase -> conformanceCase.run() != null)
                .map(conformanceCase -> DynamicTest.dynamicTest(conformanceCase.name() + ": "
                        + conformanceCase.description(), () -> check(conformanceCase)));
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
        assertThat(Conformance.differences(Objects.requireNonNull(conformanceCase.run()), observed))
                .as("the run was %s", JsonLine.write(Conformance.write(observed)))
                .isEmpty();
    }

    /** Whether {@code node} comes from one of the case's {@code files}: a class path feature's URI is classpath:path. */
    private static boolean inOneOf(Node node, List<String> files) {
        URI uri = node.descriptor().uri();
        return uri != null && files.contains(uri.getSchemeSpecificPart());
    }
}
