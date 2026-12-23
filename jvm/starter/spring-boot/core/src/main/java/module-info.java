import io.github.pickleflow.runner.core.ConfigurationProvider;
import io.github.pickleflow.runner.core.ObjectContainerProvider;
import io.github.pickleflow.starter.springboot.SpringApplicationCustomizer;
import io.github.pickleflow.starter.springboot.SpringBootConfigurationProvider;
import io.github.pickleflow.starter.springboot.SpringBootObjectContainerProvider;

/**
 * Shared runner-agnostic Spring Boot PickleFlow starter wiring Spring Environment, ApplicationContext lifetimes, and
 * reporters.
 */
module io.github.pickleflow.starter.springboot.core {
    requires transitive io.github.pickleflow.glue.annotation.api;
    requires transitive io.github.pickleflow.indexer.api;
    requires transitive io.github.pickleflow.runtime;
    requires transitive io.github.pickleflow.runner.core;
    requires transitive io.github.pickleflow.injection.spring;
    requires transitive io.github.pickleflow.config.spring;
    requires transitive io.github.pickleflow.reporting.console;
    requires transitive io.github.pickleflow.reporting.junitxml;
    requires transitive io.github.pickleflow.reporting.results;
    requires transitive spring.boot;
    requires transitive spring.boot.autoconfigure;
    requires static io.avaje.spi;

    exports io.github.pickleflow.starter.springboot;

    uses SpringApplicationCustomizer;

    provides ConfigurationProvider with SpringBootConfigurationProvider;
    provides ObjectContainerProvider with SpringBootObjectContainerProvider;
}
