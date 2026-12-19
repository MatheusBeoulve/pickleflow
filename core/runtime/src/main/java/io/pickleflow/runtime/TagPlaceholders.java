package io.pickleflow.runtime;

import io.pickleflow.gherkin.model.Examples;
import io.pickleflow.gherkin.model.Feature;
import io.pickleflow.gherkin.model.Rule;
import io.pickleflow.gherkin.model.Scenario;
import io.pickleflow.gherkin.model.Tag;
import io.pickleflow.gherkin.model.ValueSpan;
import io.pickleflow.gherkin.model.ValueSyntax;
import io.pickleflow.platform.api.Resolver;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Reads the configuration placeholders written in tag values ({@code @Retry(maxAttempts = "${retries}")}) once, when
 * the run starts, so that validation, glue filters, policies, configurers and the run's selection all see the same
 * value.
 *
 * <p>A value is resolved only when every placeholder in it reads the configuration and resolves. A value holding an
 * expression ({@code #{...}}), a placeholder reading an element of the run ({@code ${scenario.name}}) or one the
 * configuration does not give is left as written: it is read when the scope runs, and filters see it as written.</p>
 */
final class TagPlaceholders {

    /** The variables an element of the run binds, unknown before it runs. */
    private static final Set<String> ELEMENT_VARIABLES = Set.of("feature", "rule", "scenario");

    private final Resolver resolver;
    private final ValueSyntax syntax;

    /**
     * @param resolver reads placeholders against the run's configuration, outside any element
     * @param syntax   the placeholder and expression syntax
     */
    TagPlaceholders(Resolver resolver, ValueSyntax syntax) {
        this.resolver = Objects.requireNonNull(resolver, "resolver");
        this.syntax = Objects.requireNonNull(syntax, "syntax");
    }

    /** {@code features} with their tags' configuration placeholders read. */
    List<Feature> resolve(List<Feature> features) {
        return features.stream().map(this::feature).toList();
    }

    private Feature feature(Feature feature) {
        return new Feature(feature.language(), feature.extended(), feature.name(), feature.description(),
                tags(feature.tags()), feature.background(), feature.scenarios().stream().map(this::scenario).toList(),
                feature.rules().stream().map(this::rule).toList(), feature.comments(), feature.sourceUri(),
                feature.line(), feature.column());
    }

    private Rule rule(Rule rule) {
        return new Rule(rule.name(), rule.description(), tags(rule.tags()), rule.background(),
                rule.scenarios().stream().map(this::scenario).toList(), rule.sourceUri(), rule.line(), rule.column());
    }

    private Scenario scenario(Scenario scenario) {
        return new Scenario(scenario.name(), scenario.description(), tags(scenario.tags()), scenario.steps(),
                scenario.examples().stream().map(this::examples).toList(), scenario.sourceUri(), scenario.line(),
                scenario.column(), scenario.origin());
    }

    private Examples examples(Examples examples) {
        return new Examples(examples.name(), examples.description(), tags(examples.tags()), examples.headers(),
                examples.rows(), examples.rowLocations(), examples.sourceUri(), examples.line(), examples.column());
    }

    private List<Tag> tags(List<Tag> tags) {
        List<Tag> read = new ArrayList<>(tags.size());
        for (Tag tag : tags) {
            read.add(tag(tag));
        }
        return read;
    }

    private Tag tag(Tag tag) {
        Map<String, Object> attributes = new LinkedHashMap<>();
        boolean changed = false;
        for (Map.Entry<String, Object> attribute : tag.attributes().entrySet()) {
            Object value = value(attribute.getValue());
            changed |= !Objects.equals(value, attribute.getValue());
            attributes.put(attribute.getKey(), value);
        }
        return changed ? new Tag(tag.name(), attributes, tag.line(), tag.column()) : tag;
    }

    /** A list's or map's element read; a null one, as data from outside may hold, stays null. */
    private @Nullable Object element(@Nullable Object item) {
        return item == null ? null : value(item);
    }

    /** The value read, or {@code value} itself when nothing in it is read now. */
    private Object value(Object value) {
        return switch (value) {
            case String text -> text(text);
            case List<?> list -> {
                List<@Nullable Object> read = new ArrayList<>(list.size());
                boolean changed = false;
                for (Object item : list) {
                    Object itemRead = element(item);
                    changed |= !Objects.equals(itemRead, item);
                    read.add(itemRead);
                }
                yield changed ? read : value;
            }
            case Map<?, ?> map -> {
                Map<String, @Nullable Object> read = new LinkedHashMap<>();
                boolean changed = false;
                for (Map.Entry<?, ?> entry : map.entrySet()) {
                    Object item = entry.getValue();
                    Object itemRead = element(item);
                    changed |= !Objects.equals(itemRead, item);
                    read.put(String.valueOf(entry.getKey()), itemRead);
                }
                yield changed ? read : value;
            }
            default -> value;
        };
    }

    private Object text(String text) {
        List<ValueSpan> spans = syntax.find(text);
        if (spans.isEmpty() || !spans.stream().allMatch(this::readsConfiguration)) {
            return text;
        }
        Object read = resolver.value(text);
        if (read == null || (read instanceof String resolved && !syntax.find(resolved).isEmpty())) {
            // the configuration does not give it: it is read when the scope runs
            return text;
        }
        return read;
    }

    private boolean readsConfiguration(ValueSpan span) {
        if (span.kind() != ValueSpan.Kind.PLACEHOLDER || !span.closed()) {
            return false;
        }
        String key = span.key(syntax);
        int dot = key.indexOf('.');
        return !ELEMENT_VARIABLES.contains(dot < 0 ? key : key.substring(0, dot));
    }
}
