package io.pickleflow.processor;

import io.pickleflow.gherkin.model.annotation.ComposedAnnotations;
import io.pickleflow.gherkin.model.query.Queries;
import io.pickleflow.gherkin.model.query.QuerySyntaxException;
import io.pickleflow.gherkin.model.query.QueryText;
import io.pickleflow.gherkin.model.tag.TagAttribute;
import io.pickleflow.gherkin.model.tag.TagType;
import io.pickleflow.gherkin.model.tag.TagValues;
import io.pickleflow.platform.api.GlueFilter;
import io.pickleflow.runtime.binding.JvmProblem;
import org.jspecify.annotations.Nullable;

import javax.lang.model.element.AnnotationMirror;
import javax.lang.model.element.AnnotationValue;
import javax.lang.model.element.Element;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.PackageElement;
import javax.lang.model.element.TypeElement;
import javax.lang.model.element.VariableElement;
import javax.lang.model.type.TypeMirror;
import javax.lang.model.util.Elements;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * Reads {@code @Where} and {@code @Meta} tag narrowing conditions on step and around methods, their enclosing types,
 * and their package, as both the {@link GlueFilter} the runtime evaluates and editor-facing Query Language text.
 */
final class GlueFilterReader {

    /** A filter, as data, its Query Language text, or whether one of its conditions could not be read. */
    record Filter(GlueFilter data, String where, boolean failed) {}

    private final Elements elements;
    private final ElementAnnotations annotations;
    private final Function<TypeElement, @Nullable TagType> tagTypes;
    private final ElementAnnotations.Diagnostics diagnostics;

    GlueFilterReader(Elements elements,
                     ElementAnnotations annotations,
                     Function<TypeElement, @Nullable TagType> tagTypes,
                     ElementAnnotations.Diagnostics diagnostics) {
        this.elements = elements;
        this.annotations = annotations;
        this.tagTypes = tagTypes;
        this.diagnostics = diagnostics;
    }

    /**
     * The nodes {@code method}'s glue applies to: those matching every {@code @Where} expression (written directly or
     * through an annotation carrying one) and carrying every tag whose {@code @Meta} annotation is on the method, its
     * classes or its package.
     */
    Filter filter(TypeElement owner, @Nullable ExecutableElement method) {
        List<String> queries = new ArrayList<>();
        List<GlueFilter.TagCondition> tags = new ArrayList<>();
        List<String> whereParts = new ArrayList<>();
        boolean failed = method != null && !conditions(method, queries, tags, whereParts);
        for (Element enclosing = owner; enclosing instanceof TypeElement type;
             enclosing = enclosing.getEnclosingElement()) {
            failed |= !conditions(type, queries, tags, whereParts);
        }
        PackageElement pkg = elements.getPackageOf(owner);
        if (pkg != null) {
            failed |= !conditions(pkg, queries, tags, whereParts);
        }
        if (queries.isEmpty() && tags.isEmpty()) {
            return new Filter(GlueFilter.NONE, "", failed);
        }
        return new Filter(new GlueFilter(queries, tags), QueryText.andAll(whereParts), failed);
    }

    /**
     * The nodes the policy and configurers of {@code tag} apply to: those matching the {@code @Where} expressions and
     * tags on the tag annotation itself. Unlike glue, a tag does not take the filters of the types or package it is
     * declared in, which narrow the glue there, not the tags declared beside it.
     */
    Filter tagFilter(TypeElement tag) {
        List<String> queries = new ArrayList<>();
        List<GlueFilter.TagCondition> tags = new ArrayList<>();
        List<String> whereParts = new ArrayList<>();
        boolean failed = !conditions(tag, queries, tags, whereParts);
        if (queries.isEmpty() && tags.isEmpty()) {
            return new Filter(GlueFilter.NONE, "", failed);
        }
        return new Filter(new GlueFilter(queries, tags), QueryText.andAll(whereParts), failed);
    }

    boolean hasWhere(Element element) {
        for (AnnotationMirror annotation : element.getAnnotationMirrors()) {
            if (!whereQueries(annotation).isEmpty()) {
                return true;
            }
        }
        return false;
    }

    /** Adds the conditions of {@code element}'s annotations; whether all could be read. */
    private boolean conditions(Element element, List<String> queries, List<GlueFilter.TagCondition> tags,
                               List<String> whereParts) {
        boolean read = true;
        for (AnnotationMirror annotation : element.getAnnotationMirrors()) {
            TypeElement type = (TypeElement) annotation.getAnnotationType().asElement();
            for (String query : whereQueries(annotation)) {
                try {
                    Queries.parse(query);
                    queries.add(query);
                    String parenthesized = QueryText.parenthesize(query);
                    if (!parenthesized.isEmpty()) {
                        whereParts.add(parenthesized);
                    }
                } catch (QuerySyntaxException e) {
                    diagnostics.report(JvmProblem.WHERE_INVALID, element,
                            "@Where(\"" + query + "\") cannot be read: " + e.getMessage());
                    read = false;
                }
            }
            TagType tagType = !type.getQualifiedName().contentEquals(GlueReader.WHERE) ? tagTypes.apply(type) : null;
            if (tagType != null) {
                Map<TagAttribute, Object> expected = expectedAttributes(element, annotation, tagType);
                if (expected == null) {
                    read = false;
                } else {
                    Map<String, Object> explicitByName = new LinkedHashMap<>();
                    expected.forEach((attribute, val) -> explicitByName.put(attribute.name(), val));
                    tags.add(new GlueFilter.TagCondition(tagType, explicitByName));
                    whereParts.add(QueryText.tagQuery(tagType, explicitByName));
                }
            }
        }
        return read;
    }

    private List<String> whereQueries(AnnotationMirror annotation) {
        List<AnnotationMirror> found = new ArrayList<>();
        ComposedAnnotations.collectTargetAnnotations(annotations, annotation, GlueReader.WHERE, found);
        List<String> queries = new ArrayList<>(found.size());
        for (AnnotationMirror where : found) {
            if (annotations.values(where).get("value") instanceof String query) {
                queries.add(query);
            }
        }
        return queries;
    }

    private @Nullable Map<TagAttribute, Object> expectedAttributes(Element element, AnnotationMirror annotation,
                                                                   TagType tagType) {
        Map<TagAttribute, Object> expected = new LinkedHashMap<>();
        for (Map.Entry<? extends ExecutableElement, ? extends AnnotationValue> entry
                : annotation.getElementValues().entrySet()) {
            String name = entry.getKey().getSimpleName().toString();
            TagAttribute attribute = tagType.attribute(name).orElse(null);
            if (attribute == null) {
                continue;
            }
            try {
                expected.put(attribute, TagValues.plain(annotationPlain(entry.getValue()), attribute.type()));
            } catch (RuntimeException e) {
                diagnostics.report(JvmProblem.WHERE_INVALID, element, "@" + tagType.name() + "'s '" + name + "' cannot be read: "
                        + e.getMessage());
                return null;
            }
        }
        return expected;
    }

    private static Object annotationPlain(AnnotationValue value) {
        Object raw = value.getValue();
        if (raw instanceof AnnotationMirror nested) {
            Map<String, Object> entries = new LinkedHashMap<>();
            nested.getElementValues().forEach((method, nestedValue) ->
                    entries.put(method.getSimpleName().toString(), annotationPlain(nestedValue)));
            return entries;
        }
        if (raw instanceof TypeMirror mirror) {
            return ElementAnnotations.erased(mirror).replace('$', '.');
        }
        if (raw instanceof VariableElement constant) {
            return constant.getSimpleName().toString();
        }
        if (raw instanceof List<?> list) {
            List<Object> items = new ArrayList<>(list.size());
            for (Object item : list) {
                items.add(item instanceof AnnotationValue nested ? annotationPlain(nested) : item);
            }
            return items;
        }
        return raw;
    }
}
