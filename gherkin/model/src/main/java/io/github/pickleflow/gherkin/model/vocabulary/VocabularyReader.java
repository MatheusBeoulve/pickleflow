package io.github.pickleflow.gherkin.model.vocabulary;

import io.github.pickleflow.gherkin.model.Location;
import io.github.pickleflow.gherkin.model.SourceLocation;
import io.github.pickleflow.gherkin.model.dialect.GherkinDialect;
import io.github.pickleflow.gherkin.model.dialect.GherkinDialects;
import io.github.pickleflow.gherkin.model.step.ParameterTypeSchema;
import io.github.pickleflow.gherkin.model.step.StepMatcher;
import io.github.pickleflow.gherkin.model.step.StepType;
import io.github.pickleflow.gherkin.model.tag.AttributeType;
import io.github.pickleflow.gherkin.model.tag.MetaTarget;
import io.github.pickleflow.gherkin.model.tag.TagAttribute;
import io.github.pickleflow.gherkin.model.tag.TagType;
import io.github.pickleflow.gherkin.model.tag.TagValues;
import org.jspecify.annotations.Nullable;

import java.io.Serial;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Supplier;

import static io.github.pickleflow.gherkin.model.vocabulary.Vocabularies.FORMAT;
import static io.github.pickleflow.gherkin.model.vocabulary.Vocabularies.MAX_DEPTH;
import static io.github.pickleflow.gherkin.model.vocabulary.Vocabularies.MAX_ENTRIES;
import static io.github.pickleflow.gherkin.model.vocabulary.Vocabularies.MAX_TEXT;
import static io.github.pickleflow.gherkin.model.vocabulary.Vocabularies.MAX_VALUES;

final class VocabularyReader {

    /** The keyword kinds, in the order a vocabulary writes them. */
    static final List<String> KEYWORDS = List.of("feature", "rule", "background", "scenario", "scenarioOutline",
            "examples", "given", "when", "then", "and", "but");

    /** Leaves out the entry being read; its problem is already reported. */
    private static final class Skip extends RuntimeException {
        @Serial
        private static final long serialVersionUID = 1L;

        Skip() {
            super(null, null, false, false);
        }
    }

    private final List<VocabularyProblem> problems = new ArrayList<>();
    /** Where each step type read was, by its id, for problems found once the parameter types are read too. */
    private final Map<String, String> stepPaths = new HashMap<>();

    Vocabularies.Reading read(@Nullable Object data) {
        GherkinVocabulary vocabulary = GherkinVocabulary.standard();
        try {
            tooDeep(data);
            Map<String, Object> root = object(data, "");
            Object format = root.get("format");
            if (!(format instanceof Number number) || !isWhole(number) || number.longValue() < 1
                    || number.longValue() > FORMAT) {
                throw problem(VocabularyProblem.Code.UNSUPPORTED_FORMAT, "format",
                        "this version reads vocabulary format 1 to " + FORMAT + ", not " + format);
            }
            vocabulary = vocabulary(root);
        } catch (Skip e) {
            // reported
        }
        return new Vocabularies.Reading(vocabulary, problems);
    }

    private GherkinVocabulary vocabulary(Map<String, Object> root) {
        GherkinVocabulary.Builder builder = GherkinVocabulary.builder();
        if (root.containsKey("origin")) {
            attempt(() -> builder.origin(origin(object(root.get("origin"), "origin"))));
        }
        if (root.containsKey("dialects")) {
            attempt(() -> builder.dialects(dialects(list(root, "dialects", ""))));
        }
        if (root.containsKey("tagTypes")) {
            attempt(() -> builder.tagTypes(tagTypes(list(root, "tagTypes", ""))));
        }
        if (root.containsKey("stepTypes")) {
            attempt(() -> builder.stepTypes(stepTypes(list(root, "stepTypes", ""))));
        }
        if (root.containsKey("parameterTypes")) {
            attempt(() -> builder.replaceParameterTypes(parameterTypes(list(root, "parameterTypes", ""))));
        }
        if (root.containsKey("docStringTypes")) {
            attempt(() -> builder.docStringTypes(each(list(root, "docStringTypes", ""), "docStringTypes",
                    (item, path) -> text(item, path))));
        }
        if (root.containsKey("converters")) {
            attempt(() -> builder.converters(converters(list(root, "converters", ""))));
        }
        return withoutInvalidSteps(builder.build());
    }

    /** Leaves out the step types whose pattern cannot compile with the parameter types, reporting each. */
    private GherkinVocabulary withoutInvalidSteps(GherkinVocabulary vocabulary) {
        // each step read with the parameter types meant where it applies
        Map<List<String>, List<StepType>> byPlace = new LinkedHashMap<>();
        for (StepType step : vocabulary.stepTypes()) {
            byPlace.computeIfAbsent(step.featureDirectories(), place -> new ArrayList<>()).add(step);
        }
        List<StepMatcher.InvalidStep> invalid = new ArrayList<>();
        for (Map.Entry<List<String>, List<StepType>> place : byPlace.entrySet()) {
            GherkinVocabulary there = vocabulary.forFeature(place.getKey().isEmpty() ? null : place.getKey().get(0));
            invalid.addAll(StepMatcher.of(place.getValue(), there.parameterTypes()).invalidSteps());
        }
        if (invalid.isEmpty()) {
            return vocabulary;
        }
        Set<String> left = new HashSet<>();
        for (StepMatcher.InvalidStep step : invalid) {
            String id = step.stepType().id();
            left.add(id);
            problems.add(new VocabularyProblem(VocabularyProblem.Code.INVALID,
                    stepPaths.getOrDefault(id, "stepTypes") + ".pattern", step.reason()));
        }
        return vocabulary.toBuilder().stepTypes(vocabulary.stepTypes().stream()
                .filter(step -> !left.contains(step.id())).toList()).build();
    }

    private GherkinVocabulary.Origin origin(Map<String, Object> data) {
        List<String> featureRoots = data.containsKey("featureRoots")
                ? each(list(data, "featureRoots", "origin"), "origin.featureRoots", (item, where) -> text(item, where))
                : List.of();
        return new GherkinVocabulary.Origin(text(data, "producer", "origin"), text(data, "exportedAt", "origin"),
                text(data, "fingerprint", "origin"), featureRoots);
    }

    private GherkinDialects dialects(List<?> items) {
        GherkinDialects dialects = GherkinDialects.standard();
        for (int i = 0; i < items.size(); i++) {
            String path = "dialects[" + i + "]";
            try {
                Map<String, Object> data = object(items.get(i), path);
                GherkinDialect.Builder builder = GherkinDialect.builder(text(data, "code", path),
                        text(data, "name", path), optionalText(data, "nativeName", path, ""));
                Map<String, Object> keywords = object(data.get("keywords"), path + ".keywords");
                List<List<String>> words = new ArrayList<>();
                for (String kind : KEYWORDS) {
                    String at = path + ".keywords";
                    words.add(keywords.containsKey(kind)
                            ? each(list(keywords, kind, at), at + "." + kind, (item, where) -> text(item, where))
                            : List.of());
                }
                GherkinDialect dialect = build(path, () -> builder
                        .featureKeywords(words.get(0).toArray(String[]::new))
                        .ruleKeywords(words.get(1).toArray(String[]::new))
                        .backgroundKeywords(words.get(2).toArray(String[]::new))
                        .scenarioKeywords(words.get(3).toArray(String[]::new))
                        .scenarioOutlineKeywords(words.get(4).toArray(String[]::new))
                        .examplesKeywords(words.get(5).toArray(String[]::new))
                        .givenKeywords(words.get(6).toArray(String[]::new))
                        .whenKeywords(words.get(7).toArray(String[]::new))
                        .thenKeywords(words.get(8).toArray(String[]::new))
                        .andKeywords(words.get(9).toArray(String[]::new))
                        .butKeywords(words.get(10).toArray(String[]::new)).build());
                List<String> aliases = data.containsKey("aliases")
                        ? each(list(data, "aliases", path), path + ".aliases", (item, where) -> text(item, where))
                        : List.of();
                dialects = dialects.with(dialect, aliases.toArray(String[]::new));
            } catch (Skip e) {
                // reported; the dialect is left out
            }
        }
        return dialects;
    }

    private List<TagType> tagTypes(List<?> items) {
        List<TagType> types = new ArrayList<>();
        Set<String> ids = new HashSet<>();
        Set<String> names = new HashSet<>();
        for (int i = 0; i < items.size(); i++) {
            String path = "tagTypes[" + i + "]";
            try {
                TagType type = tagType(items.get(i), path);
                if (!ids.add(type.id())) {
                    problems.add(new VocabularyProblem(VocabularyProblem.Code.DUPLICATE, path,
                            "@" + type.name() + " uses an id an earlier tag type uses"));
                    continue;
                }
                List<String> keys = type.names().stream().map(GherkinVocabulary::key).toList();
                if (keys.stream().anyMatch(names::contains)) {
                    problems.add(new VocabularyProblem(VocabularyProblem.Code.DUPLICATE, path,
                            "@" + type.name() + " uses a name an earlier tag type uses"));
                    continue;
                }
                names.addAll(keys);
                types.add(type);
            } catch (Skip e) {
                // reported; the tag type is left out
            }
        }
        return types;
    }

    private TagType tagType(@Nullable Object item, String path) {
        Map<String, Object> data = object(item, path);
        String name = text(data, "name", path);
        String id = optionalText(data, "id", path, name);
        List<String> aliases = data.containsKey("aliases")
                ? each(list(data, "aliases", path), path + ".aliases", (alias, where) -> text(alias, where))
                : List.of();
        List<MetaTarget> targets = data.containsKey("targets")
                ? each(list(data, "targets", path), path + ".targets", this::target)
                : List.of(MetaTarget.values());
        List<MetaTarget> required = data.containsKey("required")
                ? each(list(data, "required", path), path + ".required", this::target)
                : List.of();
        List<TagAttribute> attributes = data.containsKey("attributes")
                ? each(list(data, "attributes", path), path + ".attributes", this::attribute) : List.of();
        SourceLocation source = source(data, path);
        return build(path, () -> new TagType(id, name, aliases, optionalText(data, "description", path, ""), targets,
                bool(data, "repeatable", path), optionalText(data, "deprecatedReason", path, ""), attributes,
                required, source));
    }

    private MetaTarget target(@Nullable Object item, String where) {
        String text = text(item, where);
        for (MetaTarget known : MetaTarget.values()) {
            if (known.name().equals(text)) {
                return known;
            }
        }
        throw problem(VocabularyProblem.Code.INVALID, where, "unknown target " + text);
    }

    private List<StepType> stepTypes(List<?> items) {
        List<StepType> steps = new ArrayList<>();
        Set<String> ids = new HashSet<>();
        for (int i = 0; i < items.size(); i++) {
            String path = "stepTypes[" + i + "]";
            try {
                StepType step = stepType(items.get(i), path);
                if (!ids.add(step.id())) {
                    problems.add(new VocabularyProblem(VocabularyProblem.Code.DUPLICATE, path,
                            "step '" + step.id() + "' uses an id an earlier step type uses"));
                    continue;
                }
                steps.add(step);
                stepPaths.put(step.id(), path);
            } catch (Skip e) {
                // reported; the step type is left out
            }
        }
        return steps;
    }

    private StepType stepType(@Nullable Object item, String path) {
        Map<String, Object> data = object(item, path);
        String id = text(data, "id", path);
        StepType.Kind kind = data.get("kind") == null ? StepType.Kind.ANY
                : enumValue(StepType.Kind.values(), text(data, "kind", path), path + ".kind", "step kind");
        String pattern = text(data, "pattern", path);
        StepType.PatternKind patternKind = data.get("patternKind") == null ? StepType.PatternKind.EXPRESSION
                : enumValue(StepType.PatternKind.values(), text(data, "patternKind", path), path + ".patternKind",
                "pattern kind");
        List<StepType.Parameter> parameters = data.containsKey("parameters")
                ? each(list(data, "parameters", path), path + ".parameters", this::stepParameter)
                : List.of();
        StepType.Argument argument = data.get("argument") == null ? StepType.Argument.NONE
                : enumValue(StepType.Argument.values(), text(data, "argument", path), path + ".argument",
                "step argument");
        String description = optionalText(data, "description", path, "");
        String deprecatedReason = optionalText(data, "deprecatedReason", path, "");
        String where = optionalText(data, "where", path, "");
        StepType.TableHeader table = data.get("table") == null ? StepType.TableHeader.NONE
                : tableHeader(data.get("table"), path + ".table");
        SourceLocation source = source(data, path);
        List<String> featureDirectories = featureDirectories(data, path);
        return build(path, () -> new StepType(id, kind, pattern, patternKind, parameters, argument, description,
                deprecatedReason, where, table, source, featureDirectories));
    }

    /** The optional {@code featureDirectories} of an entry: none when it applies to every feature file. */
    private List<String> featureDirectories(Map<String, Object> data, String path) {
        return data.containsKey("featureDirectories")
                ? each(list(data, "featureDirectories", path), path + ".featureDirectories",
                (item, where) -> optionalDirectory(item, where))
                : List.of();
    }

    /** A feature directory: text, which may be empty for the features root. */
    private String optionalDirectory(@Nullable Object item, String path) {
        if (!(item instanceof String directory)) {
            problems.add(new VocabularyProblem(VocabularyProblem.Code.INVALID, path, "expected text"));
            throw new Skip();
        }
        return directory;
    }

    /** The optional {@code source} of an entry; one that cannot be read is reported and left out. */
    private @Nullable SourceLocation source(Map<String, Object> data, String path) {
        if (data.get("source") == null) {
            return null;
        }
        String at = path + ".source";
        try {
            Map<String, Object> source = object(data.get("source"), at);
            String uri = text(source, "uri", at);
            int line = count(source, "line", at);
            int column = count(source, "column", at);
            String symbol = optionalText(source, "symbol", at, "");
            return build(at, () -> new SourceLocation(uri, new Location(line, column), symbol));
        } catch (Skip e) {
            // reported; where it is declared is only shown, so the entry is still read
            return null;
        }
    }

    private StepType.TableHeader tableHeader(@Nullable Object item, String path) {
        Map<String, Object> data = object(item, path);
        List<String> names = data.containsKey("names")
                ? each(list(data, "names", path), path + ".names", (name, where) -> text(name, where))
                : List.of();
        boolean transposed = data.get("transposed") != null && bool(data, "transposed", path);
        return build(path, () -> new StepType.TableHeader(names, transposed));
    }

    private StepType.Parameter stepParameter(@Nullable Object item, String path) {
        Map<String, Object> data = object(item, path);
        String name = text(data, "name", path);
        String type = optionalText(data, "type", path, "");
        return build(path, () -> new StepType.Parameter(name, type));
    }

    private List<ParameterTypeSchema> parameterTypes(List<?> items) {
        List<ParameterTypeSchema> params = new ArrayList<>();
        Set<String> placeholders = new HashSet<>();
        Set<String> limited = new HashSet<>();
        for (int i = 0; i < items.size(); i++) {
            String path = "parameterTypes[" + i + "]";
            try {
                ParameterTypeSchema param = parameterType(items.get(i), path);
                // one per placeholder applies everywhere, and one per placeholder and feature directory
                boolean repeats = param.featureDirectories().isEmpty()
                        ? !placeholders.add(param.placeholder())
                        : param.featureDirectories().stream()
                                .anyMatch(directory -> limited.contains(param.placeholder() + "\n" + directory));
                if (repeats) {
                    problems.add(new VocabularyProblem(VocabularyProblem.Code.DUPLICATE, path,
                            "parameter type " + param.placeholder() + " repeats an earlier parameter type"));
                    continue;
                }
                param.featureDirectories().forEach(directory -> limited.add(param.placeholder() + "\n" + directory));
                params.add(param);
            } catch (Skip e) {
                // reported; the parameter type is left out
            }
        }
        return params;
    }

    private ParameterTypeSchema parameterType(@Nullable Object item, String path) {
        Map<String, Object> data = object(item, path);
        String placeholder = text(data, "placeholder", path);
        List<String> regexps = each(list(data, "regexps", path), path + ".regexps", (r, where) -> text(r, where));
        int valueGroup = count(data, "valueGroup", path);
        String escape = optionalText(data, "escape", path, "");
        String type = optionalText(data, "type", path, ParameterTypeSchema.ANY);
        String description = optionalText(data, "description", path, "");
        String example = optionalText(data, "example", path, "");
        SourceLocation source = source(data, path);
        List<String> featureDirectories = featureDirectories(data, path);
        return build(path, () -> new ParameterTypeSchema(placeholder, regexps, valueGroup, escape, type,
                description, example, source, featureDirectories));
    }

    /** The converters; one that cannot be read, such as of a kind a later version adds, is reported. */
    private List<GherkinVocabulary.Converter> converters(List<?> items) {
        List<GherkinVocabulary.Converter> converters = new ArrayList<>();
        for (int i = 0; i < items.size(); i++) {
            String path = "converters[" + i + "]";
            try {
                Map<String, Object> data = object(items.get(i), path);
                GherkinVocabulary.Converter.Kind kind = enumValue(GherkinVocabulary.Converter.Kind.values(),
                        text(data, "kind", path), path + ".kind", "converter kind");
                String contentType = optionalText(data, "contentType", path, "");
                String type = optionalText(data, "type", path, "");
                List<String> steps = data.containsKey("steps")
                        ? each(list(data, "steps", path), path + ".steps", (item, where) -> text(item, where))
                        : List.of();
                SourceLocation source = source(data, path);
                converters.add(build(path, () -> new GherkinVocabulary.Converter(kind, contentType, type, steps,
                        source)));
            } catch (Skip e) {
                // reported; the converter is left out
            }
        }
        return converters;
    }

    private <E extends Enum<E>> E enumValue(E[] values, String name, String path, String label) {
        for (E value : values) {
            if (value.name().equals(name)) {
                return value;
            }
        }
        throw problem(VocabularyProblem.Code.INVALID, path, "unknown " + label + " " + name);
    }

    private TagAttribute attribute(@Nullable Object item, String path) {
        Map<String, Object> data = object(item, path);
        String name = text(data, "name", path);
        AttributeType type = attributeType(object(data.get("type"), path + ".type"), path + ".type");
        Object raw = data.get("default");
        Object defaultValue = raw == null ? null : build(path + ".default", () -> TagValues.plain(raw, type));
        List<String> aliases = data.containsKey("aliases")
                ? each(list(data, "aliases", path), path + ".aliases", (alias, where) -> text(alias, where))
                : List.of();
        return build(path, () -> new TagAttribute(name, type, defaultValue, aliases));
    }

    private AttributeType attributeType(Map<String, Object> data, String path) {
        String kindName = text(data, "kind", path);
        AttributeType.Kind kind = null;
        for (AttributeType.Kind known : AttributeType.Kind.values()) {
            if (known.name().equals(kindName)) {
                kind = known;
            }
        }
        if (kind == null) {
            throw problem(VocabularyProblem.Code.INVALID, path + ".kind", "unknown attribute kind " + kindName);
        }
        AttributeType.Kind found = kind;
        AttributeType type = switch (found) {
            case ENUM -> build(path, () -> AttributeType.enumOf(text(data, "name", path),
                    each(list(data, "constants", path), path + ".constants", (item, where) -> text(item, where))));
            case TAG -> AttributeType.tagOf(text(data, "name", path), tagType(data.get("tag"), path + ".tag"));
            default -> data.containsKey("name")
                    ? build(path, () -> new AttributeType(found, false, text(data, "name", path), List.of(), null))
                    : AttributeType.of(found);
        };
        return bool(data, "array", path) ? type.arrayOf() : type;
    }

    /** Refuses data nested deeper than {@link Vocabularies#MAX_DEPTH}, without recursing. */
    private void tooDeep(@Nullable Object data) {
        record Pending(@Nullable Object value, int depth) {}

        Deque<Pending> pending = new ArrayDeque<>();
        pending.push(new Pending(data, 1));
        int seen = 0;
        while (!pending.isEmpty()) {
            Pending next = pending.pop();
            if (next.depth() > MAX_DEPTH) {
                throw problem(VocabularyProblem.Code.TOO_LARGE, "", "the data nests deeper than " + MAX_DEPTH
                        + " levels");
            }
            if (++seen > MAX_VALUES) {
                throw problem(VocabularyProblem.Code.TOO_LARGE, "", "the data holds too many values");
            }
            Iterable<?> children = switch (next.value()) {
                case Map<?, ?> map -> map.values();
                case List<?> list -> list;
                case null, default -> List.of();
            };
            for (Object child : children) {
                pending.push(new Pending(child, next.depth() + 1));
            }
        }
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> object(@Nullable Object item, String path) {
        if (!(item instanceof Map<?, ?> map)) {
            throw problem(item == null ? VocabularyProblem.Code.MISSING : VocabularyProblem.Code.WRONG_TYPE, path,
                    "expected an object, found " + kind(item));
        }
        if (map.size() > MAX_ENTRIES) {
            throw problem(VocabularyProblem.Code.TOO_LARGE, path, "more than " + MAX_ENTRIES + " fields");
        }
        for (Object key : map.keySet()) {
            if (!(key instanceof String)) {
                throw problem(VocabularyProblem.Code.WRONG_TYPE, path, "a field name is not text");
            }
        }
        return (Map<String, Object>) map;
    }

    private List<?> list(Map<String, Object> data, String field, String path) {
        String at = path.isEmpty() ? field : path + "." + field;
        Object item = data.get(field);
        if (!(item instanceof List<?> list)) {
            throw problem(item == null ? VocabularyProblem.Code.MISSING : VocabularyProblem.Code.WRONG_TYPE, at,
                    "expected a list, found " + kind(item));
        }
        if (list.size() > MAX_ENTRIES) {
            throw problem(VocabularyProblem.Code.TOO_LARGE, at, "more than " + MAX_ENTRIES + " entries");
        }
        return list;
    }

    private String text(Map<String, Object> data, String field, String path) {
        return text(data.get(field), path.isEmpty() ? field : path + "." + field);
    }

    private String optionalText(Map<String, Object> data, String field, String path, String otherwise) {
        return data.get(field) == null ? otherwise : text(data, field, path);
    }

    private String text(@Nullable Object item, String path) {
        if (!(item instanceof String text)) {
            throw problem(item == null ? VocabularyProblem.Code.MISSING : VocabularyProblem.Code.WRONG_TYPE, path,
                    "expected text, found " + kind(item));
        }
        if (text.length() > MAX_TEXT) {
            throw problem(VocabularyProblem.Code.TOO_LARGE, path, "text longer than " + MAX_TEXT + " characters");
        }
        return text;
    }

    /** A whole number, 0 or more, that may be left out for 0. */
    private int count(Map<String, Object> data, String field, String path) {
        Object item = data.get(field);
        if (item == null) {
            return 0;
        }
        if (!(item instanceof Number number) || !isWhole(number) || number.longValue() < 0
                || number.longValue() > Integer.MAX_VALUE) {
            throw problem(VocabularyProblem.Code.WRONG_TYPE, path + "." + field,
                    "expected a whole number, 0 or more, found " + item);
        }
        return number.intValue();
    }

    private boolean bool(Map<String, Object> data, String field, String path) {
        Object item = data.get(field);
        if (item == null) {
            return false;
        }
        if (!(item instanceof Boolean value)) {
            throw problem(VocabularyProblem.Code.WRONG_TYPE, path + "." + field, "expected true or false, found "
                    + kind(item));
        }
        return value;
    }

    private interface Item<T> {
        T read(@Nullable Object item, String path);
    }

    private <T> List<T> each(List<?> items, String path, Item<T> reader) {
        List<T> read = new ArrayList<>(items.size());
        for (int i = 0; i < items.size(); i++) {
            read.add(reader.read(items.get(i), path + "[" + i + "]"));
        }
        return read;
    }

    /** Builds a value whose constructor checks it, reporting a refusal as {@link VocabularyProblem.Code#INVALID}. */
    private <T> T build(String path, Supplier<T> constructor) {
        try {
            return constructor.get();
        } catch (Skip e) {
            throw e;
        } catch (RuntimeException e) {
            throw problem(VocabularyProblem.Code.INVALID, path, Objects.requireNonNullElse(e.getMessage(),
                    e.getClass().getSimpleName()));
        }
    }

    private void attempt(Runnable part) {
        try {
            part.run();
        } catch (Skip e) {
            // reported; the part keeps its default
        }
    }

    private Skip problem(VocabularyProblem.Code code, String path, String message) {
        problems.add(new VocabularyProblem(code, path, message));
        return new Skip();
    }

    private static boolean isWhole(Number number) {
        return number.doubleValue() == Math.rint(number.doubleValue());
    }

    private static String kind(@Nullable Object item) {
        return switch (item) {
            case null -> "nothing";
            case String text -> "text";
            case Boolean value -> "a boolean";
            case Number number -> "a number";
            case List<?> list -> "a list";
            case Map<?, ?> map -> "an object";
            default -> item.getClass().getSimpleName();
        };
    }
}
