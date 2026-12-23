import io.github.pickleflow.runner.core.ConfigurationProvider;
import io.github.pickleflow.runner.core.ObjectContainerProvider;
import io.github.pickleflow.starter.micronaut.ApplicationContextBuilderCustomizer;
import io.github.pickleflow.starter.micronaut.MicronautConfigurationProvider;
import io.github.pickleflow.starter.micronaut.MicronautObjectContainerProvider;

/**
 * Shared runner-agnostic Micronaut PickleFlow starter wiring Micronaut Environment, ApplicationContext lifetimes, and
 * reporters.
 */
module io.github.pickleflow.starter.micronaut.core {
    requires transitive io.github.pickleflow.glue.annotation.api;
    requires transitive io.github.pickleflow.indexer.api;
    requires transitive io.github.pickleflow.runtime;
    requires transitive io.github.pickleflow.runner.core;
    requires transitive io.github.pickleflow.injection.micronaut;
    requires transitive io.github.pickleflow.config.micronaut;
    requires transitive io.github.pickleflow.reporting.console;
    requires transitive io.github.pickleflow.reporting.junitxml;
    requires transitive io.github.pickleflow.reporting.results;
    requires transitive io.micronaut.micronaut_core;
    requires transitive io.micronaut.micronaut_inject;
    requires static io.avaje.spi;

    exports io.github.pickleflow.starter.micronaut;

    uses ApplicationContextBuilderCustomizer;

    provides ConfigurationProvider with MicronautConfigurationProvider;
    provides ObjectContainerProvider with MicronautObjectContainerProvider;
}
