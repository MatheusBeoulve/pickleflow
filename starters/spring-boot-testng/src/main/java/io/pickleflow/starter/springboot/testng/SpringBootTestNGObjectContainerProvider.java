package io.pickleflow.starter.springboot.testng;

import io.avaje.spi.ServiceProvider;
import io.pickleflow.config.api.Configuration;
import io.pickleflow.injection.api.ObjectContainer;
import io.pickleflow.injection.spring.SpringObjectContainer;
import io.pickleflow.runner.core.ObjectContainerProvider;

import java.util.Objects;

/**
 * Spring Boot TestNG {@link ObjectContainerProvider} overriding standalone defaults at priority {@value #PRIORITY}.
 */
@ServiceProvider(ObjectContainerProvider.class)
public final class SpringBootTestNGObjectContainerProvider implements ObjectContainerProvider {

    /** Provider selection priority overriding standalone defaults. */
    public static final int PRIORITY = 100;

    /** Creates a new Spring Boot TestNG object container provider for {@link java.util.ServiceLoader}. */
    public SpringBootTestNGObjectContainerProvider() {}

    @Override
    public int priority() {
        return PRIORITY;
    }

    @Override
    public ObjectContainer create(Configuration configuration, ClassLoader loader) {
        Objects.requireNonNull(configuration, "configuration");
        Objects.requireNonNull(loader, "loader");
        if (configuration instanceof SpringBootTestNGConfiguration bootConfig) {
            return new SpringObjectContainer(bootConfig.context(), true);
        }
        return SpringObjectContainer.standalone();
    }
}
