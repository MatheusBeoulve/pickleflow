import io.github.pickleflow.runner.ConfigurationProvider;
import io.github.pickleflow.runner.ObjectContainerProvider;
import io.github.pickleflow.starter.cdi.CdiConfigurationProvider;
import io.github.pickleflow.starter.cdi.CdiObjectContainerProvider;

/**
 * Shared runner-agnostic CDI PickleFlow starter wiring a Jakarta CDI SE container for each scenario, which
 * {@code @CdiScenarios} classes can describe, SmallRye Config, and reporters.
 */
module io.github.pickleflow.starter.cdi {
    requires transitive io.github.pickleflow.glue.annotation.api;
    requires transitive io.github.pickleflow.platform.runtime;
    requires transitive io.github.pickleflow.runner;
    requires transitive io.github.pickleflow.injection.cdi;
    requires transitive io.github.pickleflow.config.smallrye;
    requires transitive io.github.pickleflow.reporting;
    requires static io.avaje.spi;

    exports io.github.pickleflow.starter.cdi;

    provides ConfigurationProvider with CdiConfigurationProvider;
    provides ObjectContainerProvider with CdiObjectContainerProvider;
}
