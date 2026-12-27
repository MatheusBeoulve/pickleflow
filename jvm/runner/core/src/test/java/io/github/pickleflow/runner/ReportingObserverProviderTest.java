package io.github.pickleflow.runner;

import io.github.pickleflow.config.api.Configuration;
import io.github.pickleflow.gherkin.model.Location;
import io.github.pickleflow.injection.api.Lifetime;
import io.github.pickleflow.interchange.events.RunEvent;
import io.github.pickleflow.platform.api.Completed;
import io.github.pickleflow.platform.api.Container;
import io.github.pickleflow.platform.api.Descriptor;
import io.github.pickleflow.platform.api.EventListener;
import io.github.pickleflow.platform.api.Leaf;
import io.github.pickleflow.platform.api.OnChildFailure;
import io.github.pickleflow.platform.api.Result;
import io.github.pickleflow.platform.api.Started;
import io.github.pickleflow.platform.api.Status;
import io.github.pickleflow.reporting.api.RunListener;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.ServiceLoader;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ReportingObserverProviderTest {

    /** What the class path's test reports were told of, each instance's own list. */
    private static final List<List<RunEvent>> TOLD = new CopyOnWriteArrayList<>();

    private final ByteArrayOutputStream stdout = new ByteArrayOutputStream();
    private final Map<String, String> environment = new HashMap<>();
    private final ReportingObserverProvider provider = new ReportingObserverProvider(environment::get,
            () -> new PrintStream(stdout, true, StandardCharsets.UTF_8));
    private final ClassLoader loader = ReportingObserverProviderTest.class.getClassLoader();

    @Test
    void isTheRunnersObserverProvider() {
        assertThat(ServiceLoader.load(ObserverProvider.class).stream().map(ServiceLoader.Provider::type))
                .contains(ReportingObserverProvider.class);
    }

    @Test
    void capsPublishedContentAtTenMebibytesUnlessSetAndNeverBelowNothing() {
        assertThat(ReportingObserverProvider.maxContentBytes(config(Map.of()))).isEqualTo(10L * 1024 * 1024);
        assertThat(ReportingObserverProvider.maxContentBytes(longs(Map.of(ReportingKeys.MAX_CONTENT_BYTES_KEY, 512L))))
                .isEqualTo(512);
        assertThatThrownBy(() -> ReportingObserverProvider.maxContentBytes(
                longs(Map.of(ReportingKeys.MAX_CONTENT_BYTES_KEY, -1L))))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining(ReportingKeys.MAX_CONTENT_BYTES_KEY);
    }

    @Test
    void writesOnlyTheConsoleSummaryByDefault() {
        assertThat(ids(Map.of())).containsExactly(ReportingKeys.CONSOLE);
    }

    @Test
    void writesJUnitXmlWhenItsDirectoryIsNamedOrItIsTurnedOn(@TempDir Path dir) throws Exception {
        assertThat(ids(Map.of(ReportingKeys.JUNIT_XML_OUTPUT_DIR_KEY, dir.toString())))
                .containsExactly(ReportingKeys.CONSOLE, ReportingKeys.JUNIT_XML);
        assertThat(ids(Map.of(ReportingKeys.OUTPUT_DIR_KEY, dir.toString()))).as("the shared directory alone")
                .containsExactly(ReportingKeys.CONSOLE);

        run(Map.of(ReportingKeys.enabledKey(ReportingKeys.JUNIT_XML), "true", ReportingKeys.OUTPUT_DIR_KEY,
                dir.resolve("shared").toString(), ReportingKeys.JUNIT_XML_FILE_NAME_KEY, "custom.xml"));
        assertThat(dir.resolve("shared/custom.xml")).content().contains("<testsuite name=\"Cart\"");
        assertThat(dir.resolve("shared/" + ReportingKeys.JUNIT_XML_DEFAULT_FILE_NAME)).doesNotExist();

        run(Map.of(ReportingKeys.JUNIT_XML_OUTPUT_DIR_KEY, dir.resolve("own").toString(),
                ReportingKeys.OUTPUT_DIR_KEY, dir.resolve("shared").toString()));
        assertThat(dir.resolve("own/" + ReportingKeys.JUNIT_XML_DEFAULT_FILE_NAME)).exists();
        try (var files = Files.list(dir.resolve("own"))) {
            assertThat(files).as("no file left half written").hasSize(1);
        }
    }

    @Test
    void writesCucumberJsonWhenItsFileIsNamedOrItIsTurnedOn(@TempDir Path dir) throws Exception {
        assertThat(ids(Map.of(ReportingKeys.CUCUMBER_JSON_FILE_KEY, dir.resolve("c.json").toString())))
                .containsExactly(ReportingKeys.CONSOLE, ReportingKeys.CUCUMBER_JSON);

        run(Map.of(ReportingKeys.CUCUMBER_JSON_FILE_KEY, dir.resolve("named/c.json").toString()));
        assertThat(dir.resolve("named/c.json")).content().contains("\"name\":\"Cart\"");

        run(Map.of(ReportingKeys.enabledKey(ReportingKeys.CUCUMBER_JSON), "true", ReportingKeys.OUTPUT_DIR_KEY,
                dir.resolve("shared").toString()));
        assertThat(dir.resolve("shared/" + ReportingKeys.CUCUMBER_JSON_DEFAULT_FILE_NAME)).exists();
    }

    @Test
    void writesTheResultsToTheFileASettingOrTheEnvironmentNames(@TempDir Path dir) throws Exception {
        assertThat(ids(Map.of(ReportingKeys.RESULTS_FILE_KEY, "r.ndjson"))).contains(ReportingKeys.RESULTS);
        assertThat(ids(Map.of(ReportingKeys.RESULTS_ENVIRONMENT, "r.ndjson"))).contains(ReportingKeys.RESULTS);
        assertThat(ids(Map.of(ReportingKeys.RESULTS_FILE_KEY, "  "))).doesNotContain(ReportingKeys.RESULTS);

        Path file = dir.resolve("from-env/results.ndjson");
        environment.put(ReportingKeys.RESULTS_ENVIRONMENT, file.toString());
        assertThat(ids(Map.of())).contains(ReportingKeys.RESULTS);
        run(Map.of(ReportingKeys.enabledKey(ReportingKeys.CONSOLE), "false"));
        assertThat(Files.readAllLines(file)).hasSize(3).first().asString().contains("\"event\":\"started\"");
        assertThat(stdout.toString(StandardCharsets.UTF_8)).isEmpty();

        environment.clear();
        assertThatThrownBy(() -> ids(Map.of(ReportingKeys.enabledKey(ReportingKeys.RESULTS), "on")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("no results file: set pickleflow.reporting.results.file or PICKLEFLOW_RESULTS");
    }

    @Test
    void writesTheEventsToTheFileNamedElseToStandardOutput(@TempDir Path dir) throws Exception {
        assertThat(ids(Map.of())).doesNotContain(ReportingKeys.EVENTS);
        Path file = dir.resolve("events.ndjson");
        run(Map.of(ReportingKeys.EVENTS_FILE_KEY, file.toString(), ReportingKeys.DISABLED_KEY, "console"));
        assertThat(Files.readAllLines(file)).hasSize(7).first().asString().contains("\"event\":\"plan\"");
        assertThat(stdout.toString(StandardCharsets.UTF_8)).isEmpty();

        run(Map.of(ReportingKeys.EVENTS_FILE_KEY, "-", ReportingKeys.DISABLED_KEY, "console"));
        assertThat(stdout.toString(StandardCharsets.UTF_8).lines()).hasSize(7);

        stdout.reset();
        run(Map.of(ReportingKeys.enabledKey(ReportingKeys.EVENTS), "yes", ReportingKeys.DISABLED_KEY, "console"));
        assertThat(stdout.toString(StandardCharsets.UTF_8).lines()).as("on, and no file named").hasSize(7);

        environment.put(ReportingKeys.EVENTS_ENVIRONMENT, "  ");
        assertThat(ids(Map.of(ReportingKeys.EVENTS_FILE_KEY, " "))).as("blank").doesNotContain(ReportingKeys.EVENTS);
        environment.put(ReportingKeys.EVENTS_ENVIRONMENT, file.toString());
        assertThat(ids(Map.of(ReportingKeys.EVENTS_FILE_KEY, " "))).as("blank setting, the environment's file")
                .contains(ReportingKeys.EVENTS);
    }

    @Test
    void writesTeamCityMessagesWhenTurnedOnAsTestsOrAsTheTree() throws Exception {
        assertThat(ids(Map.of())).doesNotContain(ReportingKeys.TEAMCITY);
        run(Map.of(ReportingKeys.ENABLED_KEY, "teamcity"));
        assertThat(stdout.toString(StandardCharsets.UTF_8)).contains("##teamcity[testStarted nodeId='cart.feature:3'")
                .doesNotContain("metainfo=").doesNotContain("PickleFlow Run:");

        stdout.reset();
        run(Map.of(ReportingKeys.ENABLED_KEY, "teamcity", ReportingKeys.TEAMCITY_DETAIL_KEY, "Steps"));
        assertThat(stdout.toString(StandardCharsets.UTF_8)).contains("metainfo='scenario'");

        stdout.reset();
        run(Map.of(ReportingKeys.ENABLED_KEY, "teamcity", ReportingKeys.TEAMCITY_DETAIL_KEY, "arounds"));
        assertThat(stdout.toString(StandardCharsets.UTF_8)).contains("metainfo='scenario'");

        assertThatThrownBy(() -> run(Map.of(ReportingKeys.ENABLED_KEY, "teamcity",
                ReportingKeys.TEAMCITY_DETAIL_KEY, "true")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("pickleflow.reporting.teamcity.detail is scenarios, steps or arounds, not 'true'");
    }

    @Test
    void choosesByEachReportsSettingThenTheDisabledThenTheEnabledOnes() {
        assertThat(ids(Map.of(ReportingKeys.ENABLED_KEY, " teamcity , , junit-xml"))).as("only those named")
                .containsExactly(ReportingKeys.JUNIT_XML, ReportingKeys.TEAMCITY);
        assertThat(ids(Map.of(ReportingKeys.ENABLED_KEY, "console,teamcity", ReportingKeys.DISABLED_KEY, "teamcity")))
                .containsExactly(ReportingKeys.CONSOLE);
        assertThat(ids(Map.of(ReportingKeys.DISABLED_KEY, "console", ReportingKeys.enabledKey("console"), "Y",
                ReportingKeys.enabledKey("teamcity"), "1"))).as("each report's own setting first")
                .containsExactly(ReportingKeys.CONSOLE, ReportingKeys.TEAMCITY);
        assertThat(ids(Map.of(ReportingKeys.enabledKey("console"), "off"))).isEmpty();
        assertThatThrownBy(() -> ids(Map.of(ReportingKeys.enabledKey("console"), "maybe")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("pickleflow.reporting.console.enabled is true or false, not 'maybe'");

        Configuration listed = new Configuration() {
            @Override
            public <T> Optional<T> get(String key, Class<T> type) {
                return Optional.empty();
            }

            @Override
            public <T> List<T> getList(String key, Class<T> type) {
                return ReportingKeys.ENABLED_KEY.equals(key) ? List.of(type.cast(" teamcity , "),
                        type.cast("console")) : List.of();
            }
        };
        assertThat(provider.reports(listed, loader)).extracting(RunReports.Report::id)
                .containsExactly(ReportingKeys.CONSOLE, ReportingKeys.TEAMCITY);
    }

    @Test
    void choosesWithTheConfigurationOfTheRunsLifetime() {
        EventListener observer = provider.observers(config(Map.of()), loader).getFirst()
                .apply(new ConfiguredLifetime(config(Map.of(ReportingKeys.enabledKey("console"), "false"))));
        assertThat(observer).as("nothing to write").isNull();
    }

    @Test
    void writesTheClassPathsReportsMadeAnewForEachRunUnlessTheSettingsSayNot(@TempDir Path dir) throws Exception {
        Path services = Files.createDirectories(dir.resolve("META-INF/services"));
        Files.writeString(services.resolve(RunListener.class.getName()), Telling.class.getName() + "\n");
        try (URLClassLoader withReports = new URLClassLoader(new URL[] {dir.toUri().toURL()}, loader)) {
            TOLD.clear();
            assertThat(provider.reports(config(Map.of()), withReports)).extracting(RunReports.Report::id)
                    .containsExactly(ReportingKeys.CONSOLE, Telling.class.getName());
            TOLD.clear();
            run(Map.of(), withReports);
            run(Map.of(), withReports);
            assertThat(TOLD).as("one instance a run").hasSize(2)
                    .allSatisfy(told -> assertThat(told).hasSize(7));
            assertThat(provider.reports(config(Map.of(ReportingKeys.DISABLED_KEY, Telling.class.getName())),
                    withReports)).extracting(RunReports.Report::id).containsExactly(ReportingKeys.CONSOLE);
        }
    }

    /** A report of the class path's, recording what it is told. */
    public static final class Telling implements RunListener {

        private final List<RunEvent> told = new CopyOnWriteArrayList<>();

        /** Made by {@link ServiceLoader}. */
        public Telling() {
            TOLD.add(told);
        }

        @Override
        public void on(RunEvent event) {
            told.add(event);
        }

        @Override
        public void close() {
        }
    }

    private List<String> ids(Map<String, String> settings) {
        return provider.reports(config(settings), loader).stream().map(RunReports.Report::id).toList();
    }

    private void run(Map<String, String> settings) throws Exception {
        run(settings, loader);
    }

    /** Tells the reports of a run with {@code settings} of a run of one feature of one passing scenario. */
    private void run(Map<String, String> settings, ClassLoader reports) throws Exception {
        Leaf scenario = new Leaf(new Descriptor("cart.feature:3", Descriptor.Kind.SCENARIO, "Paying", "Scenario",
                null, new Location(3, 3), List.of()), List.of(), List.of(), List.of(), lifetime -> { });
        Container feature = new Container(new Descriptor("cart.feature:1", Descriptor.Kind.FEATURE, "Cart",
                "Feature", null, new Location(1, 1), List.of()), 0, OnChildFailure.CONTINUE, List.of(), List.of(),
                List.of(), List.of(scenario));
        Container run = new Container(new Descriptor("run", Descriptor.Kind.RUN, "PickleFlow", null, null,
                Location.UNKNOWN, List.of()), 0, OnChildFailure.CONTINUE, List.of(), List.of(), List.of(),
                List.of(feature));
        Instant now = Instant.parse("2026-12-24T10:00:00Z");
        Result passed = new Result(Status.PASSED, null, Duration.ofMillis(1));
        EventListener observer = provider.observers(config(settings), reports).getFirst()
                .apply(new ConfiguredLifetime(null));
        assertThat(observer).isInstanceOf(AutoCloseable.class);
        observer.on(new Started(run, now));
        observer.on(new Started(feature, now));
        observer.on(new Started(scenario, now));
        observer.on(new Completed(scenario, passed, now));
        observer.on(new Completed(feature, passed, now));
        observer.on(new Completed(run, passed, now));
        ((AutoCloseable) observer).close();
    }

    private static Configuration longs(Map<String, Long> values) {
        return new Configuration() {
            @Override
            public <T> Optional<T> get(String key, Class<T> type) {
                return Optional.ofNullable(values.get(key)).map(type::cast);
            }

            @Override
            public <T> List<T> getList(String key, Class<T> type) {
                return List.of();
            }
        };
    }

    private static Configuration config(Map<String, String> values) {
        return new Configuration() {
            @Override
            public <T> Optional<T> get(String key, Class<T> type) {
                return Optional.ofNullable(values.get(key)).map(type::cast);
            }

            @Override
            public <T> List<T> getList(String key, Class<T> type) {
                return List.of();
            }
        };
    }

    /** A run's lifetime holding only its configuration, if any. */
    private record ConfiguredLifetime(@Nullable Configuration configuration) implements Lifetime {

        @Override
        public <T> T getInstance(Class<T> type) {
            return findInstance(type).orElseThrow(() -> new NoSuchElementException(type.getName()));
        }

        @Override
        public <T> Optional<T> findInstance(Class<T> type) {
            return type == Configuration.class ? Optional.ofNullable(configuration).map(type::cast) : Optional.empty();
        }

        @Override
        public <T> void addInstance(Class<T> type, T instance) {
            throw new UnsupportedOperationException();
        }

        @Override
        public void onClose(AutoCloseable resource) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Lifetime open(String scope) {
            throw new UnsupportedOperationException();
        }

        @Override
        public void close() {
        }
    }
}
