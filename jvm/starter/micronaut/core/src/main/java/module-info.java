import io.github.pickleflow.runner.ObjectContainerProvider;
import io.github.pickleflow.starter.micronaut.MicronautObjectContainerProvider;

/**
 * Shared runner-agnostic Micronaut PickleFlow starter: the run's glue from a plain Micronaut context, and reporters;
 * scenarios get their application contexts from {@code @MicronautScenarios} classes or configurers.
 */
module io.github.pickleflow.starter.micronaut {
    requires transitive io.github.pickleflow.glue.annotation.api;
    requires transitive io.github.pickleflow.platform.runtime;
    requires transitive io.github.pickleflow.runner;
    requires transitive io.github.pickleflow.injection.micronaut;
    requires transitive io.github.pickleflow.config.micronaut;
    requires transitive io.github.pickleflow.reporting;
    requires transitive io.micronaut.micronaut_core;
    requires transitive io.micronaut.micronaut_inject;
    requires static io.avaje.spi;

    exports io.github.pickleflow.starter.micronaut;

    provides ObjectContainerProvider with MicronautObjectContainerProvider;
}
