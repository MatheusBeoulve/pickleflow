package io.github.pickleflow.runner.core;

import io.github.pickleflow.config.api.Configuration;
import io.github.pickleflow.injection.api.Lifetime;
import io.github.pickleflow.platform.api.Event;
import io.github.pickleflow.platform.api.EventListener;
import io.github.pickleflow.reporting.api.ReportSession;
import io.github.pickleflow.reporting.api.Reporter;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.ServiceLoader;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Function;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ReportingObserverProviderTest {

    @Test
    void serviceLoaderProvidesObserverProvider() {
        List<ObserverProvider> providers = ServiceLoader.load(ObserverProvider.class).stream()
                .map(ServiceLoader.Provider::get)
                .toList();

        assertThat(providers).anyMatch(ReportingObserverProvider.class::isInstance);
    }

    @Test
    void discoversOrdersAndFiltersReportersByPrecedence(@TempDir Path tempDir) throws Exception {
        Path services = tempDir.resolve("META-INF/services");
        Files.createDirectories(services);
        Files.writeString(services.resolve(Reporter.class.getName()),
                SecondReporter.class.getName() + "\n"
                        + FirstReporter.class.getName() + "\n"
                        + DisabledByDefaultReporter.class.getName() + "\n");

        ReportingObserverProvider provider = new ReportingObserverProvider();
        Lifetime lifetime = new EmptyLifetime();

        try (URLClassLoader loader = new URLClassLoader(
                new URL[]{tempDir.toUri().toURL()}, ReportingObserverProviderTest.class.getClassLoader())) {

            // Default: FirstReporter & SecondReporter enabled; DisabledByDefaultReporter disabled
            List<String> defaultIds = openedIds(provider.observers(config(Map.of()), loader), lifetime);
            assertThat(defaultIds).containsExactly("first", "second");

            // Allowlist enables only named reporters; per-id overrides take highest precedence
            List<String> allowlistIds = openedIds(provider.observers(
                    config(Map.of(Reporter.ENABLED_KEY, "optin,second")), loader), lifetime);
            assertThat(allowlistIds).containsExactly("second", "optin");

            // Denylist excludes named reporter even if allowlisted
            List<String> denylistIds = openedIds(provider.observers(config(Map.of(
                    Reporter.ENABLED_KEY, "first,second",
                    Reporter.DISABLED_KEY, "second")), loader), lifetime);
            assertThat(denylistIds).containsExactly("first");

            // Per-reporter flag overrides both allowlist and denylist
            List<String> explicitIds = openedIds(provider.observers(config(Map.of(
                    Reporter.DISABLED_KEY, "first",
                    "pickleflow.reporting.first.enabled", true,
                    "pickleflow.reporting.second.enabled", false,
                    "pickleflow.reporting.optin.enabled", true)), loader), lifetime);
            assertThat(explicitIds).containsExactly("first", "optin");
        }
    }

    @Test
    void wrapsCheckedExceptionsFromOpen(@TempDir Path tempDir) throws Exception {
        Path services = tempDir.resolve("META-INF/services");
        Files.createDirectories(services);
        Files.writeString(services.resolve(Reporter.class.getName()), FailingOpenReporter.class.getName() + "\n");

        ReportingObserverProvider provider = new ReportingObserverProvider();
        assertThat(provider.order()).isEqualTo(0);
        try (URLClassLoader loader = new URLClassLoader(
                new URL[]{tempDir.toUri().toURL()}, ReportingObserverProviderTest.class.getClassLoader())) {
            List<Function<Lifetime, EventListener>> observers = provider.observers(config(Map.of()), loader);
            assertThat(observers).hasSize(1);
            assertThatThrownBy(() -> observers.get(0).apply(new EmptyLifetime()))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("failing");
        }
    }

    @Test
    void supportsListPropertiesWithCommasAndRethrowsRuntimeExceptions(@TempDir Path tempDir) throws Exception {
        Path services = tempDir.resolve("META-INF/services");
        Files.createDirectories(services);
        Files.writeString(services.resolve(Reporter.class.getName()),
                FirstReporter.class.getName() + "\n" + RuntimeFailingReporter.class.getName() + "\n");

        Configuration listConfig = new Configuration() {
            @Override
            public <T> Optional<T> get(String key, Class<T> clazz) {
                return Optional.empty();
            }

            @Override
            public <T> List<T> getList(String key, Class<T> elementType) {
                if (Reporter.ENABLED_KEY.equals(key) && elementType == String.class) {
                    return List.of(elementType.cast(" first , , "), elementType.cast("runtime-fail"));
                }
                return List.of();
            }
        };

        ReportingObserverProvider provider = new ReportingObserverProvider();
        try (URLClassLoader loader = new URLClassLoader(
                new URL[]{tempDir.toUri().toURL()}, ReportingObserverProviderTest.class.getClassLoader())) {
            List<Function<Lifetime, EventListener>> observers = provider.observers(listConfig, loader);
            assertThat(observers).hasSize(2);
            assertThat(((RecordingSession) observers.get(0).apply(new EmptyLifetime())).id).isEqualTo("first");
            assertThatThrownBy(() -> observers.get(1).apply(new EmptyLifetime()))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessage("boom-runtime");
        }
    }

    private static List<String> openedIds(List<Function<Lifetime, EventListener>> factories, Lifetime lifetime) {
        List<String> ids = new CopyOnWriteArrayList<>();
        for (Function<Lifetime, EventListener> factory : factories) {
            RecordingSession session = (RecordingSession) factory.apply(lifetime);
            ids.add(session.id);
        }
        return ids;
    }

    private static Configuration config(Map<String, Object> values) {
        return new Configuration() {
            @Override
            public <T> Optional<T> get(String key, Class<T> clazz) {
                return Optional.ofNullable(values.get(key)).map(clazz::cast);
            }

            @Override
            public <T> List<T> getList(String key, Class<T> elementType) {
                return List.of();
            }
        };
    }

    private record RecordingSession(String id) implements ReportSession {
        @Override
        public void on(Event event) {
        }
    }

    /** First ordered reporter. */
    public static final class FirstReporter implements Reporter {
        @Override
        public String id() {
            return "first";
        }

        @Override
        public int order() {
            return -5;
        }

        @Override
        public ReportSession open(Lifetime lifetime) {
            return new RecordingSession(id());
        }
    }

    /** Second ordered reporter. */
    public static final class SecondReporter implements Reporter {
        @Override
        public String id() {
            return "second";
        }

        @Override
        public int order() {
            return 5;
        }

        @Override
        public ReportSession open(Lifetime lifetime) {
            return new RecordingSession(id());
        }
    }

    /** Reporter disabled by default. */
    public static final class DisabledByDefaultReporter implements Reporter {
        @Override
        public String id() {
            return "optin";
        }

        @Override
        public int order() {
            return 10;
        }

        @Override
        public boolean enabled(Configuration configuration) {
            return false;
        }

        @Override
        public ReportSession open(Lifetime lifetime) {
            return new RecordingSession(id());
        }
    }

    /** Reporter failing on open. */
    public static final class FailingOpenReporter implements Reporter {
        @Override
        public String id() {
            return "failing";
        }

        @Override
        public ReportSession open(Lifetime lifetime) throws Exception {
            throw new Exception("cannot open");
        }
    }

    /** Reporter failing on open with a RuntimeException. */
    public static final class RuntimeFailingReporter implements Reporter {
        @Override
        public String id() {
            return "runtime-fail";
        }

        @Override
        public ReportSession open(Lifetime lifetime) {
            throw new IllegalArgumentException("boom-runtime");
        }
    }

    private static final class EmptyLifetime implements Lifetime {
        @Override
        public <T> T getInstance(Class<T> type) {
            throw new NoSuchElementException(type.getName());
        }

        @Override
        public <T> void addInstance(Class<T> type, T instance) {
        }

        @Override
        public void onClose(AutoCloseable resource) {}

        @Override
        public <T> Optional<T> findInstance(Class<T> type) {
            try {
                return Optional.of(getInstance(type));
            } catch (NoSuchElementException e) {
                return Optional.empty();
            }
        }

        @Override
        public Lifetime open(String scope) {
            return this;
        }

        @Override
        public void close() {
        }
    }
}
