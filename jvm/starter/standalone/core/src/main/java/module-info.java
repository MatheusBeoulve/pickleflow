import com.google.inject.Module;
import io.github.pickleflow.runner.core.ConfigurationProvider;
import io.github.pickleflow.runner.core.ObjectContainerProvider;
import io.github.pickleflow.starter.standalone.GuiceModuleProvider;
import io.github.pickleflow.starter.standalone.StandaloneConfigurationProvider;
import io.github.pickleflow.starter.standalone.StandaloneObjectContainerProvider;

/**
 * Shared runner-agnostic standalone PickleFlow starter wiring SmallRye Config, Guice 7, and reporters.
 */
module io.github.pickleflow.starter.standalone.core {
    requires transitive io.github.pickleflow.glue.annotation.api;
    requires transitive io.github.pickleflow.indexer.api;
    requires transitive io.github.pickleflow.runtime;
    requires transitive io.github.pickleflow.runner.core;
    requires transitive io.github.pickleflow.injection.guice;
    requires transitive io.github.pickleflow.config.smallrye;
    requires transitive io.github.pickleflow.reporting.console;
    requires transitive io.github.pickleflow.reporting.junitxml;
    requires transitive io.github.pickleflow.reporting.results;
    requires static io.avaje.spi;

    exports io.github.pickleflow.starter.standalone;

    uses Module;
    uses GuiceModuleProvider;

    provides ConfigurationProvider with StandaloneConfigurationProvider;
    provides ObjectContainerProvider with StandaloneObjectContainerProvider;
}
