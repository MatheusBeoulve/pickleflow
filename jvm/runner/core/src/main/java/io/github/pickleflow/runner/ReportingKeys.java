package io.github.pickleflow.runner;

/**
 * The settings that choose which reports a JVM run writes, and where.
 *
 * <p>A report is written when its {@code pickleflow.reporting.<id>.enabled} setting says so; else not when
 * {@value #DISABLED_KEY} names it; else, when {@value #ENABLED_KEY} names any, when it names it; else by default. The
 * built-in reports' ids are {@value #CONSOLE}, {@value #JUNIT_XML}, {@value #RESULTS}, {@value #EVENTS} and
 * {@value #TEAMCITY}; a report of the class path's, a
 * {@link io.github.pickleflow.reporting.api.RunListener RunListener} it provides as a service, is written by default
 * and its id is its class's name.</p>
 *
 * @since 0.1.0
 */
public final class ReportingKeys {

    /** Comma-separated ids of the only reports a run writes, when not empty. */
    public static final String ENABLED_KEY = "pickleflow.reporting.enabled";
    /** Comma-separated ids of reports a run does not write. */
    public static final String DISABLED_KEY = "pickleflow.reporting.disabled";
    /** The directory reports written to files are written in, unless a report's own setting says otherwise. */
    public static final String OUTPUT_DIR_KEY = "pickleflow.reporting.output-dir";

    /** The console summary, written to standard output when the run completes; written by default. */
    public static final String CONSOLE = "console";
    /** JUnit XML, written when the run completes; written by default when {@value #JUNIT_XML_OUTPUT_DIR_KEY} is set. */
    public static final String JUNIT_XML = "junit-xml";
    /** The directory of the JUnit XML report. */
    public static final String JUNIT_XML_OUTPUT_DIR_KEY = "pickleflow.reporting.junit-xml.output-dir";
    /** The name of the JUnit XML report's file, in its directory. */
    public static final String JUNIT_XML_FILE_NAME_KEY = "pickleflow.reporting.junit-xml.file-name";
    /** The directory of the JUnit XML report when no setting names one. */
    public static final String JUNIT_XML_DEFAULT_OUTPUT_DIR = "build/test-results/pickleflow";
    /** The name of the JUnit XML report's file when no setting names one. */
    public static final String JUNIT_XML_DEFAULT_FILE_NAME = "TEST-pickleflow.xml";

    /** The run's results, as it goes; written by default when a file is named for them. */
    public static final String RESULTS = "results";
    /** The file of the run's results. */
    public static final String RESULTS_FILE_KEY = "pickleflow.reporting.results.file";
    /** The environment variable naming the file of the run's results, as a tool running the tests sets it. */
    public static final String RESULTS_ENVIRONMENT = "PICKLEFLOW_RESULTS";

    /**
     * The most bytes content published while a run goes may hold in its reports, as bytes or as UTF-8 text; larger
     * content is left out, and its event tells of it. 10 MiB unless set.
     */
    public static final String MAX_CONTENT_BYTES_KEY = "pickleflow.reporting.content.max-bytes";

    /** The run's events, as they happen; written by default when a file is named for them. */
    public static final String EVENTS = "events";
    /** The file of the run's events, {@code -} for standard output, where they are written when none is named. */
    public static final String EVENTS_FILE_KEY = "pickleflow.reporting.events.file";
    /** The environment variable naming the file of the run's events. */
    public static final String EVENTS_ENVIRONMENT = "PICKLEFLOW_EVENTS_FILE";

    /**
     * Cucumber's JSON report, the {@code cucumber.json} tools reading Cucumber's results take, written when the run
     * completes; written by default when a file is named for it.
     */
    public static final String CUCUMBER_JSON = "cucumber-json";
    /** The file of Cucumber's JSON report. */
    public static final String CUCUMBER_JSON_FILE_KEY = "pickleflow.reporting.cucumber-json.file";
    /**
     * The name of Cucumber's JSON report's file when no setting names one, in {@value #OUTPUT_DIR_KEY}, or else in
     * {@value #CUCUMBER_JSON_DEFAULT_OUTPUT_DIR}.
     */
    public static final String CUCUMBER_JSON_DEFAULT_FILE_NAME = "cucumber.json";
    /** The directory of Cucumber's JSON report when no setting names one. */
    public static final String CUCUMBER_JSON_DEFAULT_OUTPUT_DIR = "build/reports/pickleflow";

    /** TeamCity service messages, to standard output, as they happen. */
    public static final String TEAMCITY = "teamcity";
    /**
     * How much of the tree the TeamCity messages show: {@code scenarios}, the default, as TeamCity's tests;
     * {@code steps}, the Gherkin tree, for an IDE; or {@code arounds}, that tree and the arounds and configurers
     * wrapping its nodes.
     */
    public static final String TEAMCITY_DETAIL_KEY = "pickleflow.reporting.teamcity.detail";

    private ReportingKeys() {
    }

    /**
     * @param id a report's id
     * @return the setting saying whether a run writes it
     */
    public static String enabledKey(String id) {
        return "pickleflow.reporting." + id + ".enabled";
    }
}
