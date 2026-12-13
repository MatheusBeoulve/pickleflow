package io.pickleflow.starter.standalone;

import com.google.inject.Module;
import io.avaje.spi.ServiceProvider;
import io.pickleflow.config.api.Configuration;
import io.pickleflow.injection.api.ObjectContainer;
import io.pickleflow.injection.guice.GuiceObjectContainer;
import io.pickleflow.runner.core.ObjectContainerProvider;

import java.util.ArrayList;
import java.util.List;
import java.util.ServiceLoader;

/**
 * Default standalone {@link ObjectContainerProvider} backed by {@link GuiceObjectContainer}, discovering any user
 * Guice {@link Module}s registered via {@link ServiceLoader}.
 */
@ServiceProvider(ObjectContainerProvider.class)
public final class StandaloneObjectContainerProvider implements ObjectContainerProvider {

    /** Creates a new standalone object container provider for {@link java.util.ServiceLoader}. */
    public StandaloneObjectContainerProvider() {}

    @Override
    public ObjectContainer create(Configuration configuration, ClassLoader loader) {
        List<Module> modules = new ArrayList<>();
        for (Module module : ServiceLoader.load(Module.class, loader)) {
            modules.add(module);
        }
        return new GuiceObjectContainer(modules);
    }
}
