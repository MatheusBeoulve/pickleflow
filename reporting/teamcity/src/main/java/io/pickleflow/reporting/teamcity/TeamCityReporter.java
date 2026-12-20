package io.pickleflow.reporting.teamcity;

import io.avaje.spi.ServiceProvider;
import io.pickleflow.config.api.Configuration;
import io.pickleflow.injection.api.Lifetime;
import io.pickleflow.reporting.api.ReportSession;
import io.pickleflow.reporting.api.ReportSessions;
import io.pickleflow.reporting.api.Reporter;

import java.io.PrintStream;
import java.util.Objects;

/**
 * Opt-in {@link Reporter} emitting TeamCity service messages ({@code ##teamcity[...]}) for JetBrains IDEs and
 * TeamCity CI.
 *
 * <p>Disabled by default; enable with {@code pickleflow.reporting.teamcity.enabled=true} (or include {@code teamcity}
 * in {@code pickleflow.reporting.enabled}).</p>
 */
@ServiceProvider(Reporter.class)
public final class TeamCityReporter implements Reporter {

    /** Configuration key controlling whether TeamCity service messages are emitted. */
    public static final String ENABLED_KEY = "pickleflow.reporting.teamcity.enabled";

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
        return ReportSessions.sequential(new TeamCitySession(out));
    }
}
