package io.github.pickleflow.runner.core;

import io.avaje.spi.ServiceProvider;
import io.github.pickleflow.config.api.Configuration;
import io.github.pickleflow.injection.api.Lifetime;
import io.github.pickleflow.platform.api.EventListener;
import io.github.pickleflow.reporting.api.Reporter;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.ServiceLoader;
import java.util.Set;
import java.util.function.Function;

/**
 * {@link ObserverProvider} bridging {@link ServiceLoader}-discovered {@link Reporter} implementations into
 * PickleFlow's runtime observer pipeline.
 *
 * <p>Reporter activation follows this precedence:</p>
 * <ol>
 *     <li>{@code pickleflow.reporting.<id>.enabled}</li>
 *     <li>{@code pickleflow.reporting.disabled} (comma-separated reporter ids)</li>
 *     <li>{@code pickleflow.reporting.enabled} (comma-separated allowlist when non-empty)</li>
 *     <li>{@link Reporter#enabled(Configuration)}</li>
 * </ol>
 */
@ServiceProvider(ObserverProvider.class)
public final class ReportingObserverProvider implements ObserverProvider {

    /** Creates a new reporting observer provider for {@link ServiceLoader}. */
    public ReportingObserverProvider() {
    }

    @Override
    public List<Function<Lifetime, @Nullable EventListener>> observers(Configuration configuration, ClassLoader loader) {
        Objects.requireNonNull(configuration, "configuration");
        Objects.requireNonNull(loader, "loader");

        Set<String> allowlist = readIdSet(configuration, Reporter.ENABLED_KEY);
        Set<String> denylist = readIdSet(configuration, Reporter.DISABLED_KEY);

        List<Reporter> reporters = ServiceLoader.load(Reporter.class, loader).stream()
                .map(ServiceLoader.Provider::get)
                .sorted(Comparator.comparingInt(Reporter::order))
                .toList();

        List<Function<Lifetime, @Nullable EventListener>> factories = new ArrayList<>();
        for (Reporter reporter : reporters) {
            if (isEnabled(reporter, configuration, allowlist, denylist)) {
                factories.add(lifetime -> openReporter(reporter, lifetime));
            }
        }
        return List.copyOf(factories);
    }

    static boolean isEnabled(Reporter reporter,
                             Configuration configuration,
                             Set<String> allowlist,
                             Set<String> denylist) {
        String id = reporter.id();
        Optional<Boolean> explicit = configuration.get(Reporter.REPORTER_KEY_PREFIX + id + ".enabled", Boolean.class);
        if (explicit.isPresent()) {
            return explicit.get();
        }
        if (denylist.contains(id)) {
            return false;
        }
        if (!allowlist.isEmpty()) {
            return allowlist.contains(id);
        }
        return reporter.enabled(configuration);
    }

    private static Set<String> readIdSet(Configuration configuration, String key) {
        Set<String> ids = new LinkedHashSet<>();
        for (String item : configuration.getList(key, String.class)) {
            addCommaSeparated(item, ids);
        }
        if (ids.isEmpty()) {
            configuration.get(key, String.class).ifPresent(raw -> addCommaSeparated(raw, ids));
        }
        return ids;
    }

    private static void addCommaSeparated(String raw, Set<String> target) {
        for (String part : raw.split(",", -1)) {
            String trimmed = part.trim();
            if (!trimmed.isEmpty()) {
                target.add(trimmed);
            }
        }
    }

    private static EventListener openReporter(Reporter reporter, Lifetime lifetime) {
        try {
            return reporter.open(lifetime);
        } catch (RuntimeException | Error e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException("Failed opening reporter '" + reporter.id() + "'", e);
        }
    }
}
