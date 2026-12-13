import io.pickleflow.expression.api.ExpressionEngine;
import io.pickleflow.reporting.api.ReporterFactory;
import io.pickleflow.runner.core.ConfigurationProvider;
import io.pickleflow.runner.core.ExpressionEngineProvider;
import io.pickleflow.runner.core.ObjectContainerProvider;

/**
 * Shared runner bootstrap, provider SPIs, and {@link io.pickleflow.runtime.Launcher} assembly for PickleFlow.
 */
module io.pickleflow.runner.core {
    requires transitive io.pickleflow.runtime;
    requires transitive io.pickleflow.config.api;
    requires transitive io.pickleflow.expression.api;
    requires transitive io.pickleflow.injection.api;
    requires transitive io.pickleflow.reporting.api;
    requires io.pickleflow.gherkin;

    exports io.pickleflow.runner.core;

    uses ConfigurationProvider;
    uses ObjectContainerProvider;
    uses ExpressionEngineProvider;
    uses ExpressionEngine;
    uses ReporterFactory;
}
