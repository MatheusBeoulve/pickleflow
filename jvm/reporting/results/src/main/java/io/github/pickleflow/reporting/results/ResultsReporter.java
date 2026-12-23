package io.github.pickleflow.reporting.results;

import io.avaje.spi.ServiceProvider;
import io.github.pickleflow.config.api.Configuration;
import io.github.pickleflow.injection.api.Lifetime;
import io.github.pickleflow.reporting.api.ReportSession;
import io.github.pickleflow.reporting.api.ReportSessions;
import io.github.pickleflow.reporting.api.Reporter;
import org.jspecify.annotations.Nullable;

import java.nio.file.Path;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;

/**
 * {@link Reporter} writing a run's results as newline-delimited JSON in the interchange format, a line as each
 * scenario completes, for tools in any language to read.
 *
 * <p>Enabled when {@code pickleflow.reporting.results.file} names the file to write, or else the
 * {@value #ENVIRONMENT} environment variable does, as a tool running the tests sets it.</p>
 */
@ServiceProvider(Reporter.class)
public final class ResultsReporter implements Reporter {

    /** Configuration key naming the file to write. */
    public static final String FILE_KEY = "pickleflow.reporting.results.file";

    /** The environment variable naming the file to write, for any runner of any language. */
    public static final String ENVIRONMENT = "PICKLEFLOW_RESULTS";

    private final Function<String, @Nullable String> environment;

    /** Creates a reporter reading the process environment. */
    public ResultsReporter() {
        this(System::getenv);
    }

    /**
     * Creates a reporter reading {@code environment} for the variables it reads.
     *
     * @param environment the value of a variable, or {@code null} when it is not set
     */
    public ResultsReporter(Function<String, @Nullable String> environment) {
        this.environment = Objects.requireNonNull(environment, "environment");
    }

    @Override
    public String id() {
        return "results";
    }

    @Override
    public boolean enabled(Configuration configuration) {
        return file(Objects.requireNonNull(configuration, "configuration")).isPresent();
    }

    @Override
    public ReportSession open(Lifetime lifetime) {
        Objects.requireNonNull(lifetime, "lifetime");
        Path file = file(ReportSessions.configurationOf(lifetime).orElse(null))
                .orElseThrow(() -> new IllegalStateException("no results file: set " + FILE_KEY + " or "
                        + ENVIRONMENT));
        return new ResultsSession(file);
    }

    private Optional<Path> file(@Nullable Configuration configuration) {
        Optional<String> configured = Optional.ofNullable(configuration)
                .flatMap(config -> config.get(FILE_KEY, String.class))
                .map(String::strip).filter(value -> !value.isEmpty());
        if (configured.isPresent()) {
            return configured.map(Path::of);
        }
        Optional<String> envKeyConfigured = Optional.ofNullable(configuration)
                .flatMap(config -> config.get(ENVIRONMENT, String.class))
                .map(String::strip).filter(value -> !value.isEmpty());
        if (envKeyConfigured.isPresent()) {
            return envKeyConfigured.map(Path::of);
        }
        return Optional.ofNullable(environment.apply(ENVIRONMENT)).map(String::strip).filter(value -> !value.isEmpty())
                .map(Path::of);
    }
}
