import io.pickleflow.reporting.api.Reporter;
import io.pickleflow.reporting.teamcity.TeamCityReporter;

/**
 * TeamCity service-message reporter for PickleFlow runs.
 */
module io.pickleflow.reporting.teamcity {
    requires transitive io.pickleflow.reporting.api;
    requires static io.avaje.spi;

    exports io.pickleflow.reporting.teamcity;

    provides Reporter with TeamCityReporter;
}
