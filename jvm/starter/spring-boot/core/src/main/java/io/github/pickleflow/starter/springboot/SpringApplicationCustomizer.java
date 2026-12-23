package io.github.pickleflow.starter.springboot;

import org.springframework.boot.builder.SpringApplicationBuilder;

import java.util.Map;

/**
 * Extension SPI for customizing the {@link SpringApplicationBuilder} before PickleFlow boots the Spring Boot
 * {@link org.springframework.context.ConfigurableApplicationContext}.
 */
@FunctionalInterface
public interface SpringApplicationCustomizer {

    /**
     * Ordering priority when multiple customizers are discovered (lower runs first).
     *
     * @return customizer order
     */
    default int order() {
        return 0;
    }

    /**
     * Customizes {@code builder} before {@link SpringApplicationBuilder#run(String...)} is called.
     *
     * @param builder   mutable Spring application builder
     * @param loader    class loader used for discovery
     * @param overrides highest-precedence configuration overrides
     */
    void customize(SpringApplicationBuilder builder, ClassLoader loader, Map<String, String> overrides);
}
