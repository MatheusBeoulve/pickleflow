package io.github.pickleflow.runner.junit5;

import io.github.pickleflow.platform.api.ExecutableSpecification;
import io.github.pickleflow.platform.runtime.Launcher;
import org.jspecify.annotations.Nullable;
import org.junit.platform.engine.UniqueId;
import org.junit.platform.engine.support.descriptor.EngineDescriptor;

import java.util.List;
import java.util.Map;

/** Root {@link EngineDescriptor} holding discovery metadata or a prebuilt test {@link Launcher}. */
final class PickleFlowEngineDescriptor extends EngineDescriptor {

    private final @Nullable ClassLoader loader;
    private final @Nullable Map<String, String> overrides;
    private final @Nullable List<ExecutableSpecification> selectedSpecs;
    private final @Nullable Launcher prebuiltLauncher;
    private final PickleFlowTestEngine.@Nullable DelegatingListener delegatingListener;

    PickleFlowEngineDescriptor(UniqueId uniqueId,
                                       String displayName,
                                       @Nullable ClassLoader loader,
                                       @Nullable Map<String, String> overrides,
                                       @Nullable List<ExecutableSpecification> selectedSpecs,
                                       @Nullable Launcher prebuiltLauncher,
                                       PickleFlowTestEngine.@Nullable DelegatingListener delegatingListener) {
        super(uniqueId, displayName);
        this.loader = loader;
        this.overrides = overrides != null ? Map.copyOf(overrides) : null;
        this.selectedSpecs = selectedSpecs != null ? List.copyOf(selectedSpecs) : null;
        this.prebuiltLauncher = prebuiltLauncher;
        this.delegatingListener = delegatingListener;
    }

    @Nullable ClassLoader loader() {
        return loader;
    }

    @Nullable Map<String, String> overrides() {
        return overrides;
    }

    @Nullable List<ExecutableSpecification> selectedSpecs() {
        return selectedSpecs;
    }

    @Nullable Launcher prebuiltLauncher() {
        return prebuiltLauncher;
    }

    PickleFlowTestEngine.@Nullable DelegatingListener delegatingListener() {
        return delegatingListener;
    }
}
