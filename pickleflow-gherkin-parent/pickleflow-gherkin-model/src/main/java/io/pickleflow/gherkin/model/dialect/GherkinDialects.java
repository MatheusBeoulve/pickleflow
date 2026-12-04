package io.pickleflow.gherkin.model.dialect;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * An immutable set of {@link GherkinDialect}s, found by language code or alias. It always holds
 * {@link GherkinDialect#ENGLISH English}, the dialect of a feature without a {@code # language:} header, unless a
 * dialect of code {@code en} replaces it. {@link #builtIn()} adds the other built-in dialects, Spanish and Portuguese.
 *
 * <p>A language is looked up ignoring case, with {@code _} read as {@code -}; a regional code ({@code pt-BR}) falls
 * back to its language ({@code pt}).</p>
 *
 * @since 0.1.0
 */
public final class GherkinDialects {

    private static final GherkinDialects STANDARD = new GherkinDialects(Map.of()).with(GherkinDialect.ENGLISH, "english");
    private static final GherkinDialects BUILT_IN = STANDARD
            .with(GherkinDialect.SPANISH, "spanish", "español", "espanol")
            .with(GherkinDialect.PORTUGUESE, "portuguese", "português", "portugues");

    private final Map<String, GherkinDialect> byName;

    private GherkinDialects(Map<String, GherkinDialect> byName) {
        // Map.of() when empty: TeaVM's Map.copyOf of an empty map fails on get
        this.byName = byName.isEmpty() ? Map.of() : Map.copyOf(byName);
    }

    /**
     * @return the set holding English only
     */
    public static GherkinDialects standard() {
        return STANDARD;
    }

    /**
     * @return the set holding every built-in dialect: English, Spanish and Portuguese, with their names as aliases
     *         ({@code spanish}, {@code español}, {@code portuguese}, {@code português}, ...)
     */
    public static GherkinDialects builtIn() {
        return BUILT_IN;
    }

    /**
     * @param dialects dialects to add to English, replacing any of the same language code
     * @return the set holding English and {@code dialects}
     */
    public static GherkinDialects of(GherkinDialect... dialects) {
        GherkinDialects set = STANDARD;
        for (GherkinDialect dialect : dialects) {
            set = set.with(dialect);
        }
        return set;
    }

    /**
     * @param dialect a dialect, replacing any of the same language code
     * @param aliases further names it is found by (such as {@code "english"})
     * @return a set holding these dialects and {@code dialect}
     */
    public GherkinDialects with(GherkinDialect dialect, String... aliases) {
        Objects.requireNonNull(dialect, "dialect");
        Map<String, GherkinDialect> next = new LinkedHashMap<>(byName);
        next.values().removeIf(known -> known.languageCode().equals(dialect.languageCode()));
        next.put(normalize(dialect.languageCode()), dialect);
        for (String alias : aliases) {
            next.put(normalize(alias), dialect);
        }
        return new GherkinDialects(next);
    }

    /**
     * @param language a language code or alias, such as {@code pt-BR}
     * @return its dialect, or empty if there is none
     */
    public Optional<GherkinDialect> find(String language) {
        if (language == null || language.isBlank()) {
            return Optional.empty();
        }
        String wanted = normalize(language);
        GherkinDialect dialect = byName.get(wanted);
        if (dialect != null) {
            return Optional.of(dialect);
        }
        int dash = wanted.indexOf('-');
        return dash > 0 ? find(wanted.substring(0, dash)) : Optional.empty();
    }

    /**
     * @return the dialects of this set, each once
     */
    public List<GherkinDialect> dialects() {
        return byName.values().stream().distinct().toList();
    }

    /**
     * @param dialect a dialect of this set
     * @return the further names it is found by, besides its language code, sorted
     */
    public List<String> aliases(GherkinDialect dialect) {
        Objects.requireNonNull(dialect, "dialect");
        String code = normalize(dialect.languageCode());
        return byName.entrySet().stream()
                .filter(entry -> entry.getValue().equals(dialect) && !entry.getKey().equals(code))
                .map(Map.Entry::getKey).sorted().toList();
    }

    private static String normalize(String name) {
        return name.strip().toLowerCase(Locale.ROOT).replace('_', '-');
    }
}
