import io.github.pickleflow.reporting.api.Reporter;
import io.github.pickleflow.reporting.console.ConsoleReporter;
import io.github.pickleflow.reporting.events.EventsReporter;
import io.github.pickleflow.reporting.junitxml.JUnitXmlReporter;
import io.github.pickleflow.reporting.results.ResultsReporter;
import io.github.pickleflow.reporting.teamcity.TeamCityReporter;

/**
 * PickleFlow's reporters, written from a run's interchange events: the console, JUnit XML, results, TeamCity and
 * events reports, each written when a run's settings enable it, and what they share: a run's tree and snapshot, and
 * which reporters a run writes.
 */
module io.github.pickleflow.reporting {
    requires transitive io.github.pickleflow.reporting.api;
    requires java.xml;
    requires static io.avaje.spi;

    uses Reporter;

    exports io.github.pickleflow.reporting;
    exports io.github.pickleflow.reporting.console;
    exports io.github.pickleflow.reporting.events;
    exports io.github.pickleflow.reporting.junitxml;
    exports io.github.pickleflow.reporting.results;
    exports io.github.pickleflow.reporting.teamcity;

    provides Reporter with ConsoleReporter, EventsReporter, JUnitXmlReporter, ResultsReporter, TeamCityReporter;
}
