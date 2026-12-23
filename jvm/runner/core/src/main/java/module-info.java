import io.github.pickleflow.platform.api.ExecutableSpecification;
import io.github.pickleflow.reporting.api.Reporter;
import io.github.pickleflow.runner.core.ConfigurationProvider;
import io.github.pickleflow.runner.core.ObjectContainerProvider;
import io.github.pickleflow.runner.core.ObserverProvider;
import io.github.pickleflow.runner.core.ReportingObserverProvider;

/**
 * Shared runner bootstrap, provider SPIs, and {@link io.github.pickleflow.runtime.Launcher} assembly for PickleFlow.
 */
module io.github.pickleflow.runner.core {
    requires transitive io.github.pickleflow.runtime;
    requires transitive io.github.pickleflow.config.api;
    requires transitive io.github.pickleflow.injection.api;
    requires io.github.pickleflow.gherkin;
    requires io.github.pickleflow.interchange;
    requires io.github.pickleflow.reporting.api;
    requires static io.avaje.spi;

    exports io.github.pickleflow.runner.core;

    uses ConfigurationProvider;
    uses ObjectContainerProvider;
    uses ObserverProvider;
    uses Reporter;
    uses ExecutableSpecification;

    provides ObserverProvider with ReportingObserverProvider;
}
