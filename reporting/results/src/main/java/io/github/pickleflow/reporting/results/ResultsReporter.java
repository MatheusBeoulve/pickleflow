package io.github.pickleflow.reporting.results;

import io.avaje.spi.ServiceProvider;
import io.github.pickleflow.reporting.Reporters;
import io.github.pickleflow.reporting.api.ReportSession;
import io.github.pickleflow.reporting.api.ReportSettings;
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
    public int order() {
        return 0;
    }

    @Override
    public boolean enabled(ReportSettings settings) {
        return file(Objects.requireNonNull(settings, "settings")).isPresent();
    }

    @Override
    public ReportSession open(ReportSettings settings) {
        Objects.requireNonNull(settings, "settings");
        Path file = file(settings).orElseThrow(() -> new IllegalStateException("no results file: set " + FILE_KEY
                + " or " + ENVIRONMENT));
        return new ResultsSession(file);
    }

    private Optional<Path> file(ReportSettings settings) {
        return Reporters.text(settings, FILE_KEY)
                .or(() -> Reporters.text(settings, ENVIRONMENT))
                .or(() -> Optional.ofNullable(environment.apply(ENVIRONMENT)).map(String::strip)
                        .filter(value -> !value.isEmpty()))
                .map(Path::of);
    }
}
