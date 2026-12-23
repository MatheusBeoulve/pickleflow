package io.github.pickleflow.runner.core;

import io.github.pickleflow.config.api.Configuration;
import io.github.pickleflow.injection.api.Lifetime;
import io.github.pickleflow.interchange.events.RunEvent;
import io.github.pickleflow.platform.api.EventListener;
import io.github.pickleflow.reporting.api.ReportSession;
import io.github.pickleflow.reporting.api.ReportSettings;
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

    /** The ids of the reporters whose sessions were opened, in order. */
    private static final List<String> OPENED = new CopyOnWriteArrayList<>();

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
        assertThat(provider.order()).isEqualTo(0);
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
                    "pickleflow.reporting.first.enabled", "true",
                    "pickleflow.reporting.second.enabled", "false",
                    "pickleflow.reporting.optin.enabled", "true")), loader), lifetime);
            assertThat(explicitIds).containsExactly("first", "optin");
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
            OPENED.clear();
            assertThat(observers.get(0).apply(new EmptyLifetime())).isNotNull();
            assertThat(OPENED).containsExactly("first");
            assertThatThrownBy(() -> observers.get(1).apply(new EmptyLifetime()))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessage("boom-runtime");
        }
    }

    private static List<String> openedIds(List<Function<Lifetime, EventListener>> factories, Lifetime lifetime) {
        OPENED.clear();
        for (Function<Lifetime, EventListener> factory : factories) {
            assertThat(factory.apply(lifetime)).isNotNull();
        }
        return List.copyOf(OPENED);
    }

    private static Configuration config(Map<String, String> values) {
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

    private static ReportSession recording(String id) {
        OPENED.add(id);
        return new ReportSession() {
            @Override
            public void on(RunEvent event) {
            }

            @Override
            public void close() {
            }
        };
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
        public boolean enabled(ReportSettings settings) {
            return true;
        }

        @Override
        public ReportSession open(ReportSettings settings) {
            return recording(id());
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
        public boolean enabled(ReportSettings settings) {
            return true;
        }

        @Override
        public ReportSession open(ReportSettings settings) {
            return recording(id());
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
        public boolean enabled(ReportSettings settings) {
            return false;
        }

        @Override
        public ReportSession open(ReportSettings settings) {
            return recording(id());
        }
    }

    /** Reporter failing on open with a RuntimeException. */
    public static final class RuntimeFailingReporter implements Reporter {
        @Override
        public String id() {
            return "runtime-fail";
        }

        @Override
        public int order() {
            return 0;
        }

        @Override
        public boolean enabled(ReportSettings settings) {
            return true;
        }

        @Override
        public ReportSession open(ReportSettings settings) {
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
