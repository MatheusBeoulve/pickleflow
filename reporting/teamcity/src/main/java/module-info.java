import io.github.pickleflow.reporting.api.Reporter;
import io.github.pickleflow.reporting.teamcity.TeamCityReporter;

/**
 * TeamCity service-message reporter for PickleFlow runs.
 */
module io.github.pickleflow.reporting.teamcity {
    requires transitive io.github.pickleflow.reporting.api;
    requires io.github.pickleflow.reporting;
    requires static io.avaje.spi;

    exports io.github.pickleflow.reporting.teamcity;

    provides Reporter with TeamCityReporter;
}
