package io.github.pickleflow.reporting.teamcity;

import io.avaje.spi.ServiceProvider;
import io.github.pickleflow.config.api.Configuration;
import io.github.pickleflow.injection.api.Lifetime;
import io.github.pickleflow.reporting.api.ReportSession;
import io.github.pickleflow.reporting.api.ReportSessions;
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
    public boolean enabled(Configuration configuration) {
        Objects.requireNonNull(configuration, "configuration");
        return false;
    }

    @Override
    public ReportSession open(Lifetime lifetime) {
        Objects.requireNonNull(lifetime, "lifetime");
        boolean steps = ReportSessions.configurationOf(lifetime)
                .flatMap(configuration -> configuration.get(STEPS_KEY, Boolean.class))
                .orElse(false);
        return ReportSessions.sequential(steps ? new TeamCityTreeSession(out) : new TeamCitySession(out));
    }
}
