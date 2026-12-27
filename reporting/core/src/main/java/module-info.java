/**
 * PickleFlow's reports, each a listener of a run's language-neutral events: the console summary, JUnit XML, Cucumber
 * JSON, results, events and TeamCity service messages.
 */
module io.github.pickleflow.reporting {
    requires transitive io.github.pickleflow.reporting.api;

    exports io.github.pickleflow.reporting;
}
