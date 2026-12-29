package io.github.pickleflow.glue.rules.internal;

import io.github.pickleflow.glue.model.api.ClassKind;
import io.github.pickleflow.glue.model.api.Configurer;
import io.github.pickleflow.glue.model.api.DialectConfigurer;
import io.github.pickleflow.glue.model.api.GlueBackend;
import io.github.pickleflow.glue.model.api.GlueDialect;
import io.github.pickleflow.glue.model.api.JvmProblem;
import io.github.pickleflow.glue.model.api.JvmType;
import io.github.pickleflow.glue.rules.JvmTypes;
import io.github.pickleflow.platform.api.GlueFilter;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import static io.github.pickleflow.glue.rules.GlueReader.CONFIGURED_BY;
import static io.github.pickleflow.glue.rules.GlueReader.CONFIGURER;
import static io.github.pickleflow.glue.rules.GlueReader.CONTEXT_CONFIGURER;

/**
 * Reads the configurers: those {@code @ConfiguredBy} names, directly or composed, on a class, a method or a tag, and
 * those the dialects bind to a class; and checks that one context applies to every scenario at most.
 *
 * @param <C> what stands for a class
 * @param <M> what stands for a method
 * @param <A> what stands for an annotation
 */
public final class ConfigurerReader<C, M, A> {

    private final Reading<C, M, A> reading;
    private final GlueMembers<C, M, A> members;
    private final WhereFilters<C, M, A> filters;
    private final ContextAnnotationRules<C, M, A> contextRules;
    private final GlueBackend<C, M, A> backend;

    public ConfigurerReader(Reading<C, M, A> reading, GlueMembers<C, M, A> members, WhereFilters<C, M, A> filters,
                     ContextAnnotationRules<C, M, A> contextRules) {
        this.reading = reading;
        this.members = members;
        this.filters = filters;
        this.contextRules = contextRules;
        this.backend = reading.backend();
    }

    /** The configurers on the classes and methods of {@code glueTypes}, and those the dialects bind to them. */
    public List<Configurer<C>> readConfigured(List<C> glueTypes) {
        List<Configurer<C>> configured = new ArrayList<>();
        for (C type : glueTypes) {
            if (backend.kind(type) == ClassKind.ANNOTATION || !reading.visible(type)) {
                continue;
            }
            addConfigured(type, null, backend.directAnnotations(type), configured);
            for (M method : members.declaredMethods(type)) {
                addConfigured(type, method, backend.annotations(method), configured);
            }
            for (GlueDialect dialect : reading.dialects()) {
                for (DialectConfigurer bound : dialect.configurers(reading.context(dialect), type)) {
                    configured.add(dialectConfigurer(dialect, type, bound));
                }
            }
        }
        return configured;
    }

    /**
     * What {@code dialect} binds to {@code subject}: a configurer made with the class, for every scenario.
     *
     * @throws IllegalStateException if the dialect names a class that is not a public, concrete configurer with a
     *                               public constructor taking a {@link Class}: a dialect names its own configurers,
     *                               and reports one missing from the class path itself
     */
    private Configurer<C> dialectConfigurer(GlueDialect dialect, C subject, DialectConfigurer bound) {
        C impl = backend.resolve(bound.implementation());
        if (impl == null || !members.instantiableFromAnywhere(impl)
                || !members.isAssignableTo(bound.implementation(), CONFIGURER)
                || !members.hasPublicConstructor(impl, "java.lang.Class")) {
            throw new IllegalStateException("The " + dialect.id() + " dialect binds " + bound.implementation()
                    + " to " + backend.binaryName(subject) + ", which is not a public, concrete Configurer with a "
                    + "public constructor taking a Class");
        }
        return new Configurer<>(impl, bound.order(), GlueFilter.NONE, false, subject);
    }

    private void addConfigured(C owner, @Nullable M method, List<A> annotations, List<Configurer<C>> configured) {
        List<A> found = configuredByAnnotations(annotations);
        if (found.isEmpty()) {
            return;
        }
        WhereFilters.Filter filter = filters.filter(owner, method);
        if (!filter.failed()) {
            configured.addAll(configurers(owner, method, null, method == null ? owner : null, found, filter.data()));
        }
    }

    /** The {@code @ConfiguredBy}s of {@code annotations}: written, repeated, or composed by an annotation no tag. */
    List<A> configuredByAnnotations(List<A> annotations) {
        List<A> found = new ArrayList<>();
        collectConfiguredBy(annotations, found, new HashSet<>());
        return found;
    }

    private void collectConfiguredBy(List<A> annotations, List<A> found, Set<String> seen) {
        for (A annotation : annotations) {
            String name = backend.annotationName(annotation);
            if (name.equals(CONFIGURED_BY)) {
                found.add(annotation);
            } else if (name.equals(CONFIGURED_BY + ".List") || name.equals(CONFIGURED_BY + "$List")) {
                found.addAll(backend.repeatedAnnotations(annotation));
            } else if (!name.startsWith("java.lang.annotation.") && seen.add(name)) {
                C composed = backend.annotationType(annotation);
                if (composed != null && reading.tagType(composed) == null) {
                    collectConfiguredBy(backend.directAnnotations(composed), found, seen);
                }
            }
        }
    }

    /**
     * The configurers {@code found} names: made from {@code tag} when it is given and they take it, else with
     * {@code onClass}, the class carrying them, when it is given and they take a {@link Class}, else by their public
     * no-argument constructor.
     */
    List<Configurer<C>> configurers(C whereOwner, @Nullable M whereMethod, @Nullable C tag,
                                    @Nullable C onClass, List<A> found, GlueFilter filter) {
        List<Configurer<C>> result = new ArrayList<>();
        for (A annotation : found) {
            Map<String, Object> values = backend.annotationValues(annotation);
            if (AnnotationValues.unresolved(values)) {
                continue;
            }
            if (!(values.get("value") instanceof JvmType implType) || implType.kind() != JvmType.Kind.CLASS) {
                reading.report(JvmProblem.CONFIGURED_BY_CLASS_MISSING, whereOwner, whereMethod,
                        "@ConfiguredBy names no class");
                continue;
            }
            C impl = backend.resolve(implType.name());
            boolean takesTag = tag != null && impl != null
                    && members.hasPublicConstructor(impl, backend.binaryName(tag));
            boolean takesClass = tag == null && onClass != null && impl != null
                    && members.hasPublicConstructor(impl, "java.lang.Class");
            boolean noArgs = impl != null && members.hasPublicNoArgConstructor(impl);
            boolean constructible = takesTag || takesClass || noArgs;
            if (impl == null || !members.instantiableFromAnywhere(impl)
                    || !members.isAssignableTo(implType.name(), CONFIGURER) || !constructible) {
                reading.report(JvmProblem.CONFIGURED_BY_CLASS_INVALID, whereOwner, whereMethod,
                        "@ConfiguredBy(" + JvmTypes.simple(implType) + ".class) needs a public, concrete Configurer "
                        + "class");
                continue;
            }
            int order = values.get("order") instanceof Integer value ? value : 0;
            if (takesClass) {
                contextRules.keep(values, Objects.requireNonNull(onClass), impl);
            }
            result.add(new Configurer<C>(impl, order, filter, takesTag, takesClass ? onClass : null));
        }
        return result;
    }

    /**
     * Reports the context configurers applying to every scenario when there is more than one: a scenario has one
     * context, and a narrowed one only wins over those that apply everywhere. Two narrowed ones are found where a
     * scenario both match, when the run builds its tree.
     */
    public void checkContexts(List<Configurer<C>> configurers) {
        List<Configurer<C>> everywhere = configurers.stream()
                .filter(configurer -> configurer.filter().equals(GlueFilter.NONE))
                .filter(configurer -> members.isAssignableTo(backend.binaryName(configurer.implementation()),
                        CONTEXT_CONFIGURER))
                .toList();
        if (everywhere.size() < 2) {
            return;
        }
        List<String> names = everywhere.stream().map(this::contextName).sorted().toList();
        for (Configurer<C> configurer : everywhere) {
            C subject = configurer.subject();
            reading.report(JvmProblem.CONTEXT_CONFIGURER_AMBIGUOUS,
                    subject != null ? subject : configurer.implementation(), null,
                    "every scenario gets its context from one configurer, and " + names.size()
                            + " apply to every scenario: " + String.join(", ", names)
                            + "; narrow all but one with @Where");
        }
    }

    /** A context configurer as a problem names it: the class it is made with, else its own. */
    private String contextName(Configurer<C> configurer) {
        C subject = configurer.subject();
        return subject != null ? backend.simpleName(subject) + " (" + backend.simpleName(configurer.implementation())
                + ")" : backend.simpleName(configurer.implementation());
    }
}
