import io.github.pickleflow.platform.api.ExecutableSpecification;
import io.github.pickleflow.platform.api.FailureClassifier;
import io.github.pickleflow.reporting.api.RunListener;
import io.github.pickleflow.runner.ConfigurationProvider;
import io.github.pickleflow.runner.ObjectContainerProvider;
import io.github.pickleflow.runner.ObserverProvider;
import io.github.pickleflow.runner.ReportingObserverProvider;

/**
 * Shared runner bootstrap, provider SPIs, and {@link io.github.pickleflow.platform.runtime.Launcher} assembly for PickleFlow.
 */
module io.github.pickleflow.runner {
    requires transitive io.github.pickleflow.platform.runtime;
    requires transitive io.github.pickleflow.config.api;
    requires transitive io.github.pickleflow.injection.api;
    requires io.github.pickleflow.gherkin;
    requires io.github.pickleflow.interchange;
    requires io.github.pickleflow.reporting;
    requires io.github.pickleflow.platform.interchange;
    requires static io.avaje.spi;

    exports io.github.pickleflow.runner;

    uses ConfigurationProvider;
    uses ObjectContainerProvider;
    uses ObserverProvider;
    uses ExecutableSpecification;
    uses FailureClassifier;
    uses RunListener;

    provides ObserverProvider with ReportingObserverProvider;
}
