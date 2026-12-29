package io.github.pickleflow.glue.rules.internal;

import io.github.pickleflow.glue.model.api.GlueBackend;
import io.github.pickleflow.glue.model.api.JvmProblem;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.stream.Collectors;

import static io.github.pickleflow.glue.rules.internal.AnnotationValues.simpleName;
import static io.github.pickleflow.glue.rules.GlueReader.ANNOTATION;

/**
 * Where the annotations a scenario's context reads may be written, as {@code @ConfiguredBy} says: those it keeps to
 * the classes its configurers are made with ({@code exclusive}, {@code exclusiveOnClass}), and those that work only
 * on objects its framework makes ({@code unsupported}, unless a {@code managed} one marks the class).
 *
 * @param <C> what stands for a class
 * @param <M> what stands for a method
 * @param <A> what stands for an annotation
 */
public final class ContextAnnotationRules<C, M, A> {

    private final Reading<C, M, A> reading;
    private final GlueMembers<C, M, A> members;
    private final GlueBackend<C, M, A> backend;
    /**
     * The annotations {@code @ConfiguredBy(exclusive = ...)} keeps to the classes its configurers are made with, by
     * binary name, with those classes as problems name them, by binary name.
     */
    private final Map<String, Map<String, String>> exclusive = new TreeMap<>();
    /** The annotations {@code @ConfiguredBy(exclusiveOnClass = ...)} keeps so, where they annotate a class. */
    private final Map<String, Map<String, String>> exclusiveOnClass = new TreeMap<>();
    /**
     * The annotations {@code @ConfiguredBy(unsupported = ...)} names, by binary name, with the annotations marking a
     * class its framework makes, which may carry them, by simple name.
     */
    private final Map<String, Set<String>> unsupported = new TreeMap<>();
    /** The annotations {@code @ConfiguredBy(managed = ...)} names, by binary name, with their simple names. */
    private final Map<String, String> managed = new TreeMap<>();

    public ContextAnnotationRules(Reading<C, M, A> reading, GlueMembers<C, M, A> members) {
        this.reading = reading;
        this.members = members;
        this.backend = reading.backend();
    }

    /** Keeps what a {@code @ConfiguredBy} on {@code onClass}, whose configurer is {@code impl}, says of them. */
    void keep(Map<String, Object> configuredBy, C onClass, C impl) {
        keepExclusive(exclusive, configuredBy.get("exclusive"), onClass, impl);
        keepExclusive(exclusiveOnClass, configuredBy.get("exclusiveOnClass"), onClass, impl);
        keepUnsupported(configuredBy.get("unsupported"), configuredBy.get("managed"));
    }

    /** Keeps the annotations {@code names} lists to {@code onClass}, which {@code impl} is made with. */
    private void keepExclusive(Map<String, Map<String, String>> kept, @Nullable Object names, C onClass, C impl) {
        if (!(names instanceof List<?> listed)) {
            return;
        }
        for (Object name : listed) {
            if (name instanceof String annotation && !annotation.isBlank()) {
                kept.computeIfAbsent(annotation, k -> new TreeMap<>()).put(backend.binaryName(onClass),
                        backend.simpleName(onClass) + " (" + backend.simpleName(impl) + ")");
            }
        }
    }

    /** Keeps what {@code unsupported} names, which a class {@code managed} names marks may carry. */
    private void keepUnsupported(@Nullable Object names, @Nullable Object managedNames) {
        Set<String> marking = new TreeSet<>();
        if (managedNames instanceof List<?> listed) {
            for (Object name : listed) {
                if (name instanceof String annotation && !annotation.isBlank()) {
                    String simple = simpleName(annotation);
                    managed.put(annotation, simple);
                    marking.add(simple);
                }
            }
        }
        if (names instanceof List<?> listed) {
            for (Object name : listed) {
                if (name instanceof String annotation && !annotation.isBlank()) {
                    unsupported.computeIfAbsent(annotation, k -> new TreeSet<>()).addAll(marking);
                }
            }
        }
    }

    /**
     * Reports the glue of what is being read carrying, on itself, a field or a method, an annotation a configurer keeps
     * to the classes it is made with, or on itself one it keeps so where it annotates a class: such as a mock or a
     * context's properties, which a framework reads from the test class alone, and elsewhere would leave out of the
     * scenario's context.
     *
     * @param localGlue the classes of what is being read declaring steps, converters, hooks or observers
     */
    public void checkExclusive(Collection<C> localGlue) {
        if (exclusive.isEmpty() && exclusiveOnClass.isEmpty()) {
            return;
        }
        for (C type : localGlue) {
            List<A> onClass = new ArrayList<>(backend.directAnnotations(type));
            onClass.addAll(backend.fieldAnnotations(type));
            reportExclusive(type, null, onClass, false);
            reportExclusive(type, null, backend.directAnnotations(type), true);
            for (M method : members.declaredMethods(type)) {
                reportExclusive(type, method, backend.annotations(method), false);
            }
        }
    }

    /**
     * Reports the glue of what is being read carrying, on itself, a field or a method, an annotation that works only on
     * objects its framework makes, unless an annotation of its class marks it as one the framework makes.
     */
    public void checkUnsupported(Collection<C> localGlue) {
        if (unsupported.isEmpty()) {
            return;
        }
        for (C type : localGlue) {
            if (markedManaged(backend.directAnnotations(type), new HashSet<>())) {
                continue;
            }
            List<A> onClass = new ArrayList<>(backend.directAnnotations(type));
            onClass.addAll(backend.fieldAnnotations(type));
            reportUnsupported(type, null, onClass);
            for (M method : members.declaredMethods(type)) {
                reportUnsupported(type, method, backend.annotations(method));
            }
        }
    }

    private boolean markedManaged(List<A> annotations, Set<String> seen) {
        for (A annotation : annotations) {
            String name = backend.annotationName(annotation);
            if (managed.containsKey(name)) {
                return true;
            }
            if (!seen.add(name) || name.startsWith("java.lang.annotation.")) {
                continue;
            }
            C annotationType = backend.annotationType(annotation);
            if (annotationType != null && markedManaged(backend.directAnnotations(annotationType), seen)) {
                return true;
            }
        }
        return false;
    }

    private void reportUnsupported(C owner, @Nullable M method, List<A> annotations) {
        Set<String> reported = new HashSet<>();
        for (A annotation : annotations) {
            String directName = backend.annotationName(annotation);
            String foundName = findUnsupported(annotation, new HashSet<>());
            if (foundName == null || !reported.add(foundName)) {
                continue;
            }
            Set<String> marking = unsupported.get(foundName);
            String fix = marking == null || marking.isEmpty() ? "" : "; mark the class " + marking.stream()
                    .map(simple -> "@" + simple).collect(Collectors.joining(" or "))
                    + " to have the framework make it";
            String via = foundName.equals(directName) ? "" : " (via @" + simpleName(directName) + ")";
            reading.report(JvmProblem.UNSUPPORTED_ANNOTATION_ON_GLUE, owner, method, "@" + simpleName(foundName) + via
                    + " works only on objects the framework makes, which this glue is not" + fix,
                    Map.of(ANNOTATION, directName));
        }
    }

    private @Nullable String findUnsupported(A annotation, Set<String> seen) {
        String name = backend.annotationName(annotation);
        if (unsupported.containsKey(name)) {
            return name;
        }
        if (!seen.add(name) || name.startsWith("java.lang.annotation.")) {
            return null;
        }
        C annotationType = backend.annotationType(annotation);
        if (annotationType == null) {
            return null;
        }
        for (A meta : backend.directAnnotations(annotationType)) {
            String metaFound = findUnsupported(meta, seen);
            if (metaFound != null) {
                return metaFound;
            }
        }
        return null;
    }

    private void reportExclusive(C owner, @Nullable M method, List<A> annotations, boolean classOnly) {
        Set<String> reported = new HashSet<>();
        Map<String, Map<String, String>> table = classOnly ? exclusiveOnClass : exclusive;
        for (A annotation : annotations) {
            String name = backend.annotationName(annotation);
            Map<String, String> allowed = findKept(table, annotation, new HashSet<>());
            if (allowed == null || allowed.containsKey(backend.binaryName(owner)) || !reported.add(name)) {
                continue;
            }
            String simple = simpleName(name);
            reading.report(JvmProblem.EXCLUSIVE_ANNOTATION_MISPLACED, owner, method, "@" + simple
                    + " belongs only on " + String.join(", ", allowed.values())
                    + "; move it there so the scenario context reads it", Map.of(ANNOTATION, name));
        }
    }

    /**
     * The classes {@code annotation} is kept to by {@code kept}: as it is named there, or as an annotation it is
     * meta-annotated with is, such as a framework's test annotations sharing one meta-annotation.
     */
    private @Nullable Map<String, String> findKept(Map<String, Map<String, String>> kept, A annotation,
                                                   Set<String> seen) {
        String name = backend.annotationName(annotation);
        Map<String, String> found = kept.get(name);
        if (found != null || !seen.add(name) || name.startsWith("java.lang.annotation.")) {
            return found;
        }
        C annotationType = backend.annotationType(annotation);
        if (annotationType == null) {
            return null;
        }
        for (A meta : backend.directAnnotations(annotationType)) {
            Map<String, String> metaFound = findKept(kept, meta, seen);
            if (metaFound != null) {
                return metaFound;
            }
        }
        return null;
    }
}
