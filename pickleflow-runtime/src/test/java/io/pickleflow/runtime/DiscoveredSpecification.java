package io.pickleflow.runtime;

import io.pickleflow.gherkin.model.Location;
import io.pickleflow.platform.api.Container;
import io.pickleflow.platform.api.Descriptor;
import io.pickleflow.platform.api.ExecutableSpecification;
import io.pickleflow.platform.api.Leaf;
import io.pickleflow.platform.api.OnChildFailure;

import java.util.List;

/**
 * A specification {@link LauncherTest} discovers, as generated ones are: its test copies it into an unnamed module, so
 * it names nothing but the platform API.
 */
public final class DiscoveredSpecification implements ExecutableSpecification {

    @Override
    public List<Container> features() {
        Leaf step = new Leaf(new Descriptor("found-step", Descriptor.Kind.STEP, "found-step", null, null,
                Location.UNKNOWN, List.of()), List.of(), List.of(), List.of(), lifetime -> { });
        return List.of(new Container(new Descriptor("discovered", Descriptor.Kind.FEATURE, "discovered", null, null,
                Location.UNKNOWN, List.of()), 1, OnChildFailure.CONTINUE, List.of(), List.of(), List.of(),
                List.of(step)));
    }

    @Override
    public List<Class<?>> glue() {
        return List.of();
    }
}
