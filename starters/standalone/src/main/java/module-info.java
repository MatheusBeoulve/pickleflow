import com.google.inject.Module;
import io.pickleflow.runner.core.ConfigurationProvider;
import io.pickleflow.runner.core.ExpressionEngineProvider;
import io.pickleflow.runner.core.ObjectContainerProvider;
import io.pickleflow.starter.standalone.GuiceModuleProvider;
import io.pickleflow.starter.standalone.StandaloneConfigurationProvider;
import io.pickleflow.starter.standalone.StandaloneExpressionEngineProvider;
import io.pickleflow.starter.standalone.StandaloneObjectContainerProvider;

/**
 * Standalone closed-box PickleFlow starter wiring SmallRye Config, Guice 7, SpEL, JUnit Platform runner, and reporters.
 */
module io.pickleflow.starter.standalone {
    requires transitive io.pickleflow.glue.annotation.api;
    requires transitive io.pickleflow.processor.api;
    requires transitive io.pickleflow.runtime;
    requires transitive io.pickleflow.runner.junit;
    requires transitive io.pickleflow.injection.guice;
    requires transitive io.pickleflow.expression.spel;
    requires transitive io.pickleflow.config.smallrye;
    requires transitive io.pickleflow.reporting.console;
    requires transitive io.pickleflow.reporting.junitxml;
    requires static io.avaje.spi;

    exports io.pickleflow.starter.standalone;

    uses Module;
    uses GuiceModuleProvider;

    provides ConfigurationProvider with StandaloneConfigurationProvider;
    provides ObjectContainerProvider with StandaloneObjectContainerProvider;
    provides ExpressionEngineProvider with StandaloneExpressionEngineProvider;
}
