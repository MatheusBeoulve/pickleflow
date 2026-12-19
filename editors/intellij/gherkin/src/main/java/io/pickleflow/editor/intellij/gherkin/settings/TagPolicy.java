package io.pickleflow.editor.intellij.gherkin.settings;

import io.pickleflow.gherkin.syntax.Diagnostic;
import io.pickleflow.gherkin.syntax.GherkinLanguage;
import io.pickleflow.gherkin.syntax.QueryAnalysis;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Locale;
import java.util.Objects;
import java.util.Properties;

/**
 * How strictly feature files may use tags that no {@code @Meta} annotation declares.
 *
 * @param strictness what a tag without a schema is: ignored, a warning, or an error
 * @param allowFlags whether plain flag tags without attributes, such as {@code @smoke}, stay allowed when strict
 */
public record TagPolicy(@NotNull Strictness strictness, boolean allowFlags) {

    /** The properties key for {@link #strictness()}: {@code off}, {@code warning} or {@code error}. */
    public static final String STRICT_KEY = "pickleflow.tags.strict";
    /** The properties key for {@link #allowFlags()}: {@code true} or {@code false}. */
    public static final String ALLOW_FLAGS_KEY = "pickleflow.tags.allow-flags";

    /** What a tag that no {@code @Meta} annotation declares is. */
    public enum Strictness {
        /** Ignored. */
        OFF,
        /** A warning. */
        WARNING,
        /** An error. */
        ERROR
    }

    public TagPolicy {
        Objects.requireNonNull(strictness, "strictness");
    }

    /**
     * @param builder a language being built
     * @return {@code builder}, made strict as this policy says
     */
    public @NotNull GherkinLanguage.Builder applyTo(@NotNull GherkinLanguage.Builder builder) {
        return switch (strictness) {
            case OFF -> builder;
            case WARNING -> builder.strictTags(allowFlags, Diagnostic.Severity.WARNING);
            case ERROR -> builder.strictTags(allowFlags, Diagnostic.Severity.ERROR);
        };
    }

    /**
     * @return which tags no {@code @Meta} declares a tag query reports, as this policy reports their use in a file
     */
    public @NotNull QueryAnalysis.UnknownTags unknownQueryTags() {
        if (strictness == Strictness.OFF) {
            return QueryAnalysis.UnknownTags.IGNORED;
        }
        return allowFlags ? QueryAnalysis.UnknownTags.REPORTED_WHEN_FILTERED : QueryAnalysis.UnknownTags.REPORTED;
    }

    /**
     * Reads a policy from {@link #STRICT_KEY} and {@link #ALLOW_FLAGS_KEY}, ignoring case and surrounding spaces; a key
     * that is absent or holds another value keeps {@code fallback}'s setting.
     *
     * @param properties the properties
     * @param fallback   the policy for what the properties do not say
     * @return the policy
     */
    public static @NotNull TagPolicy fromProperties(@NotNull Properties properties, @NotNull TagPolicy fallback) {
        Strictness strictness = strictness(properties.getProperty(STRICT_KEY));
        String allowFlags = normalized(properties.getProperty(ALLOW_FLAGS_KEY));
        return new TagPolicy(
                strictness != null ? strictness : fallback.strictness(),
                "true".equals(allowFlags) || (!"false".equals(allowFlags) && fallback.allowFlags()));
    }

    private static @Nullable Strictness strictness(@Nullable String value) {
        String normalized = normalized(value);
        for (Strictness strictness : Strictness.values()) {
            if (strictness.name().toLowerCase(Locale.ROOT).equals(normalized)) {
                return strictness;
            }
        }
        return null;
    }

    private static @Nullable String normalized(@Nullable String value) {
        return value != null ? value.strip().toLowerCase(Locale.ROOT) : null;
    }
}
