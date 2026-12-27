package io.github.pickleflow.intellij.gherkin.settings;

import io.github.pickleflow.gherkin.syntax.Diagnostic;
import io.github.pickleflow.gherkin.syntax.GherkinLanguage;
import io.github.pickleflow.gherkin.syntax.QueryAnalysis;
import jakarta.json.Json;
import jakarta.json.JsonObject;
import jakarta.json.JsonReader;
import jakarta.json.JsonString;
import jakarta.json.JsonValue;
import org.jspecify.annotations.Nullable;

import java.io.InputStream;
import java.util.Locale;
import java.util.Objects;
import java.util.Properties;

/**
 * How strictly feature files may use tags that no {@code @Meta} annotation declares.
 *
 * @param strictness what a tag without a schema is: ignored, a warning, or an error
 * @param allowFlags whether plain flag tags without attributes, such as {@code @smoke}, stay allowed when strict
 */
public record TagPolicy(Strictness strictness, boolean allowFlags) {

    /** The properties key for {@link #strictness()}: {@code off}, {@code warning} or {@code error}. */
    public static final String STRICT_KEY = "pickleflow.tags.strict";
    /** The properties key for {@link #allowFlags()}: {@code true} or {@code false}. */
    public static final String ALLOW_FLAGS_KEY = "pickleflow.tags.allow-flags";
    /** The JSON key for {@link #strictness()}: {@code true}, {@code false}, {@code off}, {@code warning}, or {@code error}. */
    public static final String JSON_STRICT_KEY = "strictTags";
    /** The JSON key for {@link #allowFlags()}: {@code true} or {@code false}. */
    public static final String JSON_ALLOW_FLAGS_KEY = "allowFlags";

    /**
     * A policy resolved from a configuration file and a fallback, recording which keys were overridden by the file.
     *
     * @param policy             the effective policy
     * @param strictFromFile     whether the file supplied a valid value for strictness
     * @param allowFlagsFromFile whether the file supplied a valid value for allow-flags
     */
    public record Loaded(TagPolicy policy, boolean strictFromFile, boolean allowFlagsFromFile) {

        public Loaded {
            Objects.requireNonNull(policy, "policy");
        }

        /**
         * @param fallback the policy when no file is active
         * @return a loaded policy with no file overrides
         */
        public static Loaded ofFallback(TagPolicy fallback) {
            return new Loaded(fallback, false, false);
        }
    }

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
     * @param path a configuration file path
     * @return whether {@code path} names a JSON configuration file
     */
    public static boolean isJsonFile(String path) {
        return path.strip().toLowerCase(Locale.ROOT).endsWith(".json");
    }

    /**
     * @param builder a language being built
     * @return {@code builder}, made strict as this policy says
     */
    public GherkinLanguage.Builder applyTo(GherkinLanguage.Builder builder) {
        return switch (strictness) {
            case OFF -> builder;
            case WARNING -> builder.strictTags(allowFlags, Diagnostic.Severity.WARNING);
            case ERROR -> builder.strictTags(allowFlags, Diagnostic.Severity.ERROR);
        };
    }

    /**
     * @return which tags no {@code @Meta} declares a tag query reports, as this policy reports their use in a file
     */
    public QueryAnalysis.UnknownTags unknownQueryTags() {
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
    public static TagPolicy fromProperties(Properties properties, TagPolicy fallback) {
        return fromPropertiesDetailed(properties, fallback).policy();
    }

    /**
     * Reads a policy from {@link #STRICT_KEY} and {@link #ALLOW_FLAGS_KEY} along with which keys came from the file.
     *
     * @param properties the properties
     * @param fallback   the policy for what the properties do not say
     * @return the loaded policy with override flags
     */
    public static Loaded fromPropertiesDetailed(Properties properties, TagPolicy fallback) {
        Strictness strictness = strictness(properties.getProperty(STRICT_KEY));
        String allowFlagsValue = normalized(properties.getProperty(ALLOW_FLAGS_KEY));
        boolean allowFlagsFromFile = "true".equals(allowFlagsValue) || "false".equals(allowFlagsValue);
        TagPolicy resolved = new TagPolicy(
                strictness != null ? strictness : fallback.strictness(),
                allowFlagsFromFile ? "true".equals(allowFlagsValue) : fallback.allowFlags());
        return new Loaded(resolved, strictness != null, allowFlagsFromFile);
    }

    /**
     * Reads a policy from a JSON configuration file such as {@code pickleflow.json}.
     *
     * @param input    the JSON input stream
     * @param fallback the policy for what the file does not say
     * @return the loaded policy with override flags
     */
    public static Loaded fromJsonDetailed(InputStream input, TagPolicy fallback) {
        try (JsonReader reader = Json.createReader(input)) {
            JsonObject object = reader.readObject();
            Strictness strictness = jsonStrictness(object.get(JSON_STRICT_KEY));
            Boolean allowFlagsValue = jsonBoolean(object.get(JSON_ALLOW_FLAGS_KEY));
            TagPolicy resolved = new TagPolicy(
                    strictness != null ? strictness : fallback.strictness(),
                    allowFlagsValue != null ? allowFlagsValue : fallback.allowFlags());
            return new Loaded(resolved, strictness != null, allowFlagsValue != null);
        }
    }

    private static @Nullable Strictness jsonStrictness(@Nullable JsonValue value) {
        if (value == null) {
            return null;
        }
        return switch (value.getValueType()) {
            case TRUE -> Strictness.ERROR;
            case FALSE -> Strictness.OFF;
            case STRING -> strictness(((JsonString) value).getString());
            default -> null;
        };
    }

    private static @Nullable Boolean jsonBoolean(@Nullable JsonValue value) {
        if (value == null) {
            return null;
        }
        return switch (value.getValueType()) {
            case TRUE -> Boolean.TRUE;
            case FALSE -> Boolean.FALSE;
            default -> null;
        };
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
