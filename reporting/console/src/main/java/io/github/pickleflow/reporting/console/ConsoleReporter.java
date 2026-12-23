package io.github.pickleflow.reporting.console;

import io.avaje.spi.ServiceProvider;
import io.github.pickleflow.reporting.ReportSessions;
import io.github.pickleflow.reporting.RunSnapshot;
import io.github.pickleflow.reporting.api.ReportSession;
import io.github.pickleflow.reporting.api.ReportSettings;
import io.github.pickleflow.reporting.api.Reporter;

import java.io.PrintStream;
import java.util.Objects;

/**
 * {@link Reporter} printing a concise feature/scenario tree and summary when a PickleFlow run completes.
 *
 * <p>Enabled by default unless {@code pickleflow.reporting.console.enabled=false} (or excluded via
 * {@code pickleflow.reporting.disabled}).</p>
 */
@ServiceProvider(Reporter.class)
public final class ConsoleReporter implements Reporter {

    /** Configuration property controlling whether the console reporter is active. */
    public static final String ENABLED_KEY = "pickleflow.reporting.console.enabled";

    private final PrintStream out;

    /**
     * Creates a reporter writing to {@link System#out}.
     */
    public ConsoleReporter() {
        this(System.out);
    }

    /**
     * Creates a reporter writing to {@code out}.
     *
     * @param out target output stream
     */
    public ConsoleReporter(PrintStream out) {
        this.out = Objects.requireNonNull(out, "out");
    }

    @Override
    public String id() {
        return "console";
    }

    @Override
    public int order() {
        return 0;
    }

    @Override
    public boolean enabled(ReportSettings settings) {
        Objects.requireNonNull(settings, "settings");
        return true;
    }

    @Override
    public ReportSession open(ReportSettings settings) {
        Objects.requireNonNull(settings, "settings");
        return ReportSessions.onComplete(this::printSummary);
    }

    private void printSummary(RunSnapshot snapshot) {
        StringBuilder buffer = new StringBuilder();
        buffer.append(System.lineSeparator())
                .append("PickleFlow Run: ")
                .append(snapshot.name())
                .append(" [").append(snapshot.status()).append(']')
                .append(" (").append(snapshot.outcome().duration().toMillis()).append(" ms)")
                .append(System.lineSeparator());

        for (RunSnapshot.FeatureSnapshot feature : snapshot.features()) {
            buffer.append("  Feature: ").append(feature.name())
                    .append(" [").append(feature.status()).append(']')
                    .append(System.lineSeparator());
            for (RunSnapshot.ScenarioSnapshot scenario : feature.scenarios()) {
                buffer.append("    Scenario: ").append(scenario.name())
                        .append(" [").append(scenario.status()).append("] (")
                        .append(scenario.duration().toMillis()).append(" ms)")
                        .append(System.lineSeparator());
            }
        }

        RunSnapshot.Counts counts = snapshot.counts();
        buffer.append(System.lineSeparator())
                .append("Summary: ").append(counts.total()).append(" scenario(s) — ")
                .append(counts.passed()).append(" passed, ")
                .append(counts.failed()).append(" failed, ")
                .append(counts.pending()).append(" pending, ")
                .append(counts.skipped()).append(" skipped")
                .append(System.lineSeparator());

        if (!snapshot.failures().isEmpty()) {
            buffer.append(System.lineSeparator()).append("Failures / Pending:").append(System.lineSeparator());
            for (RunSnapshot.FailureSnapshot failure : snapshot.failures()) {
                buffer.append("  - ").append(failure.label()).append(" [").append(failure.status()).append(']');
                String message = failure.message();
                if (message != null && !message.isBlank()) {
                    buffer.append(": ").append(message);
                }
                buffer.append(System.lineSeparator());
            }
        }

        out.print(buffer);
        out.flush();
    }
}
