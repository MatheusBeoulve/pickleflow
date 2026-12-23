package io.github.pickleflow.starter.micronaut;

import io.micronaut.context.ApplicationContextBuilder;

import java.util.Map;

/**
 * Extension SPI for customizing the {@link ApplicationContextBuilder} before PickleFlow starts the Micronaut
 * {@link io.micronaut.context.ApplicationContext}.
 */
@FunctionalInterface
public interface ApplicationContextBuilderCustomizer {

    /**
     * Ordering priority when multiple customizers are discovered (lower runs first).
     *
     * @return customizer order
     */
    default int order() {
        return 0;
    }

    /**
     * Customizes {@code builder} before {@link ApplicationContextBuilder#start()} is called.
     *
     * @param builder   mutable Micronaut application context builder
     * @param loader    class loader used for discovery
     * @param overrides highest-precedence configuration overrides
     */
    void customize(ApplicationContextBuilder builder, ClassLoader loader, Map<String, String> overrides);
}
