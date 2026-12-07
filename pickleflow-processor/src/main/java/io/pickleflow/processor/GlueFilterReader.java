package io.pickleflow.processor;

import io.pickleflow.gherkin.model.Tag;
import io.pickleflow.gherkin.model.query.Queries;
import io.pickleflow.gherkin.model.query.QueryExpression;
import io.pickleflow.gherkin.model.query.QuerySyntaxException;
import io.pickleflow.gherkin.model.query.QueryText;
import io.pickleflow.gherkin.model.tag.TagAttribute;
import io.pickleflow.gherkin.model.tag.TagType;
import io.pickleflow.gherkin.model.tag.TagTypeReader;
import io.pickleflow.gherkin.model.tag.TagValues;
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
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;

/**
 * Reads {@code @Where} and {@code @Meta} tag narrowing conditions on step and around methods, their enclosing types,
 * and their package, building both runtime {@link QueryExpression} predicates and editor-facing Query Language text.
 */
final class GlueFilterReader {

    /** A filter, its Query Language text, or whether one of its expressions could not be read. */
    record Filter(@Nullable QueryExpression expression, String where, boolean failed) {}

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
    Filter filter(TypeElement owner, ExecutableElement method) {
        List<QueryExpression> expressions = new ArrayList<>();
        List<String> whereParts = new ArrayList<>();
        boolean failed = !conditions(method, expressions, whereParts);
        for (Element enclosing = owner; enclosing instanceof TypeElement type;
             enclosing = enclosing.getEnclosingElement()) {
            failed |= !conditions(type, expressions, whereParts);
        }
        PackageElement pkg = elements.getPackageOf(owner);
        if (pkg != null) {
            failed |= !conditions(pkg, expressions, whereParts);
        }
        if (expressions.isEmpty()) {
            return new Filter(null, "", failed);
        }
        List<QueryExpression> all = List.copyOf(expressions);
        return new Filter(target -> all.stream().allMatch(expression -> expression.matches(target)),
                QueryText.andAll(whereParts), failed);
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
    private boolean conditions(Element element, List<QueryExpression> expressions, List<String> whereParts) {
        boolean read = true;
        for (AnnotationMirror annotation : element.getAnnotationMirrors()) {
            TypeElement type = (TypeElement) annotation.getAnnotationType().asElement();
            for (String query : whereQueries(annotation)) {
                try {
                    expressions.add(Queries.parse(query));
                    String parenthesized = QueryText.parenthesize(query);
                    if (!parenthesized.isEmpty()) {
                        whereParts.add(parenthesized);
                    }
                } catch (QuerySyntaxException e) {
                    diagnostics.report(element, "@Where(\"" + query + "\") cannot be read: " + e.getMessage());
                    read = false;
                }
            }
            TagType tagType = !type.getQualifiedName().contentEquals(GlueReader.WHERE) ? tagTypes.apply(type) : null;
            if (tagType != null) {
                Set<String> names = new HashSet<>();
                for (String name : tagType.names()) {
                    names.add(name.toLowerCase(Locale.ROOT));
                }
                Map<TagAttribute, Object> expected = expectedAttributes(element, annotation, tagType);
                if (expected == null) {
                    read = false;
                } else {
                    expressions.add(target -> target.tags().stream()
                            .anyMatch(tag -> matchesTag(tag, names, tagType, expected)));
                    Map<String, Object> explicitByName = new LinkedHashMap<>();
                    expected.forEach((attribute, val) -> explicitByName.put(attribute.name(), val));
                    whereParts.add(QueryText.tagQuery(tagType, explicitByName));
                }
            }
        }
        return read;
    }

    private List<String> whereQueries(AnnotationMirror annotation) {
        List<AnnotationMirror> found = new ArrayList<>();
        TagTypeReader.collectTargetAnnotations(annotations, annotation, GlueReader.WHERE, found);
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
                diagnostics.report(element, "@" + tagType.name() + "'s '" + name + "' cannot be read: "
                        + e.getMessage());
                return null;
            }
        }
        return expected;
    }

    private static boolean matchesTag(Tag tag, Set<String> names, TagType tagType,
                                      Map<TagAttribute, Object> expected) {
        if (!names.contains(tag.nameWithoutPrefix().toLowerCase(Locale.ROOT))) {
            return false;
        }
        for (Map.Entry<TagAttribute, Object> entry : expected.entrySet()) {
            TagAttribute attribute = entry.getKey();
            Object actual = actualAttribute(tag, tagType, attribute);
            if (actual == null || !Objects.deepEquals(entry.getValue(), actual)) {
                return false;
            }
        }
        return true;
    }

    private static @Nullable Object actualAttribute(Tag tag, TagType tagType, TagAttribute attribute) {
        Object raw = tag.attributes().get(attribute.name());
        if (raw == null && tagType.attributes().size() == 1) {
            raw = tag.attributes().get("value");
        }
        if (raw == null) {
            for (String alias : attribute.aliases()) {
                raw = tag.attributes().get(alias);
                if (raw != null) {
                    break;
                }
            }
        }
        if (raw == null) {
            return attribute.defaultValue();
        }
        try {
            return TagValues.plain(raw, attribute.type());
        } catch (RuntimeException e) {
            return null;
        }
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
