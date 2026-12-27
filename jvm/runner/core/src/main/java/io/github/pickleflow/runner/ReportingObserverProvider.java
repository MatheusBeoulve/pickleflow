package io.github.pickleflow.runner;

import io.avaje.spi.ServiceProvider;
import io.github.pickleflow.config.api.Configuration;
import io.github.pickleflow.injection.api.Lifetime;
import io.github.pickleflow.platform.api.EventListener;
import io.github.pickleflow.platform.interchange.InterchangeEvents;
import io.github.pickleflow.reporting.ConsoleListener;
import io.github.pickleflow.reporting.CucumberJsonListener;
import io.github.pickleflow.reporting.EventsListener;
import io.github.pickleflow.reporting.JUnitXmlListener;
import io.github.pickleflow.reporting.ResultsListener;
import io.github.pickleflow.reporting.TeamCityListener;
import io.github.pickleflow.reporting.api.RunListener;
import org.jspecify.annotations.Nullable;

import java.io.PrintStream;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.ServiceLoader;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * {@link ObserverProvider} writing a run's reports: the built-in ones and the {@link RunListener}s the class path
 * provides as services, those the run's configuration chooses, as {@link ReportingKeys} says which, each told of the
 * run's events as interchange events, one at a time.
 *
 * <p>The reports are chosen and opened with the configuration of the run's {@link Lifetime}, when it has one, and
 * closed with the run. A report of the class path's is made anew for each run.</p>
 */
@ServiceProvider(ObserverProvider.class)
public final class ReportingObserverProvider implements ObserverProvider {

    private final Function<String, @Nullable String> environment;
    private final Supplier<PrintStream> stdout;

    /** Creates a provider reading the process environment and writing to {@link System#out} as it is at a run's start. */
    public ReportingObserverProvider() {
        this(System::getenv, () -> System.out);
    }

    /**
     * @param environment the value of an environment variable, or {@code null} when it is not set
     * @param stdout      standard output, as it is when a run starts
     */
    ReportingObserverProvider(Function<String, @Nullable String> environment, Supplier<PrintStream> stdout) {
        this.environment = Objects.requireNonNull(environment, "environment");
        this.stdout = Objects.requireNonNull(stdout, "stdout");
    }

    @Override
    public List<Function<Lifetime, @Nullable EventListener>> observers(Configuration configuration, ClassLoader loader) {
        Objects.requireNonNull(configuration, "configuration");
        Objects.requireNonNull(loader, "loader");
        return List.of(lifetime -> {
            Configuration resolved = lifetime.findInstance(Configuration.class).orElse(configuration);
            List<RunReports.Report> reports = reports(resolved, loader);
            return reports.isEmpty() ? null : new RunReports(reports, maxContentBytes(resolved));
        });
    }

    /**
     * @return the most bytes published content may hold in the reports of a run with {@code configuration}
     * @throws IllegalArgumentException if it is set to a negative number
     */
    static long maxContentBytes(Configuration configuration) {
        long max = configuration.get(ReportingKeys.MAX_CONTENT_BYTES_KEY, Long.class)
                .orElse(InterchangeEvents.DEFAULT_MAX_CONTENT_BYTES);
        if (max < 0) {
            throw new IllegalArgumentException(ReportingKeys.MAX_CONTENT_BYTES_KEY + " cannot be negative: " + max);
        }
        return max;
    }

    /**
     * @return the reports a run with {@code configuration} writes, built-in ones first
     * @throws IllegalArgumentException if a setting saying whether a report is written is not a boolean
     * @throws IllegalStateException    if the results are written but no file is named for them
     */
    List<RunReports.Report> reports(Configuration configuration, ClassLoader loader) {
        Settings settings = new Settings(configuration, environment);
        List<RunReports.Report> reports = new ArrayList<>();
        if (settings.writes(ReportingKeys.CONSOLE, true)) {
            ReportOutput out = ReportOutput.stdout(stdout.get());
            reports.add(new RunReports.Report(ReportingKeys.CONSOLE, new ConsoleListener(out), out));
        }
        if (settings.writes(ReportingKeys.JUNIT_XML, settings.text(ReportingKeys.JUNIT_XML_OUTPUT_DIR_KEY).isPresent())) {
            Path directory = Path.of(settings.text(ReportingKeys.JUNIT_XML_OUTPUT_DIR_KEY)
                    .or(() -> settings.text(ReportingKeys.OUTPUT_DIR_KEY))
                    .orElse(ReportingKeys.JUNIT_XML_DEFAULT_OUTPUT_DIR));
            ReportOutput out = ReportOutput.document(directory.resolve(
                    settings.text(ReportingKeys.JUNIT_XML_FILE_NAME_KEY).orElse(ReportingKeys.JUNIT_XML_DEFAULT_FILE_NAME)));
            reports.add(new RunReports.Report(ReportingKeys.JUNIT_XML, new JUnitXmlListener(out), out));
        }
        Optional<String> results = settings.file(ReportingKeys.RESULTS_FILE_KEY, ReportingKeys.RESULTS_ENVIRONMENT);
        if (settings.writes(ReportingKeys.RESULTS, results.isPresent())) {
            Path file = Path.of(results.orElseThrow(() -> new IllegalStateException("no results file: set "
                    + ReportingKeys.RESULTS_FILE_KEY + " or " + ReportingKeys.RESULTS_ENVIRONMENT)))
                    .toAbsolutePath().normalize();
            ReportOutput out = ReportOutput.stream(file);
            reports.add(new RunReports.Report(ReportingKeys.RESULTS, new ResultsListener(out, file.toUri()), out));
        }
        Optional<String> events = settings.file(ReportingKeys.EVENTS_FILE_KEY, ReportingKeys.EVENTS_ENVIRONMENT);
        if (settings.writes(ReportingKeys.EVENTS, events.isPresent())) {
            Path file = events.filter(target -> !"-".equals(target)).map(Path::of)
                    .map(path -> path.toAbsolutePath().normalize()).orElse(null);
            ReportOutput out = file == null ? ReportOutput.stdout(stdout.get()) : ReportOutput.stream(file);
            reports.add(new RunReports.Report(ReportingKeys.EVENTS,
                    new EventsListener(out, file == null ? null : file.toUri()), out));
        }
        Optional<String> cucumberJson = settings.text(ReportingKeys.CUCUMBER_JSON_FILE_KEY);
        if (settings.writes(ReportingKeys.CUCUMBER_JSON, cucumberJson.isPresent())) {
            Path file = cucumberJson.map(Path::of).orElseGet(() -> Path.of(settings.text(ReportingKeys.OUTPUT_DIR_KEY)
                    .orElse(ReportingKeys.CUCUMBER_JSON_DEFAULT_OUTPUT_DIR))
                    .resolve(ReportingKeys.CUCUMBER_JSON_DEFAULT_FILE_NAME));
            ReportOutput out = ReportOutput.document(file);
            reports.add(new RunReports.Report(ReportingKeys.CUCUMBER_JSON,
                    new CucumberJsonListener(out, Path.of("").toAbsolutePath().toUri()), out));
        }
        if (settings.writes(ReportingKeys.TEAMCITY, false)) {
            ReportOutput out = ReportOutput.stdout(stdout.get());
            TeamCityListener.Detail detail = settings.detail(ReportingKeys.TEAMCITY_DETAIL_KEY);
            reports.add(new RunReports.Report(ReportingKeys.TEAMCITY, new TeamCityListener(out, detail), out));
        }
        ServiceLoader.load(RunListener.class, loader).stream()
                .filter(provider -> settings.writes(provider.type().getName(), true))
                .forEach(provider -> reports.add(new RunReports.Report(provider.type().getName(), provider.get(),
                        null)));
        return reports;
    }

    /** A run's settings, as its reports are chosen with them. */
    private record Settings(Configuration configuration, Function<String, @Nullable String> environment) {

        /** Whether the run writes report {@code id}, which it does by {@code fallback} when no setting says. */
        boolean writes(String id, boolean fallback) {
            Optional<Boolean> explicit = flag(ReportingKeys.enabledKey(id));
            if (explicit.isPresent()) {
                return explicit.get();
            }
            if (ids(ReportingKeys.DISABLED_KEY).contains(id)) {
                return false;
            }
            Set<String> only = ids(ReportingKeys.ENABLED_KEY);
            return only.isEmpty() ? fallback : only.contains(id);
        }

        /** The file {@code key} names, else the one the setting or environment variable {@code variable} does. */
        Optional<String> file(String key, String variable) {
            return text(key).or(() -> text(variable)).or(() -> Optional.ofNullable(environment.apply(variable))
                    .map(String::strip).filter(value -> !value.isEmpty()));
        }

        /** The value of {@code key}, stripped, unless it is not set or blank. */
        Optional<String> text(String key) {
            return configuration.get(key, String.class).map(String::strip).filter(value -> !value.isEmpty());
        }

        /**
         * @throws IllegalArgumentException if it is set to something else than true or false
         */
        Optional<Boolean> flag(String key) {
            return text(key).map(value -> switch (value.toLowerCase(Locale.ROOT)) {
                case "true", "yes", "on", "y", "1" -> Boolean.TRUE;
                case "false", "no", "off", "n", "0" -> Boolean.FALSE;
                default -> throw new IllegalArgumentException(key + " is true or false, not '" + value + "'");
            });
        }

        /**
         * How much of the tree {@code key} says TeamCity messages show, {@code scenarios} when it is not set.
         *
         * @throws IllegalArgumentException if it is set to something else than scenarios, steps or arounds
         */
        TeamCityListener.Detail detail(String key) {
            return text(key).map(value -> switch (value.toLowerCase(Locale.ROOT)) {
                case "scenarios" -> TeamCityListener.Detail.SCENARIOS;
                case "steps" -> TeamCityListener.Detail.STEPS;
                case "arounds" -> TeamCityListener.Detail.AROUNDS;
                default -> throw new IllegalArgumentException(
                        key + " is scenarios, steps or arounds, not '" + value + "'");
            }).orElse(TeamCityListener.Detail.SCENARIOS);
        }

        /** The comma-separated ids {@code key} holds, once or in several values. */
        Set<String> ids(String key) {
            Set<String> ids = new LinkedHashSet<>();
            List<String> values = configuration.getList(key, String.class);
            for (String value : values.isEmpty() ? text(key).stream().toList() : values) {
                for (String id : value.split(",", -1)) {
                    if (!id.isBlank()) {
                        ids.add(id.strip());
                    }
                }
            }
            return ids;
        }
    }
}
