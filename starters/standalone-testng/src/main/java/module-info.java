import com.google.inject.Module;
import io.pickleflow.runner.core.ConfigurationProvider;
import io.pickleflow.runner.core.ObjectContainerProvider;
import io.pickleflow.starter.standalone.testng.GuiceModuleProvider;
import io.pickleflow.starter.standalone.testng.StandaloneTestNGConfigurationProvider;
import io.pickleflow.starter.standalone.testng.StandaloneTestNGObjectContainerProvider;

/**
 * Standalone TestNG PickleFlow starter wiring SmallRye Config, Guice 7, the TestNG runner, and reporters.
 */
module io.pickleflow.starter.standalone.testng {
    requires transitive io.pickleflow.glue.annotation.api;
    requires transitive io.pickleflow.processor.api;
    requires transitive io.pickleflow.runtime;
    requires transitive io.pickleflow.runner.testng;
    requires transitive io.pickleflow.injection.guice;
    requires transitive io.pickleflow.config.smallrye;
    requires transitive io.pickleflow.reporting.console;
    requires transitive io.pickleflow.reporting.junitxml;
    requires transitive io.pickleflow.reporting.results;
    requires static io.avaje.spi;

    exports io.pickleflow.starter.standalone.testng;

    uses Module;
    uses GuiceModuleProvider;

    provides ConfigurationProvider with StandaloneTestNGConfigurationProvider;
    provides ObjectContainerProvider with StandaloneTestNGObjectContainerProvider;
}
