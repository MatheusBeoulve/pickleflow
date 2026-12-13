package io.pickleflow.gherkin.value;

import io.pickleflow.expression.api.ExpressionContext;
import io.pickleflow.expression.api.ExpressionEngine;
import io.pickleflow.expression.api.ExpressionException;
import io.pickleflow.gherkin.api.value.Interpolator;
import io.pickleflow.gherkin.model.Background;
import io.pickleflow.gherkin.model.DataTable;
import io.pickleflow.gherkin.model.DocString;
import io.pickleflow.gherkin.model.Examples;
import io.pickleflow.gherkin.model.Feature;
import io.pickleflow.gherkin.model.Rule;
import io.pickleflow.gherkin.model.Scenario;
import io.pickleflow.gherkin.model.StepNode;
import io.pickleflow.gherkin.model.Tag;
import io.pickleflow.gherkin.model.ValueSpan;
import io.pickleflow.gherkin.model.ValueSyntax;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeMap;

/**
 * Stateless {@link Interpolator} resolving placeholders ({@code ${key:default}}) against an {@link ExpressionContext}
 * and delegating expressions ({@code #{...}}) to a pluggable {@link ExpressionEngine}.
 *
 * @since 0.1.0
 */
public final class DefaultInterpolator implements Interpolator {

    /**
     * How deep placeholders may nest, in keys and defaults such as {@code ${a:${b:${c}}}}; deeper is an
     * {@link ExpressionException}, so no text can overflow the stack.
     */
    public static final int MAX_NESTING = 32;

    private final ValueSyntax syntax;
    private final @Nullable ExpressionEngine engine;

    private DefaultInterpolator(ValueSyntax syntax, @Nullable ExpressionEngine engine) {
        this.syntax = Objects.requireNonNull(syntax, "syntax");
        this.engine = engine;
    }

    /**
     * @return an interpolator using {@link ValueSyntax#DEFAULT} and placeholders only (no expression engine)
     */
    public static DefaultInterpolator standard() {
        return new DefaultInterpolator(ValueSyntax.DEFAULT, null);
    }

    /**
     * @param syntax placeholder and expression syntax
     * @param engine pluggable expression evaluator, or {@code null} when only placeholders are supported
     * @return the interpolator
     */
    public static DefaultInterpolator of(ValueSyntax syntax, @Nullable ExpressionEngine engine) {
        return new DefaultInterpolator(syntax, engine);
    }

    @Override
    public ValueSyntax syntax() {
        return syntax;
    }

    @Override
    public @Nullable Object value(String text, ExpressionContext context) {
        Objects.requireNonNull(text, "text");
        Objects.requireNonNull(context, "context");
        return value(text, context, 0);
    }

    private @Nullable Object value(String text, ExpressionContext context, int depth) {
        List<ValueSpan> spans = syntax.find(text);
        if (spans.isEmpty()) {
            return text;
        }
        if (spans.size() == 1) {
            ValueSpan span = spans.get(0);
            if (!span.closed()) {
                throw new ExpressionException("Unclosed placeholder or expression in '" + text + "'");
            }
            if (span.start() == 0 && span.end() == text.length()) {
                return evaluateSpan(text, span, context, depth);
            }
        }
        return interpolateSpans(text, spans, context, depth);
    }

    @Override
    public String resolve(String text, ExpressionContext context) {
        Objects.requireNonNull(text, "text");
        Objects.requireNonNull(context, "context");
        return resolve(text, context, 0);
    }

    private String resolve(String text, ExpressionContext context, int depth) {
        List<ValueSpan> spans = syntax.find(text);
        if (spans.isEmpty()) {
            return text;
        }
        return interpolateSpans(text, spans, context, depth);
    }

    @Override
    public StepNode resolve(StepNode step, ExpressionContext context) {
        Objects.requireNonNull(step, "step");
        Objects.requireNonNull(context, "context");
        StepNode.Builder resolved = step.toBuilder().text(resolve(step.text(), context));
        DataTable table = step.dataTable();
        if (table != null) {
            resolved.dataTable(DataTable.of(cells(table.rows(), context)));
        }
        DocString docString = step.docString();
        if (docString != null) {
            resolved.docString(docString.toBuilder().content(resolve(docString.content(), context)).build());
        }
        return resolved.build();
    }

    @Override
    public Tag resolve(Tag tag, ExpressionContext context) {
        Objects.requireNonNull(tag, "tag");
        Objects.requireNonNull(context, "context");
        Map<String, Object> attributes = new LinkedHashMap<>();
        tag.attributes().forEach((key, value) -> {
            Object resolved = attribute(value, context);
            if (resolved != null) {
                attributes.put(key, resolved);
            }
        });
        return new Tag(tag.name(), attributes, tag.line(), tag.column());
    }

    @Override
    public Feature resolve(Feature feature, ExpressionContext context) {
        Objects.requireNonNull(feature, "feature");
        Objects.requireNonNull(context, "context");
        Feature named = named(feature, context);
        ExpressionContext inFeature = scope(context, "feature", named);
        Feature.Builder resolved = named.toBuilder().tags(tags(feature.tags(), inFeature));
        if (feature.background() != null) {
            resolved.background(background(feature.background(), inFeature));
        }
        resolved.scenarios(feature.scenarios().stream().map(scenario -> scenario(scenario, inFeature)).toList());
        resolved.rules(feature.rules().stream().map(rule -> rule(rule, inFeature)).toList());
        return resolved.build();
    }

    @Override
    public List<StepNode> steps(Feature feature, Scenario scenario, ExpressionContext context) {
        Objects.requireNonNull(feature, "feature");
        Objects.requireNonNull(scenario, "scenario");
        Objects.requireNonNull(context, "context");
        Rule rule = feature.rules().stream().filter(candidate -> candidate.scenarios().contains(scenario))
                .findFirst().orElse(null);
        if (rule == null && !feature.scenarios().contains(scenario)) {
            throw new IllegalArgumentException("'" + scenario.name() + "' is not a scenario of '" + feature.name() + "'");
        }
        ExpressionContext in = scope(context, "feature", named(feature, context));
        List<StepNode> steps = new ArrayList<>();
        if (feature.background() != null) {
            steps.addAll(feature.background().steps());
        }
        if (rule != null) {
            in = scope(in, "rule", named(rule, in));
            if (rule.background() != null) {
                steps.addAll(rule.background().steps());
            }
        }
        steps.addAll(scenario.steps());
        ExpressionContext inScenario = scope(in, "scenario", named(scenario, in));
        return steps.stream().map(step -> resolve(step, inScenario)).toList();
    }

    private String interpolateSpans(String text, List<ValueSpan> spans, ExpressionContext context, int depth) {
        StringBuilder out = new StringBuilder(text.length());
        int cursor = 0;
        for (ValueSpan span : spans) {
            if (!span.closed()) {
                throw new ExpressionException("Unclosed placeholder or expression in '" + text + "'");
            }
            out.append(text, cursor, span.start());
            Object evaluated = evaluateSpan(text, span, context, depth);
            if (evaluated != null) {
                out.append(evaluated);
            }
            cursor = span.end();
        }
        out.append(text, cursor, text.length());
        return out.toString();
    }

    private @Nullable Object evaluateSpan(String text, ValueSpan span, ExpressionContext context, int depth) {
        if (depth >= MAX_NESTING) {
            throw new ExpressionException("Placeholders and expressions nest more than " + MAX_NESTING + " deep");
        }
        if (span.kind() == ValueSpan.Kind.PLACEHOLDER) {
            return evaluatePlaceholder(text, span, context, depth);
        }
        String expression = resolvePlaceholdersInExpression(span.body(), context, depth);
        if (engine == null) {
            throw new ExpressionException("No ExpressionEngine configured to evaluate '" + expression + "'");
        }
        return engine.evaluate(expression, context, Object.class).orElse(null);
    }

    private @Nullable Object evaluatePlaceholder(String text, ValueSpan span, ExpressionContext context, int depth) {
        String body = span.body();
        int split = splitDefault(body);
        String rawKey = split < 0 ? body : body.substring(0, split);
        String defaultText = split < 0 ? null : body.substring(split + syntax.placeholderDefault().length());
        String key = resolve(rawKey, context, depth + 1).strip();
        Optional<Object> resolved = lookupVariable(key, context);
        if (resolved.isPresent()) {
            return resolved.get();
        }
        if (defaultText != null) {
            return value(defaultText, context, depth + 1);
        }
        return text.substring(span.start(), span.end());
    }

    private int splitDefault(String body) {
        String separator = syntax.placeholderDefault();
        ValueSyntax.Delimiters placeholder = syntax.placeholder();
        if (separator.isEmpty() || placeholder == null) {
            return -1;
        }
        String open = placeholder.open();
        String close = placeholder.close();
        int depth = 0;
        for (int i = 0; i < body.length(); i++) {
            if (body.startsWith(open, i)) {
                depth++;
                i += open.length() - 1;
            } else if (body.startsWith(close, i)) {
                if (depth > 0) {
                    depth--;
                }
                i += close.length() - 1;
            } else if (depth == 0 && body.startsWith(separator, i)) {
                return i;
            }
        }
        return -1;
    }

    private String resolvePlaceholdersInExpression(String body, ExpressionContext context, int depth) {
        ValueSyntax.Delimiters placeholder = syntax.placeholder();
        if (placeholder == null || !body.contains(placeholder.open())) {
            return body;
        }
        ValueSyntax onlyPlaceholders = new ValueSyntax(placeholder, syntax.placeholderDefault(), null);
        List<ValueSpan> spans = onlyPlaceholders.find(body);
        if (spans.isEmpty()) {
            return body;
        }
        StringBuilder out = new StringBuilder(body.length());
        int cursor = 0;
        for (ValueSpan span : spans) {
            if (!span.closed()) {
                return body;
            }
            out.append(body, cursor, span.start());
            Object value = evaluateSpan(body, span, context, depth + 1);
            if (value != null) {
                out.append(value);
            }
            cursor = span.end();
        }
        out.append(body, cursor, body.length());
        return out.toString();
    }

    private static Optional<Object> lookupVariable(String key, ExpressionContext context) {
        Optional<Object> direct = context.variable(key);
        if (direct.isPresent()) {
            return direct;
        }
        int dot = key.indexOf('.');
        if (dot <= 0 || dot + 1 >= key.length()) {
            return Optional.empty();
        }
        Object current = context.variable(key.substring(0, dot)).orElse(null);
        if (current == null) {
            return Optional.empty();
        }
        int start = dot + 1;
        while (start < key.length()) {
            int nextDot = key.indexOf('.', start);
            String segment = nextDot < 0 ? key.substring(start) : key.substring(start, nextDot);
            if (segment.isEmpty()) {
                return Optional.empty();
            }
            current = resolveModelProperty(current, segment).orElse(null);
            if (current == null) {
                return Optional.empty();
            }
            if (nextDot < 0) {
                return Optional.of(current);
            }
            start = nextDot + 1;
        }
        return Optional.empty();
    }

    private static Optional<Object> resolveModelProperty(@Nullable Object target, String property) {
        if (target instanceof Feature feature) {
            return switch (property) {
                case "name" -> Optional.of(feature.name());
                case "id" -> Optional.of(feature.id());
                case "language" -> Optional.of(feature.language());
                case "description" -> Optional.of(feature.description());
                case "tags" -> Optional.of(tagMap(feature.tags()));
                case "allTags" -> Optional.of(tagList(feature.tags()));
                default -> Optional.empty();
            };
        }
        if (target instanceof Rule rule) {
            return switch (property) {
                case "name" -> Optional.of(rule.name());
                case "id" -> Optional.of(rule.id());
                case "description" -> Optional.of(rule.description());
                case "tags" -> Optional.of(tagMap(rule.tags()));
                case "allTags" -> Optional.of(tagList(rule.tags()));
                default -> Optional.empty();
            };
        }
        if (target instanceof Scenario scenario) {
            return switch (property) {
                case "name" -> Optional.of(scenario.name());
                case "id" -> Optional.of(scenario.id());
                case "keyword" -> Optional.of(scenario.keyword());
                case "description" -> Optional.of(scenario.description());
                case "tags" -> Optional.of(tagMap(scenario.tags()));
                case "allTags" -> Optional.of(tagList(scenario.tags()));
                default -> Optional.empty();
            };
        }
        if (target instanceof Map<?, ?> map) {
            return Optional.ofNullable(map.get(property));
        }
        return Optional.empty();
    }

    private static Map<String, Map<String, Object>> tagMap(List<Tag> tags) {
        if (tags.isEmpty()) {
            return Map.of();
        }
        Map<String, Map<String, Object>> map = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        for (Tag tag : tags) {
            map.put(tag.nameWithoutPrefix(), tag.attributes());
        }
        return Collections.unmodifiableMap(map);
    }

    private static List<Map<String, Object>> tagList(List<Tag> tags) {
        if (tags.isEmpty()) {
            return List.of();
        }
        List<Map<String, Object>> list = new ArrayList<>(tags.size());
        for (Tag tag : tags) {
            list.add(Map.of("name", tag.nameWithoutPrefix(), "attributes", tag.attributes()));
        }
        return Collections.unmodifiableList(list);
    }

    private @Nullable Object attribute(Object value, ExpressionContext context) {
        return switch (value) {
            case String text -> value(text, context);
            case List<?> list -> {
                List<Object> items = new ArrayList<>(list.size());
                for (Object item : list) {
                    Object resolved = attribute(item, context);
                    if (resolved != null) {
                        items.add(resolved);
                    }
                }
                yield Collections.unmodifiableList(items);
            }
            case Map<?, ?> map -> resolveMap(map, context);
            default -> value;
        };
    }

    private Map<String, Object> resolveMap(Map<?, ?> map, ExpressionContext context) {
        if (map.isEmpty()) {
            return Map.of();
        }
        Map<String, Object> resolved = new LinkedHashMap<>(map.size());
        map.forEach((key, val) -> {
            if (key != null && val != null) {
                Object entry = attribute(val, context);
                if (entry != null) {
                    resolved.put(String.valueOf(key), entry);
                }
            }
        });
        return resolved.isEmpty() ? Map.of() : Collections.unmodifiableMap(resolved);
    }

    private Rule rule(Rule rule, ExpressionContext context) {
        Rule named = named(rule, context);
        ExpressionContext inRule = scope(context, "rule", named);
        Rule.Builder resolved = named.toBuilder().tags(tags(rule.tags(), inRule));
        if (rule.background() != null) {
            resolved.background(background(rule.background(), inRule));
        }
        return resolved.scenarios(rule.scenarios().stream().map(scenario -> scenario(scenario, inRule)).toList())
                .build();
    }

    private Scenario scenario(Scenario scenario, ExpressionContext context) {
        Scenario named = named(scenario, context);
        ExpressionContext inScenario = scope(context, "scenario", named);
        return named.toBuilder()
                .tags(tags(scenario.tags(), inScenario))
                .steps(scenario.steps().stream().map(step -> resolve(step, inScenario)).toList())
                .examples(scenario.examples().stream().map(ex -> examples(ex, inScenario)).toList())
                .build();
    }

    private Feature named(Feature feature, ExpressionContext context) {
        return feature.toBuilder().name(resolve(feature.name(), context)).build();
    }

    private Rule named(Rule rule, ExpressionContext context) {
        return rule.toBuilder().name(resolve(rule.name(), context)).build();
    }

    private Scenario named(Scenario scenario, ExpressionContext context) {
        return scenario.toBuilder().name(resolve(scenario.name(), context)).build();
    }

    private Background background(Background background, ExpressionContext context) {
        return background.toBuilder()
                .name(resolve(background.name(), context))
                .steps(background.steps().stream().map(step -> resolve(step, context)).toList())
                .build();
    }

    private Examples examples(Examples examples, ExpressionContext context) {
        return examples.toBuilder()
                .name(resolve(examples.name(), context))
                .tags(tags(examples.tags(), context))
                .rows(cells(examples.rows(), context))
                .rowLocations(examples.rowLocations())
                .build();
    }

    private List<Tag> tags(List<Tag> tags, ExpressionContext context) {
        return tags.stream().map(tag -> resolve(tag, context)).toList();
    }

    private List<List<String>> cells(List<List<String>> rows, ExpressionContext context) {
        List<List<String>> resolved = new ArrayList<>(rows.size());
        for (List<String> row : rows) {
            resolved.add(row.stream().map(cell -> resolve(cell, context)).toList());
        }
        return resolved;
    }

    private static ExpressionContext scope(ExpressionContext parent, String name, Object element) {
        return new ExpressionContext() {
            @Override
            public Optional<Object> variable(String candidate) {
                if (name.equals(candidate)) {
                    return Optional.of(element);
                }
                return parent.variable(candidate);
            }

            @Override
            public Optional<Object> bean(String candidate) {
                return parent.bean(candidate);
            }

            @Override
            public boolean restricted() {
                return parent.restricted();
            }
        };
    }
}
