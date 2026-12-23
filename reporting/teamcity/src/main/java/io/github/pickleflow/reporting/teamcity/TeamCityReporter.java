package io.github.pickleflow.reporting.teamcity;

import io.avaje.spi.ServiceProvider;
import io.github.pickleflow.reporting.ReportSessions;
import io.github.pickleflow.reporting.Reporters;
import io.github.pickleflow.reporting.api.ReportSession;
import io.github.pickleflow.reporting.api.ReportSettings;
import io.github.pickleflow.reporting.api.Reporter;

import java.io.PrintStream;
import java.util.Objects;

/**
 * Opt-in {@link Reporter} emitting TeamCity service messages ({@code ##teamcity[...]}) for JetBrains IDEs and
 * TeamCity CI.
 *
 * <p>Disabled by default; enable with {@code pickleflow.reporting.teamcity.enabled=true} (or include {@code teamcity}
 * in {@code pickleflow.reporting.enabled}). Scenarios are its tests; {@value #STEPS_KEY} adds their steps and the
 * arounds as nodes, for an IDE.</p>
 */
@ServiceProvider(Reporter.class)
public final class TeamCityReporter implements Reporter {

    /** Configuration key controlling whether TeamCity service messages are emitted. */
    public static final String ENABLED_KEY = "pickleflow.reporting.teamcity.enabled";

    /**
     * Configuration key making steps and arounds nodes of the test tree, scenarios their suites, for an IDE's test
     * tree; off by default, so that TeamCity counts, tracks and mutes scenarios as tests.
     */
    public static final String STEPS_KEY = "pickleflow.reporting.teamcity.steps";

    private final PrintStream out;

    /** Creates a reporter writing service messages to {@link System#out}. */
    public TeamCityReporter() {
        this(System.out);
    }

    /**
     * Creates a reporter writing service messages to {@code out}.
     *
     * @param out target stream
     */
    public TeamCityReporter(PrintStream out) {
        this.out = Objects.requireNonNull(out, "out");
    }

    @Override
    public String id() {
        return "teamcity";
    }

    @Override
    public int order() {
        return 0;
    }

    @Override
    public boolean enabled(ReportSettings settings) {
        Objects.requireNonNull(settings, "settings");
        return false;
    }

    @Override
    public ReportSession open(ReportSettings settings) {
        Objects.requireNonNull(settings, "settings");
        boolean steps = Reporters.flag(settings, STEPS_KEY).orElse(false);
        return ReportSessions.sequential(steps ? new TeamCityTreeSession(out) : new TeamCitySession(out));
    }
}
