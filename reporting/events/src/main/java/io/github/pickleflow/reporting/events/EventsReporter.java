package io.github.pickleflow.reporting.events;

import io.avaje.spi.ServiceProvider;
import io.github.pickleflow.reporting.ReportSessions;
import io.github.pickleflow.reporting.Reporters;
import io.github.pickleflow.reporting.api.ReportSession;
import io.github.pickleflow.reporting.api.ReportSettings;
import io.github.pickleflow.reporting.api.Reporter;
import org.jspecify.annotations.Nullable;

import java.io.PrintStream;
import java.nio.file.Path;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;

/**
 * Opt-in {@link Reporter} streaming a run's events as newline-delimited JSON in the interchange
 * {@link io.github.pickleflow.interchange.events.RunEvents events format}, for editors and tools to follow the run.
 *
 * <p>Enabled automatically when {@value #FILE_KEY} or environment variable {@value #ENVIRONMENT} is set (use {@code -}
 * for stdout), or explicitly via {@code pickleflow.reporting.events.enabled=true} (which streams to stdout unless a
 * file is configured).</p>
 */
@ServiceProvider(Reporter.class)
public final class EventsReporter implements Reporter {

    /** Configuration key enabling the streaming NDJSON event reporter. */
    public static final String ENABLED_KEY = "pickleflow.reporting.events.enabled";
    /** Configuration key naming the target NDJSON file (use {@code -} or omit for stdout). */
    public static final String FILE_KEY = "pickleflow.reporting.events.file";
    /** Environment variable naming the target NDJSON file. */
    public static final String ENVIRONMENT = "PICKLEFLOW_EVENTS_FILE";

    private final PrintStream out;
    private final Function<String, @Nullable String> environment;

    /** Creates a reporter writing to {@link System#out} when no file is configured. */
    public EventsReporter() {
        this(System.out, System::getenv);
    }

    /**
     * Creates a reporter writing to {@code out} when no file is configured and reading {@code environment}.
     *
     * @param out         fallback stream
     * @param environment environment variable lookup
     */
    public EventsReporter(PrintStream out, Function<String, @Nullable String> environment) {
        this.out = Objects.requireNonNull(out, "out");
        this.environment = Objects.requireNonNull(environment, "environment");
    }

    @Override
    public String id() {
        return "events";
    }

    @Override
    public int order() {
        return 0;
    }

    @Override
    public boolean enabled(ReportSettings settings) {
        return rawTarget(Objects.requireNonNull(settings, "settings")).isPresent();
    }

    @Override
    public ReportSession open(ReportSettings settings) {
        Objects.requireNonNull(settings, "settings");
        return rawTarget(settings)
                .filter(value -> !"-".equals(value))
                .map(Path::of)
                .<ReportSession>map(EventsSession::new)
                .orElseGet(() -> ReportSessions.sequential(new EventsSession(out)));
    }

    private Optional<String> rawTarget(ReportSettings settings) {
        return Reporters.text(settings, FILE_KEY)
                .or(() -> Reporters.text(settings, ENVIRONMENT))
                .or(() -> Optional.ofNullable(environment.apply(ENVIRONMENT)).map(String::strip)
                        .filter(value -> !value.isEmpty()));
    }
}
