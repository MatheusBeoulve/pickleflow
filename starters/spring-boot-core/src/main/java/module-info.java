import io.pickleflow.runner.core.ConfigurationProvider;
import io.pickleflow.runner.core.ObjectContainerProvider;
import io.pickleflow.starter.springboot.SpringApplicationCustomizer;
import io.pickleflow.starter.springboot.SpringBootConfigurationProvider;
import io.pickleflow.starter.springboot.SpringBootObjectContainerProvider;

/**
 * Shared runner-agnostic Spring Boot PickleFlow starter wiring Spring Environment, ApplicationContext lifetimes, and
 * reporters.
 */
module io.pickleflow.starter.springboot.core {
    requires transitive io.pickleflow.glue.annotation.api;
    requires transitive io.pickleflow.processor.api;
    requires transitive io.pickleflow.runtime;
    requires transitive io.pickleflow.runner.core;
    requires transitive io.pickleflow.injection.spring;
    requires transitive io.pickleflow.config.spring;
    requires transitive io.pickleflow.reporting.console;
    requires transitive io.pickleflow.reporting.junitxml;
    requires transitive io.pickleflow.reporting.results;
    requires transitive spring.boot;
    requires transitive spring.boot.autoconfigure;
    requires static io.avaje.spi;

    exports io.pickleflow.starter.springboot;

    uses SpringApplicationCustomizer;

    provides ConfigurationProvider with SpringBootConfigurationProvider;
    provides ObjectContainerProvider with SpringBootObjectContainerProvider;
}
