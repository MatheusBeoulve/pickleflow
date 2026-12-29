package io.github.pickleflow.gherkin.model.vocabulary;

import io.github.pickleflow.gherkin.model.SourceLocation;
import io.github.pickleflow.gherkin.model.dialect.GherkinDialect;
import io.github.pickleflow.gherkin.model.step.ParameterTypeSchema;
import io.github.pickleflow.gherkin.model.step.StepType;
import io.github.pickleflow.gherkin.model.tag.AttributeType;
import io.github.pickleflow.gherkin.model.tag.MetaTarget;
import io.github.pickleflow.gherkin.model.tag.TagType;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * {@link GherkinVocabulary} to and from plain data: maps with text keys, lists, text, numbers, booleans and
 * {@code null}, as JSON parsers produce and print them. The core reads no JSON text itself: a host parses it with a
 * maintained parser (Jakarta JSON Processing on the JVM, {@code JSON.parse} in a browser) and hands the result here.
 *
 * <p>The data carries a format version ({@value #FORMAT}): a reader refuses a version it does not know. Vocabulary
 * data may come from a network, so {@link #read(Object)} trusts nothing: it checks every field, ignores unknown ones,
 * leaves out an entry with a problem (reporting it) and refuses data nested deeper than {@value #MAX_DEPTH} levels, a
 * list longer than {@value #MAX_ENTRIES} entries, more than {@value #MAX_VALUES} values in all or text longer than
 * {@value #MAX_TEXT} characters. It never throws.
 * A step type whose pattern cannot compile with the vocabulary's parameter types, as when it names a parameter type the
 * vocabulary lacks, is such an entry.
 * Limits on the text itself (its size, its numbers) are the parser's to set.</p>
 *
 * @since 0.1.0
 */
public final class Vocabularies {

    /**
     * The format version written, and the newest one read. Hosts store and send vocabularies, so a change that a reader of
     * this version could not read takes a new version, with this one still read; {@code VocabularyFormatTest} pins the
     * format, so such a change fails it.
     */
    public static final int FORMAT = 1;

    /** How deeply vocabulary data may nest. */
    public static final int MAX_DEPTH = 32;

    /** How many entries a list or map of vocabulary data may hold. */
    public static final int MAX_ENTRIES = 10_000;

    /** How long a text of vocabulary data may be. */
    public static final int MAX_TEXT = 10_000;

    /** How many values, of every kind and depth, vocabulary data may hold in all. */
    public static final int MAX_VALUES = 1_000_000;

    static final List<String> KEYWORDS = List.of("feature", "rule", "background", "scenario", "scenarioOutline",
            "examples", "given", "when", "then", "and", "but");

    private Vocabularies() {}

    /**
     * What {@link #read(Object)} made of some data.
     *
     * @param vocabulary the vocabulary read, without the parts that have problems ({@link GherkinVocabulary#standard()}
     *                   when nothing could be read)
     * @param problems   what is wrong, in data order; empty when everything was read
     */
    public record Reading(GherkinVocabulary vocabulary, List<VocabularyProblem> problems) {

        /**
         * @throws NullPointerException if a component is {@code null}
         */
        public Reading {
            Objects.requireNonNull(vocabulary, "vocabulary");
            problems = List.copyOf(problems);
        }
    }

    /**
     * @param vocabulary a vocabulary
     * @return it as plain data, with the current {@value #FORMAT} format version
     */
    public static Map<String, Object> write(GherkinVocabulary vocabulary) {
        Objects.requireNonNull(vocabulary, "vocabulary");
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("format", FORMAT);
        GherkinVocabulary.Origin origin = vocabulary.origin();
        if (origin != null) {
            Map<String, Object> from = new LinkedHashMap<>();
            from.put("producer", origin.producer());
            from.put("exportedAt", origin.exportedAt());
            from.put("fingerprint", origin.fingerprint());
            if (!origin.featureRoots().isEmpty()) {
                from.put("featureRoots", origin.featureRoots());
            }
            data.put("origin", from);
        }
        List<Object> dialects = new ArrayList<>();
        for (GherkinDialect dialect : vocabulary.dialects().dialects()) {
            dialects.add(write(dialect, vocabulary.dialects().aliases(dialect)));
        }
        data.put("dialects", dialects);
        data.put("tagTypes", vocabulary.tagTypes().stream().map(Vocabularies::write).toList());
        data.put("stepTypes", vocabulary.stepTypes().stream().map(Vocabularies::write).toList());
        data.put("parameterTypes", vocabulary.parameterTypes().stream().map(Vocabularies::write).toList());
        data.put("docStringTypes", vocabulary.docStringTypes());
        if (!vocabulary.converters().isEmpty()) {
            data.put("converters", vocabulary.converters().stream().map(Vocabularies::write).toList());
        }
        return data;
    }

    private static Map<String, Object> write(GherkinDialect dialect, List<String> aliases) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("code", dialect.languageCode());
        data.put("name", dialect.name());
        data.put("nativeName", dialect.nativeName());
        data.put("aliases", aliases);
        List<List<String>> keywords = List.of(dialect.featureKeywords(), dialect.ruleKeywords(),
                dialect.backgroundKeywords(), dialect.scenarioKeywords(), dialect.scenarioOutlineKeywords(),
                dialect.examplesKeywords(), dialect.givenKeywords(), dialect.whenKeywords(), dialect.thenKeywords(),
                dialect.andKeywords(), dialect.butKeywords());
        Map<String, Object> byKind = new LinkedHashMap<>();
        for (int i = 0; i < KEYWORDS.size(); i++) {
            byKind.put(KEYWORDS.get(i), keywords.get(i));
        }
        data.put("keywords", byKind);
        return data;
    }

    private static Map<String, Object> write(TagType type) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("id", type.id());
        data.put("name", type.name());
        data.put("aliases", type.aliases());
        data.put("description", type.description());
        data.put("targets", type.targets().stream().map(MetaTarget::name).toList());
        if (!type.required().isEmpty()) {
            data.put("required", type.required().stream().map(MetaTarget::name).toList());
        }
        data.put("repeatable", type.repeatable());
        data.put("deprecatedReason", type.deprecatedReason());
        putSource(data, type.source());
        data.put("attributes", type.attributes().stream().map(attribute -> {
            Map<String, @Nullable Object> entry = new LinkedHashMap<>();
            entry.put("name", attribute.name());
            entry.put("type", write(attribute.type()));
            entry.put("default", printable(attribute.defaultValue()));
            entry.put("aliases", attribute.aliases());
            return entry;
        }).toList());
        return data;
    }

    private static Map<String, Object> write(StepType step) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("id", step.id());
        data.put("kind", step.kind().name());
        data.put("pattern", step.pattern());
        data.put("patternKind", step.patternKind().name());
        data.put("parameters", step.parameters().stream().map(parameter -> {
            Map<String, Object> entry = new LinkedHashMap<>();
            entry.put("name", parameter.name());
            entry.put("type", parameter.type());
            return entry;
        }).toList());
        data.put("argument", step.argument().name());
        data.put("description", step.description());
        data.put("deprecatedReason", step.deprecatedReason());
        if (!step.where().isEmpty()) {
            data.put("where", step.where());
        }
        if (!step.table().isEmpty()) {
            Map<String, Object> table = new LinkedHashMap<>();
            table.put("names", step.table().names());
            table.put("transposed", step.table().transposed());
            data.put("table", table);
        }
        putSource(data, step.source());
        if (!step.featureDirectories().isEmpty()) {
            data.put("featureDirectories", step.featureDirectories());
        }
        return data;
    }

    private static void putSource(Map<String, Object> data, @Nullable SourceLocation source) {
        if (source == null) {
            return;
        }
        Map<String, Object> entry = new LinkedHashMap<>();
        entry.put("uri", source.uri());
        if (source.at().line() > 0) {
            entry.put("line", source.at().line());
        }
        if (source.at().column() > 0) {
            entry.put("column", source.at().column());
        }
        if (!source.symbol().isEmpty()) {
            entry.put("symbol", source.symbol());
        }
        data.put("source", entry);
    }

    private static Map<String, Object> write(ParameterTypeSchema parameter) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("placeholder", parameter.placeholder());
        data.put("regexps", parameter.regexps());
        data.put("valueGroup", parameter.valueGroup());
        data.put("escape", parameter.escape());
        data.put("type", parameter.type());
        data.put("description", parameter.description());
        if (!parameter.example().isEmpty()) {
            data.put("example", parameter.example());
        }
        putSource(data, parameter.source());
        if (!parameter.featureDirectories().isEmpty()) {
            data.put("featureDirectories", parameter.featureDirectories());
        }
        return data;
    }

    private static Map<String, Object> write(GherkinVocabulary.Converter converter) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("kind", converter.kind().name());
        if (!converter.contentType().isEmpty()) {
            data.put("contentType", converter.contentType());
        }
        if (!converter.type().isEmpty()) {
            data.put("type", converter.type());
        }
        data.put("steps", converter.steps());
        putSource(data, converter.source());
        return data;
    }

    private static Map<String, Object> write(AttributeType type) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("kind", type.kind().name());
        data.put("array", type.array());
        data.put("name", type.name());
        data.put("constants", type.constants());
        TagType nested = type.nested();
        if (nested != null) {
            data.put("tag", write(nested));
        }
        return data;
    }

    /** A plain value as data: characters become one-character text, everything else stays. */
    private static @Nullable Object printable(@Nullable Object value) {
        return switch (value) {
            case null -> null;
            case Character character -> String.valueOf(character);
            case List<?> items -> items.stream().map(Vocabularies::printable).toList();
            case Map<?, ?> entries -> {
                Map<Object, @Nullable Object> copy = new LinkedHashMap<>();
                entries.forEach((key, item) -> copy.put(key, printable(item)));
                yield copy;
            }
            default -> value;
        };
    }

    /**
     * @param data vocabulary data, as {@link #write(GherkinVocabulary)} gives it or a JSON parser reads it; anything
     * @return what could be read, and what is wrong
     */
    public static Reading read(@Nullable Object data) {
        return new VocabularyReader().read(data);
    }
}
