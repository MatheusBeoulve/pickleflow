package io.github.pickleflow.reporting.events;

import io.avaje.spi.ServiceProvider;
import io.github.pickleflow.config.api.Configuration;
import io.github.pickleflow.injection.api.Lifetime;
import io.github.pickleflow.reporting.api.ReportSession;
import io.github.pickleflow.reporting.api.ReportSessions;
import io.github.pickleflow.reporting.api.Reporter;
import org.jspecify.annotations.Nullable;

import java.io.PrintStream;
import java.nio.file.Path;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;

/**
 * Opt-in {@link Reporter} streaming every PickleFlow lifecycle event ({@code started}, {@code finished},
 * {@code completed}) as compact newline-delimited JSON (NDJSON) for VS Code, editors, and external tools.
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
    public boolean enabled(Configuration configuration) {
        return rawTarget(Objects.requireNonNull(configuration, "configuration")).isPresent();
    }

    @Override
    public ReportSession open(Lifetime lifetime) {
        Objects.requireNonNull(lifetime, "lifetime");
        Optional<Path> target = file(ReportSessions.configurationOf(lifetime).orElse(null));
        return target
                .<ReportSession>map(EventsSession::new)
                .orElseGet(() -> ReportSessions.sequential(new EventsSession(out)));
    }

    private Optional<Path> file(@Nullable Configuration configuration) {
        return rawTarget(configuration)
                .filter(value -> !"-".equals(value))
                .map(Path::of);
    }

    private Optional<String> rawTarget(@Nullable Configuration configuration) {
        Optional<String> configured = Optional.ofNullable(configuration)
                .flatMap(config -> config.get(FILE_KEY, String.class))
                .map(String::strip)
                .filter(value -> !value.isEmpty());
        if (configured.isPresent()) {
            return configured;
        }
        Optional<String> envKeyConfigured = Optional.ofNullable(configuration)
                .flatMap(config -> config.get(ENVIRONMENT, String.class))
                .map(String::strip)
                .filter(value -> !value.isEmpty());
        if (envKeyConfigured.isPresent()) {
            return envKeyConfigured;
        }
        String envValue = environment.apply(ENVIRONMENT);
        if (envValue == null) {
            return Optional.empty();
        }
        String stripped = envValue.strip();
        return stripped.isEmpty() ? Optional.empty() : Optional.of(stripped);
    }
}
