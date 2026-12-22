package io.pickleflow.runtime;

import io.pickleflow.gherkin.model.step.StepType;
import io.pickleflow.platform.api.AroundDefinition;
import io.pickleflow.platform.api.ExecutableSpecification;
import io.pickleflow.platform.api.FeatureLocation;
import io.pickleflow.platform.api.GlueFilter;
import io.pickleflow.platform.api.ObserverDefinition;
import io.pickleflow.platform.api.ParameterTypeDefinition;
import io.pickleflow.platform.api.StepDefinition;
import io.pickleflow.platform.api.TagDefinition;

import java.util.List;

/**
 * A specification {@link LauncherTest} discovers, as generated ones are: its test copies it into an unnamed module, so
 * it names nothing but the platform API, and says what ran through a system property.
 */
public final class DiscoveredSpecification implements ExecutableSpecification {

    /** Set to what ran: the step, then the run around. */
    static final String PROPERTY = "pickleflow.test.discovered";

    @Override
    public List<FeatureLocation> features() {
        return List.of(new FeatureLocation.Classpath("features", List.of("features/discovered.feature")));
    }

    @Override
    public List<StepDefinition> steps() {
        return List.of(new StepDefinition(new StepType("DiscoveredSpecification#step", StepType.Kind.ANY,
                "a step the specification binds", StepType.PatternKind.EXPRESSION, List.of(), StepType.Argument.NONE,
                "", "", ""), GlueFilter.NONE, null, null,
                (lifetime, values, argument) -> System.setProperty(PROPERTY, "step"),
                List.of(DiscoveredSpecification.class)));
    }

    @Override
    public List<ParameterTypeDefinition> parameterTypes() {
        return List.of();
    }

    @Override
    public List<AroundDefinition> arounds() {
        return List.of(new AroundDefinition("DiscoveredSpecification.around", "run", 0, GlueFilter.NONE, null, execution -> {
            execution.proceed();
            System.setProperty(PROPERTY, System.getProperty(PROPERTY) + ", around "
                    + execution.node().descriptor().kind());
        }, List.of()));
    }

    @Override
    public List<ObserverDefinition> observers() {
        return List.of();
    }

    @Override
    public List<TagDefinition> tags() {
        return List.of();
    }
}
