package io.github.pickleflow.reporting;

import io.github.pickleflow.interchange.events.Failure;
import io.github.pickleflow.reporting.api.ReportSettings;
import io.github.pickleflow.reporting.api.Reporter;
import org.jspecify.annotations.Nullable;

import java.net.URI;
import java.net.URISyntaxException;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.ServiceLoader;
import java.util.Set;

/**
 * Which reporters a run writes, and reading the settings they are written with.
 *
 * @since 0.1.0
 */
public final class Reporters {

    private Reporters() {
    }

    /**
     * @param loader where to look for {@link Reporter}s
     * @param settings the run's settings
     * @return the reporters the run writes, in {@linkplain Reporter#order() order}, as {@link Reporter} says which
     */
    public static List<Reporter> enabled(ClassLoader loader, ReportSettings settings) {
        Objects.requireNonNull(loader, "loader");
        Objects.requireNonNull(settings, "settings");
        return ServiceLoader.load(Reporter.class, loader).stream()
                .map(ServiceLoader.Provider::get)
                .sorted(Comparator.comparingInt(Reporter::order))
                .filter(reporter -> enabled(reporter, settings))
                .toList();
    }

    /**
     * @param reporter a reporter
     * @param settings the run's settings
     * @return whether the run writes it, as {@link Reporter} says
     * @throws IllegalArgumentException if its {@code enabled} setting is not a boolean
     */
    public static boolean enabled(Reporter reporter, ReportSettings settings) {
        Objects.requireNonNull(reporter, "reporter");
        Objects.requireNonNull(settings, "settings");
        String id = reporter.id();
        Optional<Boolean> explicit = flag(settings, Reporter.REPORTER_KEY_PREFIX + id + ".enabled");
        if (explicit.isPresent()) {
            return explicit.get();
        }
        if (ids(settings, Reporter.DISABLED_KEY).contains(id)) {
            return false;
        }
        Set<String> allowlist = ids(settings, Reporter.ENABLED_KEY);
        if (!allowlist.isEmpty()) {
            return allowlist.contains(id);
        }
        return reporter.enabled(settings);
    }

    /**
     * @param settings the run's settings
     * @param key      a setting
     * @return its value, stripped, unless it is not set or blank
     */
    public static Optional<String> text(ReportSettings settings, String key) {
        return settings.get(key).map(String::strip).filter(value -> !value.isEmpty());
    }

    /**
     * @param settings the run's settings
     * @param key      a setting
     * @return its value, unless it is not set or blank: {@code true}, {@code yes}, {@code on}, {@code y} and {@code 1}
     *         are true, {@code false}, {@code no}, {@code off}, {@code n} and {@code 0} false, in any case
     * @throws IllegalArgumentException if it is set to something else
     */
    public static Optional<Boolean> flag(ReportSettings settings, String key) {
        return text(settings, key).map(value -> switch (value.toLowerCase(Locale.ROOT)) {
            case "true", "yes", "on", "y", "1" -> Boolean.TRUE;
            case "false", "no", "off", "n", "0" -> Boolean.FALSE;
            default -> throw new IllegalArgumentException(key + " is true or false, not '" + value + "'");
        });
    }

    /**
     * @param settings the run's settings
     * @param key      a setting holding comma-separated ids, once or in several values
     * @return the ids, in order, none twice
     */
    public static Set<String> ids(ReportSettings settings, String key) {
        Set<String> ids = new LinkedHashSet<>();
        for (String value : settings.list(key)) {
            addCommaSeparated(value, ids);
        }
        if (ids.isEmpty()) {
            settings.get(key).ifPresent(value -> addCommaSeparated(value, ids));
        }
        return ids;
    }

    private static void addCommaSeparated(String raw, Set<String> target) {
        for (String part : raw.split(",", -1)) {
            String trimmed = part.strip();
            if (!trimmed.isEmpty()) {
                target.add(trimmed);
            }
        }
    }

    /**
     * @param failure  a failure, or {@code null}
     * @param fallback what to say when there is none
     * @return its message, or its type when it has none
     */
    public static String message(@Nullable Failure failure, String fallback) {
        if (failure == null) {
            return fallback;
        }
        String message = failure.message();
        return message == null || message.isBlank() ? failure.type() : message;
    }

    /**
     * @param file a report file
     * @param uri  a place, as a run gives it, or {@code null}
     * @return the place, as a report in {@code file} writes it: relative to the file when both are files on the same
     *         root, else as given; empty for {@code null}
     */
    public static String relativeUri(Path file, @Nullable String uri) {
        if (uri == null) {
            return "";
        }
        URI place;
        try {
            place = new URI(uri);
        } catch (URISyntaxException e) {
            return uri;
        }
        Path parent = file.toAbsolutePath().normalize().getParent();
        if (!"file".equals(place.getScheme()) || parent == null) {
            return uri;
        }
        Path target = Path.of(place).toAbsolutePath().normalize();
        if (!target.getRoot().equals(parent.getRoot())) {
            return uri;
        }
        try {
            return new URI(null, null, parent.relativize(target).toString().replace('\\', '/'), null)
                    .toASCIIString();
        } catch (URISyntaxException e) {
            return uri;
        }
    }
}
