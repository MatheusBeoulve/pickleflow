package io.pickleflow.gherkin.model.vocabulary;

import io.pickleflow.gherkin.model.SourceLocation;
import io.pickleflow.gherkin.model.ValueSyntax;
import io.pickleflow.gherkin.model.dialect.GherkinDialect;
import io.pickleflow.gherkin.model.dialect.GherkinDialects;
import io.pickleflow.gherkin.model.step.ParameterTypeSchema;
import io.pickleflow.gherkin.model.step.StepType;
import io.pickleflow.gherkin.model.tag.TagType;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * What a host tells the Gherkin libraries about a project, as plain data: its dialects, its tag types, its step
 * definitions and parameter types, the DocString content types it knows, how it writes placeholders and expressions,
 * and the variables they may name. A host gets it its own way: a JVM tool by scanning the class path, an IDE from
 * its index, a web page from vocabulary JSON (read with {@link Vocabularies}).
 *
 * @param dialects       the languages features may be written in
 * @param tagTypes       the tag types, each found by any of its names (ignoring case)
 * @param stepTypes      the step definitions as plain data; may be empty
 * @param parameterTypes every parameter type step expressions may use, and how they write it; none are built in, but
 *                       the {@linkplain Builder builder} starts with {@link ParameterTypeSchema#defaults()}
 * @param docStringTypes the DocString content types the project uses ({@code json}, {@code sql}, ...); checking their
 *                       content is code, supplied apart
 * @param converters     the code turning a DocString, a DataTable or, by default, anything else into what step
 *                       definitions take, the definitions it serves, and where it is declared; may be empty
 * @param valueSyntax    how placeholders and expressions are written
 * @param variables      the variables placeholders and expressions may name, for completion and hovers
 * @param origin         where the vocabulary was exported from, or {@code null} when it was not exported
 * @since 0.1.0
 */
public record GherkinVocabulary(GherkinDialects dialects, List<TagType> tagTypes, List<StepType> stepTypes,
                                List<ParameterTypeSchema> parameterTypes, List<String> docStringTypes,
                                List<Converter> converters, ValueSyntax valueSyntax, List<Variable> variables,
                                @Nullable Origin origin) {

    /**
     * Code turning what a step gives into what its definition takes, other than a parameter type: a DocString of
     * {@code json} into a {@code Customer}, a DataTable's rows into items, or a default for what nothing else
     * converts. It names the step definitions it serves, as only its producer can tell, and where it is declared.
     *
     * @param kind        what it converts
     * @param contentType for a DocString converter, the content type it reads, such as {@code json}; empty for any
     * @param type        what it converts into, as its producer names types; empty when not known
     * @param steps       the ids of the step definitions it serves
     * @param source      where it is declared; {@code null} when not known
     */
    public record Converter(Kind kind, String contentType, String type, List<String> steps,
                            @Nullable SourceLocation source) {

        /** What a converter converts. */
        public enum Kind {
            /** A step's DocString. */
            DOC_STRING,
            /** A step's DataTable, whole or by entry, row or cell. */
            DATA_TABLE,
            /** Whatever no other converter does, by the type a step definition takes. */
            DEFAULT
        }

        /**
         * @throws NullPointerException if a component but the source is {@code null}
         */
        public Converter {
            Objects.requireNonNull(kind, "kind");
            Objects.requireNonNull(contentType, "contentType");
            Objects.requireNonNull(type, "type");
            steps = List.copyOf(steps);
        }
    }

    /**
     * A variable placeholders and expressions may name.
     *
     * @param name        its name, such as {@code gateway.url}
     * @param description what it holds; may be empty
     */
    public record Variable(String name, String description) {

        /**
         * @throws NullPointerException if a component is {@code null}
         */
        public Variable {
            Objects.requireNonNull(name, "name");
            Objects.requireNonNull(description, "description");
        }
    }

    /**
     * Where an exported vocabulary comes from, so a host can tell how current it is.
     *
     * @param producer    what exported it, such as {@code PickleFlow 1.0.0}
     * @param exportedAt  when, as an ISO-8601 instant
     * @param fingerprint a digest of the sources it was read from: equal fingerprints mean the same content
     */
    public record Origin(String producer, String exportedAt, String fingerprint) {

        /**
         * @throws NullPointerException if a component is {@code null}
         */
        public Origin {
            Objects.requireNonNull(producer, "producer");
            Objects.requireNonNull(exportedAt, "exportedAt");
            Objects.requireNonNull(fingerprint, "fingerprint");
        }
    }

    private static final GherkinVocabulary STANDARD = builder().build();

    /**
     * @throws NullPointerException     if a component but {@code origin} is {@code null}
     * @throws IllegalArgumentException if two tag types share an id, two step types share an id, or two parameter types
     *                                  share a placeholder
     */
    public GherkinVocabulary {
        Objects.requireNonNull(dialects, "dialects");
        tagTypes = List.copyOf(tagTypes);
        stepTypes = List.copyOf(Objects.requireNonNull(stepTypes, "stepTypes"));
        parameterTypes = List.copyOf(Objects.requireNonNull(parameterTypes, "parameterTypes"));
        docStringTypes = List.copyOf(docStringTypes);
        converters = List.copyOf(converters);
        Objects.requireNonNull(valueSyntax, "valueSyntax");
        variables = List.copyOf(variables);
        Set<String> tagIds = new HashSet<>();
        for (TagType type : tagTypes) {
            if (!tagIds.add(type.id())) {
                throw new IllegalArgumentException("Duplicate tag type id: " + type.id());
            }
        }
        Set<String> stepIds = new HashSet<>();
        for (StepType step : stepTypes) {
            if (!stepIds.add(step.id())) {
                throw new IllegalArgumentException("Duplicate step type id: " + step.id());
            }
        }
        Set<String> placeholders = new HashSet<>();
        for (ParameterTypeSchema param : parameterTypes) {
            if (!placeholders.add(param.placeholder())) {
                throw new IllegalArgumentException("Duplicate parameter type placeholder: " + param.placeholder());
            }
        }
    }

    /**
     * Creates a vocabulary with no {@code stepTypes} and the {@linkplain ParameterTypeSchema#defaults() default}
     * {@code parameterTypes}.
     *
     * @param dialects       the languages features may be written in
     * @param tagTypes       the tag types
     * @param docStringTypes known DocString content types
     * @param valueSyntax    placeholder and expression syntax
     * @param variables      known variables
     * @param origin         export origin, or {@code null}
     */
    public GherkinVocabulary(GherkinDialects dialects, List<TagType> tagTypes, List<String> docStringTypes,
                             ValueSyntax valueSyntax, List<Variable> variables, @Nullable Origin origin) {
        this(dialects, tagTypes, List.of(), ParameterTypeSchema.defaults(), docStringTypes, List.of(), valueSyntax,
                variables, origin);
    }

    /**
     * @return English only ({@link GherkinDialects#standard()}, the only built-in
     *         dialect), no tag types, no step/parameter types, no DocString types,
     *         {@link ValueSyntax#DEFAULT} and no variables
     */
    public static GherkinVocabulary standard() {
        return STANDARD;
    }

    /**
     * Merges several vocabularies into one, clearing {@link #origin()}.
     *
     * <p>Tag types are deduplicated by {@link TagType#id()} (first wins), while distinct ids sharing a tag name are
     * preserved so validators can diagnose ambiguity. Every other entry — dialects (per language code), step types
     * (by id), custom parameter types overriding built-in defaults (by placeholder), DocString types (case-insensitive),
     * variables (by name), and non-default {@link ValueSyntax} — also follows first-wins semantics.</p>
     *
     * @param vocabularies the vocabularies to merge, in precedence order
     * @return the merged vocabulary, or {@link #standard()} when {@code vocabularies} is empty
     */
    public static GherkinVocabulary merge(Collection<GherkinVocabulary> vocabularies) {
        Objects.requireNonNull(vocabularies, "vocabularies");
        if (vocabularies.isEmpty()) {
            return STANDARD;
        }
        GherkinDialects dialects = GherkinDialects.standard();
        Set<String> customDialectCodes = new HashSet<>();

        List<TagType> tagTypes = new ArrayList<>();
        Set<String> seenTagIds = new HashSet<>();

        List<StepType> stepTypes = new ArrayList<>();
        Set<String> seenStepIds = new HashSet<>();

        Map<String, ParameterTypeSchema> defaultParameters = new LinkedHashMap<>();
        Map<String, ParameterTypeSchema> parameterTypes = new LinkedHashMap<>();
        for (ParameterTypeSchema def : ParameterTypeSchema.defaults()) {
            defaultParameters.put(def.placeholder(), def);
            parameterTypes.put(def.placeholder(), def);
        }
        Set<String> customPlaceholders = new HashSet<>();

        List<String> docStringTypes = new ArrayList<>();
        Set<String> seenDocStringKeys = new HashSet<>();
        Set<Converter> converters = new LinkedHashSet<>();

        Map<String, Variable> variables = new LinkedHashMap<>();
        ValueSyntax valueSyntax = ValueSyntax.DEFAULT;
        boolean hasCustomSyntax = false;

        for (GherkinVocabulary vocabulary : vocabularies) {
            Objects.requireNonNull(vocabulary, "vocabularies holds no null");
            for (GherkinDialect dialect : vocabulary.dialects().dialects()) {
                List<String> aliases = vocabulary.dialects().aliases(dialect);
                boolean defaultEnglish = dialect.equals(GherkinDialect.ENGLISH)
                        && aliases.equals(GherkinDialects.standard().aliases(dialect));
                if (defaultEnglish) {
                    continue;
                }
                String code = dialect.languageCode().strip().toLowerCase(Locale.ROOT).replace('_', '-');
                if (customDialectCodes.add(code)) {
                    dialects = dialects.with(dialect, aliases.toArray(String[]::new));
                }
            }
            for (TagType tagType : vocabulary.tagTypes()) {
                if (seenTagIds.add(tagType.id())) {
                    tagTypes.add(tagType);
                }
            }
            for (StepType stepType : vocabulary.stepTypes()) {
                if (seenStepIds.add(stepType.id())) {
                    stepTypes.add(stepType);
                }
            }
            for (ParameterTypeSchema param : vocabulary.parameterTypes()) {
                if (!param.equals(defaultParameters.get(param.placeholder()))
                        && customPlaceholders.add(param.placeholder())) {
                    parameterTypes.put(param.placeholder(), param);
                }
            }
            for (String type : vocabulary.docStringTypes()) {
                if (!type.isBlank() && seenDocStringKeys.add(type.strip().toLowerCase(Locale.ROOT))) {
                    docStringTypes.add(type);
                }
            }
            converters.addAll(vocabulary.converters());
            for (Variable variable : vocabulary.variables()) {
                variables.putIfAbsent(variable.name(), variable);
            }
            if (!hasCustomSyntax && !vocabulary.valueSyntax().equals(ValueSyntax.DEFAULT)) {
                valueSyntax = vocabulary.valueSyntax();
                hasCustomSyntax = true;
            }
        }

        return new GherkinVocabulary(
                dialects,
                tagTypes,
                stepTypes,
                List.copyOf(parameterTypes.values()),
                docStringTypes,
                List.copyOf(converters),
                valueSyntax,
                List.copyOf(variables.values()),
                null);
    }

    /**
     * @return a builder starting from {@link #standard()}
     */
    public static Builder builder() {
        return new Builder();
    }

    /**
     * @return a builder starting from this vocabulary
     */
    public Builder toBuilder() {
        return new Builder().dialects(dialects).tagTypes(tagTypes).stepTypes(stepTypes)
                .replaceParameterTypes(parameterTypes).docStringTypes(docStringTypes).converters(converters)
                .valueSyntax(valueSyntax).variables(variables).origin(origin);
    }

    /**
     * Returns all tag types declaring {@code name} (matching a tag type id, name, or alias, ignoring leading {@code @}
     * and case for names and aliases).
     *
     * @param name a tag name or canonical id, with or without {@code @}
     * @return all matching tag types, in declaration order
     */
    public List<TagType> tagTypes(String name) {
        String stripped = Objects.requireNonNull(name, "name").startsWith("@") ? name.substring(1) : name;
        for (TagType type : tagTypes) {
            if (type.id().equals(stripped)) {
                return List.of(type);
            }
        }
        String wanted = key(stripped);
        List<TagType> matches = new ArrayList<>();
        for (TagType type : tagTypes) {
            for (String candidate : type.names()) {
                if (key(candidate).equals(wanted)) {
                    matches.add(type);
                    break;
                }
            }
        }
        return List.copyOf(matches);
    }

    /**
     * @param name a tag name or canonical id, with or without {@code @}
     * @return the unique tag type matching that id, name, or alias (ignoring case for names/aliases); empty when none
     *         declares it or when more than one tag type does
     */
    public Optional<TagType> tagType(String name) {
        List<TagType> matches = tagTypes(name);
        return matches.size() == 1 ? Optional.of(matches.get(0)) : Optional.empty();
    }

    /**
     * Returns the step type declaring {@code id}, if present.
     *
     * @param id step type id
     * @return matching step type, or empty
     */
    public Optional<StepType> stepType(String id) {
        String wanted = Objects.requireNonNull(id, "id");
        for (StepType step : stepTypes) {
            if (step.id().equals(wanted)) {
                return Optional.of(step);
            }
        }
        return Optional.empty();
    }

    /**
     * Returns the parameter type written {@code placeholder}, if there is one.
     *
     * @param placeholder how step patterns write it, such as {@code {int}}
     * @return matching parameter type, or empty
     */
    public Optional<ParameterTypeSchema> parameterType(String placeholder) {
        String wanted = Objects.requireNonNull(placeholder, "placeholder");
        for (ParameterTypeSchema param : parameterTypes) {
            if (param.placeholder().equals(wanted)) {
                return Optional.of(param);
            }
        }
        return Optional.empty();
    }

    /** Tag names compare ignoring case and a leading {@code @}, as {@code Tag.matchesName} does. */
    static String key(String name) {
        return (name.startsWith("@") ? name.substring(1) : name).toLowerCase(Locale.ROOT);
    }

    /** Builds a {@link GherkinVocabulary}. */
    public static final class Builder {

        private GherkinDialects dialects = GherkinDialects.standard();
        private final List<TagType> tagTypes = new ArrayList<>();
        private final List<StepType> stepTypes = new ArrayList<>();
        private final List<ParameterTypeSchema> parameterTypes = new ArrayList<>(ParameterTypeSchema.defaults());
        private final List<String> docStringTypes = new ArrayList<>();
        private final List<Converter> converters = new ArrayList<>();
        private ValueSyntax valueSyntax = ValueSyntax.DEFAULT;
        private final List<Variable> variables = new ArrayList<>();
        private @Nullable Origin origin;

        private Builder() {}

        /**
         * @param dialects the languages features may be written in
         * @return this builder
         */
        public Builder dialects(GherkinDialects dialects) {
            this.dialects = Objects.requireNonNull(dialects, "dialects");
            return this;
        }

        /**
         * @param tagTypes the tag types, replacing any given before
         * @return this builder
         */
        public Builder tagTypes(Collection<TagType> tagTypes) {
            this.tagTypes.clear();
            this.tagTypes.addAll(tagTypes);
            return this;
        }

        /**
         * @param tagType a further tag type
         * @return this builder
         */
        public Builder tagType(TagType tagType) {
            tagTypes.add(Objects.requireNonNull(tagType, "tagType"));
            return this;
        }

        /**
         * Sets the step definition schemas, replacing any given before.
         *
         * @param stepTypes the step types
         * @return this builder
         */
        public Builder stepTypes(Collection<StepType> stepTypes) {
            this.stepTypes.clear();
            for (StepType stepType : Objects.requireNonNull(stepTypes, "stepTypes")) {
                this.stepTypes.add(Objects.requireNonNull(stepType, "stepType"));
            }
            return this;
        }

        /**
         * Adds a step definition schema.
         *
         * @param stepType a further step type
         * @return this builder
         */
        public Builder stepType(StepType stepType) {
            stepTypes.add(Objects.requireNonNull(stepType, "stepType"));
            return this;
        }

        /**
         * Sets every parameter type step expressions may use, replacing the ones before, the
         * {@linkplain ParameterTypeSchema#defaults() defaults} included.
         *
         * @param parameterTypes the parameter types
         * @return this builder
         */
        public Builder replaceParameterTypes(Collection<ParameterTypeSchema> parameterTypes) {
            this.parameterTypes.clear();
            for (ParameterTypeSchema parameterType : Objects.requireNonNull(parameterTypes, "parameterTypes")) {
                this.parameterTypes.add(Objects.requireNonNull(parameterType, "parameterType"));
            }
            return this;
        }

        /**
         * Adds a parameter type, in place of the one with the same placeholder if there is one.
         *
         * @param parameterType a further parameter type
         * @return this builder
         */
        public Builder parameterType(ParameterTypeSchema parameterType) {
            Objects.requireNonNull(parameterType, "parameterType");
            for (int i = 0; i < parameterTypes.size(); i++) {
                if (parameterTypes.get(i).placeholder().equals(parameterType.placeholder())) {
                    parameterTypes.set(i, parameterType);
                    return this;
                }
            }
            parameterTypes.add(parameterType);
            return this;
        }

        /**
         * @param docStringTypes the DocString content types, replacing any given before
         * @return this builder
         */
        public Builder docStringTypes(Collection<String> docStringTypes) {
            this.docStringTypes.clear();
            this.docStringTypes.addAll(docStringTypes);
            return this;
        }

        /**
         * @param converters the converters, replacing any given before
         * @return this builder
         */
        public Builder converters(Collection<Converter> converters) {
            this.converters.clear();
            this.converters.addAll(converters);
            return this;
        }

        /**
         * @param valueSyntax how placeholders and expressions are written
         * @return this builder
         */
        public Builder valueSyntax(ValueSyntax valueSyntax) {
            this.valueSyntax = Objects.requireNonNull(valueSyntax, "valueSyntax");
            return this;
        }

        /**
         * @param variables the variables, replacing any given before
         * @return this builder
         */
        public Builder variables(Collection<Variable> variables) {
            this.variables.clear();
            this.variables.addAll(variables);
            return this;
        }

        /**
         * @param name        a further variable's name
         * @param description what it holds
         * @return this builder
         */
        public Builder variable(String name, String description) {
            variables.add(new Variable(name, description));
            return this;
        }

        /**
         * @param origin where the vocabulary was exported from, or {@code null}
         * @return this builder
         */
        public Builder origin(@Nullable Origin origin) {
            this.origin = origin;
            return this;
        }

        /**
         * @return the vocabulary
         * @throws IllegalArgumentException if two tag types share an id, two step types share an id, or two parameter
         *                                  types share a placeholder
         */
        public GherkinVocabulary build() {
            return new GherkinVocabulary(dialects, tagTypes, stepTypes, parameterTypes, docStringTypes, converters,
                    valueSyntax, variables, origin);
        }
    }
}
