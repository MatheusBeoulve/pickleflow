package io.github.pickleflow.glue.rules.internal;

import io.github.pickleflow.annotation.api.AnnotationModel;
import io.github.pickleflow.annotation.api.ComposedAnnotations;
import io.github.pickleflow.gherkin.model.query.Queries;
import io.github.pickleflow.gherkin.model.query.QuerySyntaxException;
import io.github.pickleflow.gherkin.model.query.QueryText;
import io.github.pickleflow.gherkin.model.tag.TagAttribute;
import io.github.pickleflow.gherkin.model.tag.TagType;
import io.github.pickleflow.gherkin.model.tag.TagValues;
import io.github.pickleflow.glue.model.api.GlueBackend;
import io.github.pickleflow.glue.model.api.JvmProblem;
import io.github.pickleflow.glue.model.api.JvmType;
import io.github.pickleflow.glue.model.api.Unresolved;
import io.github.pickleflow.glue.rules.JvmTypes;
import io.github.pickleflow.platform.api.GlueFilter;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import static io.github.pickleflow.glue.rules.GlueReader.QUERY;
import static io.github.pickleflow.glue.rules.GlueReader.WHERE;

/**
 * Reads where glue applies: the {@code @Where} queries and the tag conditions written on a method, its classes and
 * its package, or on a tag; and checks the annotations composing {@code @Where}.
 *
 * @param <C> what stands for a class
 * @param <M> what stands for a method
 * @param <A> what stands for an annotation
 */
public final class WhereFilters<C, M, A> {

    /**
     * Where glue applies.
     *
     * @param data   the queries and tag conditions
     * @param where  them as one query, as a step shows it
     * @param failed whether some were not read: the glue is then left out
     */
    record Filter(GlueFilter data, String where, boolean failed) {}

    private final Reading<C, M, A> reading;
    private final GlueBackend<C, M, A> backend;

    public WhereFilters(Reading<C, M, A> reading) {
        this.reading = reading;
        this.backend = reading.backend();
    }

    /** Where a method applies, or the class {@code owner} when {@code method} is {@code null}. */
    Filter filter(C owner, @Nullable M method) {
        List<String> queries = new ArrayList<>();
        List<GlueFilter.TagCondition> tags = new ArrayList<>();
        List<String> whereParts = new ArrayList<>();
        boolean failed = method != null
                && !conditions(owner, method, backend.annotations(method), queries, tags, whereParts);
        for (C current = owner; current != null; current = backend.enclosingClass(current)) {
            failed |= !conditions(current, null, backend.directAnnotations(current), queries, tags, whereParts);
        }
        failed |= !conditions(owner, null, backend.packageAnnotations(owner), queries, tags, whereParts);
        if (queries.isEmpty() && tags.isEmpty()) {
            return new Filter(GlueFilter.NONE, "", failed);
        }
        return new Filter(new GlueFilter(queries, tags), QueryText.andAll(whereParts), failed);
    }

    /** Where the behavior of a tag applies, by the annotations on the tag alone. */
    Filter tagFilter(C tag) {
        List<String> queries = new ArrayList<>();
        List<GlueFilter.TagCondition> tags = new ArrayList<>();
        List<String> whereParts = new ArrayList<>();
        boolean failed = !conditions(tag, null, backend.directAnnotations(tag), queries, tags, whereParts);
        if (queries.isEmpty() && tags.isEmpty()) {
            return new Filter(GlueFilter.NONE, "", failed);
        }
        return new Filter(new GlueFilter(queries, tags), QueryText.andAll(whereParts), failed);
    }

    /**
     * Adds the {@code @Where} queries and tag conditions of {@code annotations} to the lists.
     *
     * @return whether all of them were read; a value the backend cannot evaluate fails them without a problem
     */
    private boolean conditions(C owner, @Nullable M method, List<A> annotations, List<String> queries,
                               List<GlueFilter.TagCondition> tags, List<String> whereParts) {
        boolean read = true;
        for (A annotation : annotations) {
            for (Object query : whereQueries(annotation)) {
                if (!(query instanceof String text)) {
                    read = false;
                    continue;
                }
                try {
                    Queries.parse(text);
                    queries.add(text);
                    String parenthesized = QueryText.parenthesize(text);
                    if (!parenthesized.isEmpty()) {
                        whereParts.add(parenthesized);
                    }
                } catch (QuerySyntaxException e) {
                    reading.report(JvmProblem.WHERE_INVALID, owner, method,
                            "@Where(\"" + text + "\") cannot be read: " + e.getMessage(), Map.of(QUERY, text));
                    read = false;
                }
            }
            if (backend.annotationName(annotation).equals(WHERE)) {
                continue;
            }
            C annotationType = backend.annotationType(annotation);
            TagType tagType = annotationType == null ? null : reading.tagType(annotationType);
            if (tagType != null) {
                Map<String, Object> explicitByName = new LinkedHashMap<>();
                for (Map.Entry<String, Object> entry : backend.explicitValues(annotation).entrySet()) {
                    TagAttribute attribute = tagType.attribute(entry.getKey()).orElse(null);
                    if (attribute == null) {
                        continue;
                    }
                    if (AnnotationValues.containsUnresolved(entry.getValue())) {
                        read = false;
                        continue;
                    }
                    try {
                        explicitByName.put(attribute.name(),
                                TagValues.plain(filterPlain(entry.getValue()), attribute.type()));
                    } catch (RuntimeException e) {
                        reading.report(JvmProblem.WHERE_INVALID, owner, method,
                                "@" + tagType.name() + "'s '" + entry.getKey() + "' cannot be read: "
                                + e.getMessage());
                        read = false;
                    }
                }
                tags.add(new GlueFilter.TagCondition(tagType, explicitByName));
                whereParts.add(QueryText.tagQuery(tagType, explicitByName));
            }
        }
        return read;
    }

    /** A tag attribute value as filters match it: a class by its canonical name, a nested annotation as its map. */
    private Object filterPlain(Object value) {
        if (value instanceof JvmType type) {
            return JvmTypes.erased(type);
        }
        if (value instanceof List<?> list) {
            List<Object> items = new ArrayList<>(list.size());
            for (Object item : list) {
                items.add(filterPlain(Objects.requireNonNull(item)));
            }
            return items;
        }
        A nested = backend.nested(value);
        if (nested != null) {
            Map<String, Object> entries = new LinkedHashMap<>();
            for (Map.Entry<String, Object> entry : backend.explicitValues(nested).entrySet()) {
                entries.put(entry.getKey(), filterPlain(entry.getValue()));
            }
            return entries;
        }
        return value;
    }

    /** @return the first of {@code annotations} that is or composes a {@code @Where}, or {@code null} */
    @Nullable A firstWhere(List<A> annotations) {
        for (A annotation : annotations) {
            if (!whereQueries(annotation).isEmpty()) {
                return annotation;
            }
        }
        return null;
    }

    /** The {@code value}s of the {@code @Where}s {@code annotation} is or composes: strings, or unresolved values. */
    private List<Object> whereQueries(A annotation) {
        List<A> found = new ArrayList<>();
        ComposedAnnotations.collectTargetAnnotations(backend, annotation, WHERE, found);
        List<Object> queries = new ArrayList<>(found.size());
        for (A where : found) {
            Object value = backend.annotationValues(where).get("value");
            if (value instanceof String || value instanceof Unresolved) {
                queries.add(value);
            }
        }
        return queries;
    }

    /**
     * Reports the members of an annotation composing {@code @Where} that stand for its {@code value} without a
     * default: the annotation could not be written without one.
     */
    public void validateWhereAliases(C type) {
        if (!metaAnnotatedWithWhere(type, new HashSet<>())) {
            return;
        }
        for (AnnotationModel.Member member : backend.attributes(type)) {
            AnnotationModel.AliasMeta alias = member.aliasFor();
            if (alias == null || !WHERE.equals(alias.targetAnnotation())) {
                continue;
            }
            String target = alias.targetAttribute().isEmpty() ? member.name() : alias.targetAttribute();
            if ("value".equals(target) && !member.hasDefault()) {
                M method = backend.methods(type).stream()
                        .filter(candidate -> backend.name(candidate).equals(member.name()))
                        .findFirst()
                        .orElse(null);
                reading.report(JvmProblem.WHERE_MEMBER_DEFAULT_MISSING, type, method,
                        "@" + backend.simpleName(type) + "." + member.name()
                        + "() overrides @Where.value() and must declare a default");
            }
        }
    }

    private boolean metaAnnotatedWithWhere(C type, Set<String> seen) {
        if (!seen.add(backend.binaryName(type))) {
            return false;
        }
        for (A annotation : backend.directAnnotations(type)) {
            String name = backend.annotationName(annotation);
            if (WHERE.equals(name)) {
                return true;
            }
            if (name.startsWith("java.lang.annotation.")) {
                continue;
            }
            C annotationType = backend.annotationType(annotation);
            if (annotationType != null && metaAnnotatedWithWhere(annotationType, seen)) {
                return true;
            }
        }
        return false;
    }
}
