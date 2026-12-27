package io.github.pickleflow.starter.standalone;

import com.google.inject.Module;
import io.avaje.spi.ServiceProvider;
import io.github.pickleflow.config.api.Configuration;
import io.github.pickleflow.injection.api.ObjectContainer;
import io.github.pickleflow.injection.guice.GuiceObjectContainer;
import io.github.pickleflow.runner.ObjectContainerProvider;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.ServiceLoader;

/**
 * Default standalone {@link ObjectContainerProvider} backed by {@link GuiceObjectContainer}, with the Guice
 * {@link Module}s registered via {@link ServiceLoader}, such as those binding another library's scope annotations to
 * PickleFlow's. Scenarios get injectors of their own from {@link GuiceScenarios} classes.
 */
@ServiceProvider(ObjectContainerProvider.class)
public final class StandaloneObjectContainerProvider implements ObjectContainerProvider {

    /** Creates a new standalone object container provider for {@link java.util.ServiceLoader}. */
    public StandaloneObjectContainerProvider() {}

    @Override
    public ObjectContainer create(Configuration configuration, ClassLoader loader) {
        Objects.requireNonNull(configuration, "configuration");
        Objects.requireNonNull(loader, "loader");
        List<Module> modules = new ArrayList<>();
        for (Module module : ServiceLoader.load(Module.class, loader)) {
            modules.add(module);
        }
        return new GuiceObjectContainer(modules);
    }
}
