import io.pickleflow.runner.core.ConfigurationProvider;
import io.pickleflow.runner.core.ObjectContainerProvider;
import io.pickleflow.starter.micronaut.ApplicationContextBuilderCustomizer;
import io.pickleflow.starter.micronaut.MicronautConfigurationProvider;
import io.pickleflow.starter.micronaut.MicronautObjectContainerProvider;

/**
 * Shared runner-agnostic Micronaut PickleFlow starter wiring Micronaut Environment, ApplicationContext lifetimes, and
 * reporters.
 */
module io.pickleflow.starter.micronaut.core {
    requires transitive io.pickleflow.glue.annotation.api;
    requires transitive io.pickleflow.processor.api;
    requires transitive io.pickleflow.runtime;
    requires transitive io.pickleflow.runner.core;
    requires transitive io.pickleflow.injection.micronaut;
    requires transitive io.pickleflow.config.micronaut;
    requires transitive io.pickleflow.reporting.console;
    requires transitive io.pickleflow.reporting.junitxml;
    requires transitive io.pickleflow.reporting.results;
    requires transitive io.micronaut.micronaut_core;
    requires transitive io.micronaut.micronaut_inject;
    requires static io.avaje.spi;

    exports io.pickleflow.starter.micronaut;

    uses ApplicationContextBuilderCustomizer;

    provides ConfigurationProvider with MicronautConfigurationProvider;
    provides ObjectContainerProvider with MicronautObjectContainerProvider;
}
