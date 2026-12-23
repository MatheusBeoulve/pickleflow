package io.github.pickleflow.gherkin.api.docstring;

import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;

/**
 * An immutable set of {@link DocStringLanguage}s, the languages injected into DocStrings (the {@code json} of
 * {@code ```json}), found by content type.
 *
 * <p>A content type is matched ignoring case and surrounding spaces. Among the languages reading it, the one of the
 * highest {@linkplain DocStringLanguage#priority() priority} is chosen, and on a tie the one added last, so a language
 * given explicitly wins over a discovered one of the same priority. A DocString with no content type, or one no
 * language reads, is plain text.</p>
 *
 * @since 0.1.0
 */
public final class DocStringLanguages {

    private static final DocStringLanguages NONE = new DocStringLanguages(List.of());

    private final List<DocStringLanguage> languages;

    private DocStringLanguages(List<DocStringLanguage> languages) {
        this.languages = List.copyOf(languages);
    }

    /**
     * @return the set holding no language: every DocString is plain text
     */
    public static DocStringLanguages none() {
        return NONE;
    }

    /**
     * @param languages languages, later ones winning ties
     * @return the set holding them
     */
    public static DocStringLanguages of(DocStringLanguage... languages) {
        DocStringLanguages set = NONE;
        for (DocStringLanguage language : languages) {
            set = set.with(language);
        }
        return set;
    }

    /**
     * @param languages languages, later ones winning ties, such as the ones a host discovers with a
     *                  {@link java.util.ServiceLoader} of {@link DocStringLanguage}
     * @return the set holding them
     */
    public static DocStringLanguages of(Collection<? extends DocStringLanguage> languages) {
        return of(languages.toArray(DocStringLanguage[]::new));
    }

    /**
     * @param language a language, winning ties against the languages of this set
     * @return a set holding these languages and {@code language}
     */
    public DocStringLanguages with(DocStringLanguage language) {
        List<DocStringLanguage> next = new ArrayList<>(languages);
        next.add(Objects.requireNonNull(language, "language"));
        return new DocStringLanguages(next);
    }

    /**
     * @return the languages of this set, in the order they were added
     */
    public List<DocStringLanguage> languages() {
        return languages;
    }

    /**
     * @param contentType a DocString's content type, or {@code null}
     * @return the language reading it, or empty if none does
     */
    public Optional<DocStringLanguage> find(@Nullable String contentType) {
        String wanted = normalize(contentType);
        if (wanted.isEmpty()) {
            return Optional.empty();
        }
        DocStringLanguage chosen = null;
        for (DocStringLanguage language : languages) {
            boolean reads = language.contentTypes().stream().anyMatch(type -> normalize(type).equals(wanted));
            if (reads && (chosen == null || language.priority() >= chosen.priority())) {
                chosen = language;
            }
        }
        return Optional.ofNullable(chosen);
    }

    private static String normalize(@Nullable String contentType) {
        return contentType == null ? "" : contentType.strip().toLowerCase(Locale.ROOT);
    }
}
