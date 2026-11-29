package io.pickleflow.platform;

import io.pickleflow.gherkin.model.Feature;
import io.pickleflow.gherkin.model.Scenario;
import io.pickleflow.gherkin.model.StepNode;
import io.pickleflow.gherkin.model.step.StepType;
import io.pickleflow.injection.api.ObjectFactory;
import io.pickleflow.platform.api.EventSource;
import io.pickleflow.platform.api.Status;
import io.pickleflow.platform.api.Suite;
import io.pickleflow.processor.api.Around;
import io.pickleflow.processor.api.GlueDefinition;
import io.pickleflow.processor.api.GlueProvider;
import io.pickleflow.processor.api.ScopeTarget;
import io.pickleflow.processor.api.SpecificationEvent;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.assertj.core.api.Assertions.assertThat;

class PickleFlowRunnerTest {

    @Test
    void letsTheGlueSubscribeAndWireEveryNodeOfTheRun() {
        DefaultEventBus events = new DefaultEventBus();
        List<String> seen = new CopyOnWriteArrayList<>();
        events.subscribe(SpecificationEvent.ScenarioStarted.class, 0, e -> seen.add("bus"));
        GlueDefinition definition = GlueDefinition.builder()
                .step(StepType.of("runner#go", StepType.Kind.GIVEN, "go"), (ctx, call) -> seen.add("step"))
                .build();
        GlueProvider glue = new GlueProvider() {
            @Override
            public GlueDefinition definition() {
                return definition;
            }

            @Override
            public Suite wire(Around.Scope scope, Suite suite, ScopeTarget target) {
                seen.add("wire:" + scope);
                return suite;
            }

            @Override
            public void subscribe(EventSource source, ObjectFactory objects) {
                source.subscribe(SpecificationEvent.ScenarioStarted.class, 10, e -> seen.add("listener:10"));
                source.subscribe(SpecificationEvent.ScenarioStarted.class, -10, e -> seen.add("listener:-10"));
            }
        };
        Feature feature = Feature.builder()
                .name("Runner")
                .addScenario(Scenario.builder().name("Go").addStep(StepNode.given("go")).build())
                .build();

        ObjectFactory objects = ObjectFactories.createRoot(PickleFlowRunnerTest.class.getClassLoader());
        Status status = PickleFlowRunner.run(glue, List.of(feature), PropertiesConfiguration.of(Map.of()), objects, events);

        assertThat(status).isEqualTo(Status.PASSED);
        assertThat(seen).containsExactly(
                "wire:SUITE", "wire:FEATURE", "wire:SCENARIO", "wire:STEP",
                "listener:-10", "bus", "listener:10", "step");
    }
}
