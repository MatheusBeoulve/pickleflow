package io.pickleflow.starter.standalone.testng;

import com.google.inject.Module;
import io.avaje.spi.ServiceProvider;
import io.pickleflow.config.api.Configuration;
import io.pickleflow.injection.api.ObjectContainer;
import io.pickleflow.injection.guice.GuiceObjectContainer;
import io.pickleflow.runner.core.ObjectContainerProvider;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.ServiceLoader;

/**
 * Default standalone TestNG {@link ObjectContainerProvider} backed by {@link GuiceObjectContainer}, discovering ordered
 * {@link GuiceModuleProvider}s and any user Guice {@link Module}s registered via {@link ServiceLoader}.
 */
@ServiceProvider(ObjectContainerProvider.class)
public final class StandaloneTestNGObjectContainerProvider implements ObjectContainerProvider {

    /** Creates a new standalone TestNG object container provider for {@link java.util.ServiceLoader}. */
    public StandaloneTestNGObjectContainerProvider() {}

    @Override
    public ObjectContainer create(Configuration configuration, ClassLoader loader) {
        Objects.requireNonNull(configuration, "configuration");
        Objects.requireNonNull(loader, "loader");
        List<Module> modules = new ArrayList<>();
        ServiceLoader.load(GuiceModuleProvider.class, loader).stream()
                .map(ServiceLoader.Provider::get)
                .sorted(Comparator.comparingInt(GuiceModuleProvider::order))
                .forEach(provider -> {
                    Module created = provider.create(configuration, loader);
                    if (created != null) {
                        modules.add(created);
                    }
                });
        for (Module module : ServiceLoader.load(Module.class, loader)) {
            modules.add(module);
        }
        return new GuiceObjectContainer(modules);
    }
}
