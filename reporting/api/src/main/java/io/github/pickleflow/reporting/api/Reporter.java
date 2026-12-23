package io.github.pickleflow.reporting.api;

/**
 * A kind of report a run can write, found by {@link java.util.ServiceLoader}: what the run's host opens once a run,
 * and tells of the run's {@link io.github.pickleflow.interchange.events.RunEvent events}, whatever language the run
 * is in.
 *
 * <p>An implementation has a public no-argument constructor, and keeps nothing of one run for the next: what a run
 * needs is in the {@link ReportSession} it opens. A host decides which reporters a run writes, from their
 * {@linkplain #id() ids} and the run's settings:</p>
 * <ol>
 *     <li>{@code pickleflow.reporting.<id>.enabled}, when set;</li>
 *     <li>else not when {@value #DISABLED_KEY} names it;</li>
 *     <li>else, when {@value #ENABLED_KEY} names any, whether it names it;</li>
 *     <li>else {@link #enabled(ReportSettings)}.</li>
 * </ol>
 *
 * @since 0.1.0
 */
public interface Reporter {

    /** Comma-separated ids of the only reporters a run writes, when not empty. */
    String ENABLED_KEY = "pickleflow.reporting.enabled";
    /** Comma-separated ids of reporters a run does not write. */
    String DISABLED_KEY = "pickleflow.reporting.disabled";
    /** The directory reporters that write files write them in, unless a reporter's own setting says otherwise. */
    String OUTPUT_DIR_KEY = "pickleflow.reporting.output-dir";
    /** What the settings of one reporter begin with, followed by its id. */
    String REPORTER_KEY_PREFIX = "pickleflow.reporting.";

    /**
     * @return what identifies it among a run's reporters, such as {@code console} or {@code junit-xml}
     */
    String id();

    /**
     * @return where it comes among a run's reporters, lower first
     */
    int order();

    /**
     * @param settings the run's settings
     * @return whether a run with them writes it when no {@code pickleflow.reporting} setting says
     */
    boolean enabled(ReportSettings settings);

    /**
     * @param settings the run's settings
     * @return a session for one run, told of its events from its plan on
     * @throws IllegalStateException if the settings do not let it write the report
     */
    ReportSession open(ReportSettings settings);
}
