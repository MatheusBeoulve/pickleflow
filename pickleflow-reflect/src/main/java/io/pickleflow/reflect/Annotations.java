package io.pickleflow.reflect;

import io.pickleflow.annotation.api.AliasFor;
import org.jspecify.annotations.Nullable;

import java.lang.annotation.Annotation;
import java.lang.annotation.Repeatable;
import java.lang.reflect.AnnotatedElement;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Predicate;

/**
 * Framework-agnostic reflection utilities for reading, discovering, merging, and synthesizing
 * annotations and transitive meta-annotations across elements, class hierarchies, and method hierarchies.
 *
 * <p><b>Hierarchy order:</b> class-level hierarchy lookups visit the class itself, its superclasses,
 * and then its interfaces breadth-first via {@link Reflections#typeHierarchy(Class)}.</p>
 *
 * <p><b>Lookup precedence:</b> a directly present annotation always wins; otherwise the nearest
 * meta-annotation wins, where nearness is the number of meta-annotation hops from the element and ties are
 * broken by declaration order. JDK built-in annotations (everything in {@code java.lang.annotation}, plus
 * {@link Deprecated}, {@link FunctionalInterface}, and {@link SafeVarargs}) are never traversed as
 * meta-annotation carriers.</p>
 *
 * <p><b>Merging:</b> {@code findMerged...} resolves {@link AliasFor @AliasFor} attributes (both
 * meta-annotation overrides and intra-annotation aliases). {@code findFilled...} combines multiple
 * annotations attribute by attribute.</p>
 *
 * @since 1.0.0
 */
public final class Annotations {

    private static final Set<Class<? extends Annotation>> BUILT_IN_ANNOTATIONS =
            Set.of(Deprecated.class, FunctionalInterface.class, SafeVarargs.class);

    private static final int MAX_PATHS = 64;

    private static final MetaPath[] NO_PATHS = new MetaPath[0];

    private static final ClassValue<Map<Class<? extends Annotation>, MetaPath[]>> PATHS =
            new ClassValue<>() {
                @Override
                protected Map<Class<? extends Annotation>, MetaPath[]> computeValue(Class<?> type) {
                    return new ConcurrentHashMap<>();
                }
            };

    /**
     * Merged lookups of classes and methods, kept per declaring class: their annotations never change, so the merge
     * (which may synthesize an instance) runs once per element and annotation type.
     */
    private static final ClassValue<Map<AnnotatedElement, Map<Class<?>, Optional<?>>>> MERGED =
            new ClassValue<>() {
                @Override
                protected Map<AnnotatedElement, Map<Class<?>, Optional<?>>> computeValue(Class<?> type) {
                    return new ConcurrentHashMap<>();
                }
            };

    private static final ClassValue<@Nullable Method> CONTAINER_VALUE = new ClassValue<>() {
        @Override
        protected @Nullable Method computeValue(Class<?> type) {
            return containerValueMethod(type);
        }
    };

    private Annotations() {}

    // ------------------------------------------------------------------------------------------------
    // Presence
    // ------------------------------------------------------------------------------------------------

    /**
     * Determines whether {@code element} is directly annotated or transitively meta-annotated with {@code annotationType}.
     *
     * @param element        annotated element to inspect
     * @param annotationType target annotation type
     * @return {@code true} if present or meta-present
     */
    public static boolean isAnnotated(AnnotatedElement element, Class<? extends Annotation> annotationType) {
        if (element == null || annotationType == null) {
            return false;
        }
        return findAnnotation(element, annotationType).isPresent();
    }

    /**
     * Determines whether {@code annotation} is of type {@code annotationType} or transitively meta-annotated with it.
     *
     * @param annotation     annotation instance to inspect
     * @param annotationType target annotation type
     * @return {@code true} if matching or meta-present
     */
    public static boolean isAnnotated(Annotation annotation, Class<? extends Annotation> annotationType) {
        if (annotation == null || annotationType == null) {
            return false;
        }
        if (annotationType.isInstance(annotation)) {
            return true;
        }
        return isAnnotated(annotation.annotationType(), annotationType);
    }

    // ------------------------------------------------------------------------------------------------
    // Plain lookup
    // ------------------------------------------------------------------------------------------------

    /**
     * Finds {@code annotationType} on {@code element}: directly present first, otherwise the nearest meta-annotation.
     *
     * @param element        element to inspect
     * @param annotationType target annotation type
     * @param <A>            annotation type
     * @return optional annotation instance
     */
    public static <A extends Annotation> Optional<A> findAnnotation(
            AnnotatedElement element, Class<A> annotationType) {
        if (element == null || annotationType == null) {
            return Optional.empty();
        }
        A direct = element.getAnnotation(annotationType);
        if (direct != null) {
            return Optional.of(direct);
        }
        Annotation[] annotations = element.getAnnotations();
        int nearest = nearestRoot(annotations, annotationType);
        if (nearest < 0) {
            return Optional.empty();
        }
        return Optional.of(annotationType.cast(
                pathsFor(annotations[nearest].annotationType(), annotationType)[0].target()));
    }

    /**
     * Finds {@code annotationType} on {@code annotation}, either directly or via meta-annotations.
     *
     * @param annotation     annotation instance to inspect
     * @param annotationType target annotation type
     * @param <A>            annotation type
     * @return optional annotation instance
     */
    @SuppressWarnings("unchecked")
    public static <A extends Annotation> Optional<A> findAnnotation(Annotation annotation, Class<A> annotationType) {
        if (annotation == null || annotationType == null) {
            return Optional.empty();
        }
        if (annotationType.isInstance(annotation)) {
            return Optional.of((A) annotation);
        }
        return findAnnotation(annotation.annotationType(), annotationType);
    }

    /**
     * Finds all annotations of {@code annotationType} on {@code element}: directly present (including repeatable
     * containers unwrapped) followed by those reachable via meta-annotations.
     *
     * @param element        element to inspect
     * @param annotationType target annotation type
     * @param <A>            annotation type
     * @return unmodifiable list of matching annotations
     */
    public static <A extends Annotation> List<A> findAllAnnotations(
            AnnotatedElement element, Class<A> annotationType) {
        if (element == null || annotationType == null) {
            return List.of();
        }
        List<A> result = new ArrayList<>(List.of(element.getAnnotationsByType(annotationType)));
        List<Candidate<A>> viaMeta = null;
        for (Annotation root : element.getAnnotations()) {
            for (MetaPath path : pathsFor(root.annotationType(), annotationType)) {
                if (viaMeta == null) {
                    viaMeta = new ArrayList<>();
                }
                viaMeta.add(new Candidate<>(path.distance, annotationType.cast(path.target())));
            }
        }
        if (viaMeta != null) {
            viaMeta.sort(Comparator.comparingInt(Candidate::distance));
            for (Candidate<A> candidate : viaMeta) {
                result.add(candidate.value());
            }
        }
        return result.isEmpty() ? List.of() : Collections.unmodifiableList(result);
    }

    /**
     * Finds the nearest annotation across the class, its superclasses, and its interfaces.
     *
     * @param type           class to inspect
     * @param annotationType target annotation type
     * @param <A>            annotation type
     * @return optional nearest match
     */
    public static <A extends Annotation> Optional<A> findAnnotationOnHierarchy(
            Class<?> type, Class<A> annotationType) {
        return findFirstOnElements(Reflections.typeHierarchy(type), annotationType, false);
    }

    /**
     * Finds the nearest annotation across the method and the methods it overrides or implements.
     *
     * @param method         method to inspect
     * @param annotationType target annotation type
     * @param <A>            annotation type
     * @return optional nearest match
     */
    public static <A extends Annotation> Optional<A> findAnnotationOnHierarchy(
            Method method, Class<A> annotationType) {
        return findFirstOnElements(Reflections.methodHierarchy(method), annotationType, false);
    }

    // ------------------------------------------------------------------------------------------------
    // Filtered lookup
    // ------------------------------------------------------------------------------------------------

    /**
     * Finds annotations on {@code element} whose annotation type matches {@code filter}, unwrapping repeatable
     * containers into their individual elements.
     *
     * @param element element to inspect
     * @param filter  annotation type predicate
     * @return unmodifiable list of matching annotations
     */
    public static List<Annotation> findAnnotations(
            AnnotatedElement element, Predicate<Class<? extends Annotation>> filter) {
        if (element == null || filter == null) {
            return List.of();
        }
        return filtered(element, false, filter);
    }

    /**
     * Finds all annotations present on {@code element} whose type is annotated or transitively meta-annotated
     * with {@code metaType} (e.g. discovering every {@code @Meta}-annotated tag or {@code @Step}-derived annotation).
     *
     * @param element  element to inspect
     * @param metaType required meta-annotation type
     * @return unmodifiable list of matching annotations
     */
    public static List<Annotation> findMetaAnnotated(
            AnnotatedElement element, Class<? extends Annotation> metaType) {
        if (metaType == null) {
            return List.of();
        }
        return findAnnotations(element, type -> isAnnotated(type, metaType));
    }

    /**
     * Finds annotations matching {@code filter} across the class hierarchy with closest-wins semantics unless
     * {@code accumulate} returns {@code true} for an annotation type.
     *
     * @param type       class to inspect
     * @param filter     annotation type predicate
     * @param accumulate predicate controlling whether occurrences from farther hierarchy levels are retained
     * @return unmodifiable list of matching annotations
     */
    public static List<Annotation> findAnnotationsOnHierarchy(
            Class<?> type,
            Predicate<Class<? extends Annotation>> filter,
            Predicate<Class<? extends Annotation>> accumulate) {
        if (type == null || filter == null) {
            return List.of();
        }
        return closestWins(Reflections.typeHierarchy(type), filter, accumulate);
    }

    /**
     * Finds annotations matching {@code filter} across the method override hierarchy with closest-wins semantics
     * unless {@code accumulate} returns {@code true} for an annotation type.
     *
     * @param method     method to inspect
     * @param filter     annotation type predicate
     * @param accumulate predicate controlling whether occurrences from farther hierarchy levels are retained
     * @return unmodifiable list of matching annotations
     */
    public static List<Annotation> findAnnotationsOnHierarchy(
            Method method,
            Predicate<Class<? extends Annotation>> filter,
            Predicate<Class<? extends Annotation>> accumulate) {
        if (method == null || filter == null) {
            return List.of();
        }
        return closestWins(Reflections.methodHierarchy(method), filter, accumulate);
    }

    // ------------------------------------------------------------------------------------------------
    // Merged lookup (@AliasFor aware)
    // ------------------------------------------------------------------------------------------------

    /**
     * Attribute-aware variant of {@link #findAnnotation(AnnotatedElement, Class)} resolving {@link AliasFor @AliasFor}.
     *
     * @param element        element to inspect
     * @param annotationType target annotation type
     * @param <A>            annotation type
     * @return optional merged annotation
     */
    @SuppressWarnings("unchecked")
    public static <A extends Annotation> Optional<A> findMergedAnnotation(
            AnnotatedElement element, Class<A> annotationType) {
        if (element == null || annotationType == null) {
            return Optional.empty();
        }
        Class<?> owner = element instanceof Class<?> type ? type : element instanceof Method method
                ? method.getDeclaringClass() : null;
        if (owner == null) {
            return mergeFrom(element, annotationType);
        }
        Map<Class<?>, Optional<?>> byType = MERGED.get(owner).computeIfAbsent(element, e -> new ConcurrentHashMap<>());
        Optional<?> known = byType.get(annotationType);
        if (known == null) {
            known = mergeFrom(element, annotationType);
            byType.putIfAbsent(annotationType, known);
        }
        return (Optional<A>) known;
    }

    private static <A extends Annotation> Optional<A> mergeFrom(AnnotatedElement element, Class<A> annotationType) {
        A direct = element.getAnnotation(annotationType);
        if (direct != null) {
            return Optional.of(AnnotationAttributes.of(annotationType).resolveAliases(direct));
        }
        Annotation[] annotations = element.getAnnotations();
        int nearest = nearestRoot(annotations, annotationType);
        if (nearest < 0) {
            return Optional.empty();
        }
        Annotation root = annotations[nearest];
        return Optional.of(pathsFor(root.annotationType(), annotationType)[0].plan().apply(root, annotationType));
    }

    /**
     * Attribute-aware variant of {@link #findAnnotation(Annotation, Class)} resolving {@link AliasFor @AliasFor}.
     *
     * @param annotation     annotation instance to inspect
     * @param annotationType target annotation type
     * @param <A>            annotation type
     * @return optional merged annotation
     */
    @SuppressWarnings("unchecked")
    public static <A extends Annotation> Optional<A> findMergedAnnotation(
            Annotation annotation, Class<A> annotationType) {
        if (annotation == null || annotationType == null) {
            return Optional.empty();
        }
        if (annotationType.isInstance(annotation)) {
            return Optional.of(AnnotationAttributes.of(annotationType).resolveAliases((A) annotation));
        }
        MetaPath[] paths = pathsFor(annotation.annotationType(), annotationType);
        return paths.length == 0 ? Optional.empty() : Optional.of(paths[0].plan().apply(annotation, annotationType));
    }

    /**
     * Finds all merged annotations of {@code annotationType} on {@code element}, nearest first.
     *
     * @param element        element to inspect
     * @param annotationType target annotation type
     * @param <A>            annotation type
     * @return unmodifiable list of merged annotations
     */
    public static <A extends Annotation> List<A> findAllMergedAnnotations(
            AnnotatedElement element, Class<A> annotationType) {
        if (element == null || annotationType == null) {
            return List.of();
        }
        AnnotationAttributes attributes = AnnotationAttributes.of(annotationType);
        List<A> result = new ArrayList<>();
        for (A direct : element.getAnnotationsByType(annotationType)) {
            result.add(attributes.resolveAliases(direct));
        }
        List<Candidate<A>> viaMeta = null;
        for (Annotation root : element.getAnnotations()) {
            for (MetaPath path : pathsFor(root.annotationType(), annotationType)) {
                if (viaMeta == null) {
                    viaMeta = new ArrayList<>();
                }
                viaMeta.add(new Candidate<>(path.distance, path.plan().apply(root, annotationType)));
            }
        }
        if (viaMeta != null) {
            viaMeta.sort(Comparator.comparingInt(Candidate::distance));
            for (Candidate<A> candidate : viaMeta) {
                result.add(candidate.value());
            }
        }
        return result.isEmpty() ? List.of() : Collections.unmodifiableList(result);
    }

    /**
     * Finds all merged annotations across the class, its superclasses, and its interfaces.
     *
     * @param type           class to inspect
     * @param annotationType target annotation type
     * @param <A>            annotation type
     * @return unmodifiable list of merged annotations
     */
    public static <A extends Annotation> List<A> findAllMergedAnnotationsOnHierarchy(
            Class<?> type, Class<A> annotationType) {
        return collectMerged(Reflections.typeHierarchy(type), annotationType);
    }

    /**
     * Finds all merged annotations across the method and the methods it overrides or implements.
     *
     * @param method         method to inspect
     * @param annotationType target annotation type
     * @param <A>            annotation type
     * @return unmodifiable list of merged annotations
     */
    public static <A extends Annotation> List<A> findAllMergedAnnotationsOnHierarchy(
            Method method, Class<A> annotationType) {
        return collectMerged(Reflections.methodHierarchy(method), annotationType);
    }

    /**
     * Finds the nearest merged annotation across the class, its superclasses, and its interfaces.
     *
     * @param type           class to inspect
     * @param annotationType target annotation type
     * @param <A>            annotation type
     * @return optional nearest merged annotation
     */
    public static <A extends Annotation> Optional<A> findMergedAnnotationOnHierarchy(
            Class<?> type, Class<A> annotationType) {
        return findFirstOnElements(Reflections.typeHierarchy(type), annotationType, true);
    }

    /**
     * Finds the nearest merged annotation across the method and the methods it overrides or implements.
     *
     * @param method         method to inspect
     * @param annotationType target annotation type
     * @param <A>            annotation type
     * @return optional nearest merged annotation
     */
    public static <A extends Annotation> Optional<A> findMergedAnnotationOnHierarchy(
            Method method, Class<A> annotationType) {
        return findFirstOnElements(Reflections.methodHierarchy(method), annotationType, true);
    }

    // ------------------------------------------------------------------------------------------------
    // Filled lookup & synthesis
    // ------------------------------------------------------------------------------------------------

    /**
     * Combines annotations of {@code annotationType} across {@code nearestFirst} elements attribute by attribute.
     *
     * @param annotationType target annotation type
     * @param nearestFirst   elements ordered from highest to lowest precedence
     * @param <A>            annotation type
     * @return optional filled annotation
     */
    public static <A extends Annotation> Optional<A> findFilledAnnotation(
            Class<A> annotationType, AnnotatedElement... nearestFirst) {
        if (annotationType == null || nearestFirst == null) {
            return Optional.empty();
        }
        List<A> all = new ArrayList<>();
        for (AnnotatedElement source : nearestFirst) {
            if (source != null) {
                all.addAll(findAllMergedAnnotations(source, annotationType));
            }
        }
        return fill(all, annotationType);
    }

    /**
     * Fills attributes of {@code annotationType} across the class hierarchy, nearest type first.
     *
     * @param type           class to inspect
     * @param annotationType target annotation type
     * @param <A>            annotation type
     * @return optional filled annotation
     */
    public static <A extends Annotation> Optional<A> findFilledAnnotationOnHierarchy(
            Class<?> type, Class<A> annotationType) {
        return annotationType == null ? Optional.empty()
                : fill(findAllMergedAnnotationsOnHierarchy(type, annotationType), annotationType);
    }

    /**
     * Fills attributes of {@code annotationType} across the method override hierarchy, nearest method first.
     *
     * @param method         method to inspect
     * @param annotationType target annotation type
     * @param <A>            annotation type
     * @return optional filled annotation
     */
    public static <A extends Annotation> Optional<A> findFilledAnnotationOnHierarchy(
            Method method, Class<A> annotationType) {
        return annotationType == null ? Optional.empty()
                : fill(findAllMergedAnnotationsOnHierarchy(method, annotationType), annotationType);
    }

    /**
     * Synthesizes a dynamic proxy instance of {@code annotationType} populated with the given attribute values
     * and falling back to declared defaults.
     *
     * @param annotationType annotation class to synthesize
     * @param values         explicit attribute values keyed by member name
     * @param <A>            annotation type
     * @return synthesized annotation instance
     */
    public static <A extends Annotation> A synthesize(Class<A> annotationType, Map<String, ?> values) {
        return AnnotationAttributes.of(annotationType).synthesize(values);
    }

    // ------------------------------------------------------------------------------------------------
    // Internals
    // ------------------------------------------------------------------------------------------------

    private record Candidate<A>(int distance, A value) {}

    private static <A extends Annotation> Optional<A> findFirstOnElements(
            List<? extends AnnotatedElement> elements, Class<A> annotationType, boolean merged) {
        if (annotationType == null || elements.isEmpty()) {
            return Optional.empty();
        }
        for (AnnotatedElement candidate : elements) {
            Optional<A> found = merged
                    ? findMergedAnnotation(candidate, annotationType)
                    : findAnnotation(candidate, annotationType);
            if (found.isPresent()) {
                return found;
            }
        }
        return Optional.empty();
    }

    private static <A extends Annotation> Optional<A> fill(List<A> nearestFirst, Class<A> annotationType) {
        if (nearestFirst.isEmpty()) {
            return Optional.empty();
        }
        if (nearestFirst.size() == 1) {
            return Optional.of(nearestFirst.get(0));
        }
        return Optional.of(AnnotationAttributes.of(annotationType).fill(nearestFirst));
    }

    private static <A extends Annotation> List<A> collectMerged(
            List<? extends AnnotatedElement> elements, Class<A> annotationType) {
        if (annotationType == null || elements.isEmpty()) {
            return List.of();
        }
        List<A> result = new ArrayList<>();
        for (AnnotatedElement element : elements) {
            result.addAll(findAllMergedAnnotations(element, annotationType));
        }
        return result.isEmpty() ? List.of() : Collections.unmodifiableList(result);
    }

    private static List<Annotation> closestWins(
            List<? extends AnnotatedElement> nearestFirst,
            Predicate<Class<? extends Annotation>> filter,
            Predicate<Class<? extends Annotation>> accumulate) {
        Predicate<Class<? extends Annotation>> keepAll = accumulate != null ? accumulate : ignored -> false;
        List<Annotation> result = new ArrayList<>();
        Set<Class<? extends Annotation>> hidden = new HashSet<>();
        for (AnnotatedElement element : nearestFirst) {
            Set<Class<? extends Annotation>> claimed = new HashSet<>();
            for (Annotation annotation : filtered(element, true, filter)) {
                Class<? extends Annotation> annotationType = annotation.annotationType();
                if (keepAll.test(annotationType)) {
                    result.add(annotation);
                } else if (!hidden.contains(annotationType)) {
                    result.add(annotation);
                    claimed.add(annotationType);
                }
            }
            hidden.addAll(claimed);
        }
        return result.isEmpty() ? List.of() : Collections.unmodifiableList(result);
    }

    private static List<Annotation> filtered(
            AnnotatedElement element, boolean declaredOnly, Predicate<Class<? extends Annotation>> filter) {
        Annotation[] annotations = declaredOnly ? element.getDeclaredAnnotations() : element.getAnnotations();
        Set<Class<? extends Annotation>> repeated = new LinkedHashSet<>();
        for (Annotation annotation : annotations) {
            Class<? extends Annotation> repeatedType = repeatedTypeOf(annotation.annotationType());
            if (repeatedType != null) {
                repeated.add(repeatedType);
            }
        }
        List<Annotation> result = new ArrayList<>();
        Set<Class<? extends Annotation>> expanded = new HashSet<>();
        for (Annotation annotation : annotations) {
            Class<? extends Annotation> type = annotation.annotationType();
            Class<? extends Annotation> repeatedType = repeatedTypeOf(type);
            if (repeatedType != null) {
                if (expanded.add(repeatedType) && filter.test(repeatedType)) {
                    result.addAll(List.of(declaredOnly
                            ? element.getDeclaredAnnotationsByType(repeatedType)
                            : element.getAnnotationsByType(repeatedType)));
                }
            } else if (!repeated.contains(type) && filter.test(type)) {
                result.add(annotation);
            }
        }
        return result.isEmpty() ? List.of() : Collections.unmodifiableList(result);
    }

    @SuppressWarnings("unchecked")
    private static @Nullable Class<? extends Annotation> repeatedTypeOf(Class<? extends Annotation> containerType) {
        Method value = CONTAINER_VALUE.get(containerType);
        return value == null ? null : (Class<? extends Annotation>) value.getReturnType().getComponentType();
    }

    private static @Nullable Method containerValueMethod(Class<?> type) {
        if (!type.isAnnotation()) {
            return null;
        }
        try {
            Method value = type.getDeclaredMethod("value");
            Class<?> returnType = value.getReturnType();
            if (!returnType.isArray() || !returnType.getComponentType().isAnnotation()) {
                return null;
            }
            Repeatable repeatable = returnType.getComponentType().getAnnotation(Repeatable.class);
            return repeatable != null && repeatable.value() == type ? value : null;
        } catch (NoSuchMethodException e) {
            return null;
        }
    }

    private static int nearestRoot(Annotation[] annotations, Class<? extends Annotation> target) {
        int best = -1;
        int bestDistance = Integer.MAX_VALUE;
        for (int i = 0; i < annotations.length; i++) {
            MetaPath[] paths = pathsFor(annotations[i].annotationType(), target);
            if (paths.length > 0 && paths[0].distance < bestDistance) {
                best = i;
                bestDistance = paths[0].distance;
            }
        }
        return best;
    }

    private static MetaPath[] pathsFor(Class<? extends Annotation> root, Class<? extends Annotation> target) {
        return PATHS.get(root).computeIfAbsent(target, t -> findPaths(root, t));
    }

    private static MetaPath[] findPaths(Class<? extends Annotation> root, Class<? extends Annotation> target) {
        if (isBuiltIn(root) || root == target) {
            return NO_PATHS;
        }
        List<MetaPath> found = new ArrayList<>();
        List<Class<? extends Annotation>> types = new ArrayList<>();
        List<Annotation> instances = new ArrayList<>();
        types.add(root);
        instances.add(null);
        collectPaths(root, target, types, instances, found);
        if (found.isEmpty()) {
            return NO_PATHS;
        }
        found.sort(Comparator.comparingInt(p -> p.distance));
        return found.toArray(NO_PATHS);
    }

    private static void collectPaths(
            Class<? extends Annotation> carrier,
            Class<? extends Annotation> target,
            List<Class<? extends Annotation>> types,
            List<Annotation> instances,
            List<MetaPath> out) {

        for (Annotation targetInstance : carrier.getAnnotationsByType(target)) {
            if (out.size() >= MAX_PATHS) {
                throw new IllegalStateException("More than " + MAX_PATHS + " meta-annotation paths from @"
                        + types.get(0).getName() + " to @" + target.getName());
            }
            List<Class<? extends Annotation>> pathTypes = new ArrayList<>(types);
            pathTypes.add(target);
            Annotation[] chain = new Annotation[instances.size() + 1];
            for (int i = 0; i < instances.size(); i++) {
                chain[i] = instances.get(i);
            }
            chain[chain.length - 1] = targetInstance;
            out.add(new MetaPath(List.copyOf(pathTypes), chain));
        }
        for (Annotation meta : carrier.getAnnotations()) {
            Class<? extends Annotation> next = meta.annotationType();
            if (next == target || isBuiltIn(next) || types.contains(next)) {
                continue;
            }
            types.add(next);
            instances.add(meta);
            collectPaths(next, target, types, instances, out);
            types.remove(types.size() - 1);
            instances.remove(instances.size() - 1);
        }
    }

    private static final class MetaPath {
        final List<Class<? extends Annotation>> types;
        final Annotation[] chain;
        final int distance;
        private volatile @Nullable MergePlan plan;

        MetaPath(List<Class<? extends Annotation>> types, Annotation[] chain) {
            this.types = types;
            this.chain = chain;
            this.distance = types.size() - 1;
        }

        Annotation target() {
            return chain[chain.length - 1];
        }

        MergePlan plan() {
            MergePlan p = plan;
            if (p == null) {
                p = MergePlan.build(this);
                plan = p;
            }
            return p;
        }
    }

    private static final class MergePlan {

        private static final Object UNSET = new Object();

        private record Link(int from, int fromIndex, int to, int toIndex) {}

        private final Annotation[] chain;
        private final AnnotationAttributes[] attrs;
        private final int[] offsets;
        private final Link[] links;
        private final Object @Nullable [] targetBase;
        private final int slotCount;
        private final AnnotationAttributes targetAttrs;
        private final @Nullable Annotation plainTarget;

        private MergePlan(Annotation[] chain, AnnotationAttributes[] attrs, int[] offsets, Link[] links,
                          Object @Nullable [] targetBase, int slotCount, AnnotationAttributes targetAttrs,
                          @Nullable Annotation plainTarget) {
            this.chain = chain;
            this.attrs = attrs;
            this.offsets = offsets;
            this.links = links;
            this.targetBase = targetBase;
            this.slotCount = slotCount;
            this.targetAttrs = targetAttrs;
            this.plainTarget = plainTarget;
        }

        static MergePlan build(MetaPath path) {
            List<Class<? extends Annotation>> types = path.types;
            Annotation[] chain = path.chain;
            int n = path.distance;
            AnnotationAttributes[] attrs = new AnnotationAttributes[n + 1];
            int[] offsets = new int[n + 1];
            int slots = 0;
            for (int i = 0; i <= n; i++) {
                attrs[i] = AnnotationAttributes.of(types.get(i));
                offsets[i] = slots;
                slots += attrs[i].size();
            }

            List<Link> links = new ArrayList<>();
            boolean reachesTarget = false;
            for (int i = 0; i < n; i++) {
                for (Method m : types.get(i).getDeclaredMethods()) {
                    AliasFor alias = m.getAnnotation(AliasFor.class);
                    if (alias == null || alias.annotation() == Annotation.class
                            || alias.annotation() == types.get(i)) {
                        continue;
                    }
                    int to = -1;
                    for (int j = i + 1; j <= n; j++) {
                        if (types.get(j) == alias.annotation()) {
                            to = j;
                            break;
                        }
                    }
                    if (to < 0) {
                        continue;
                    }
                    String toName = alias.attribute().isEmpty() ? m.getName() : alias.attribute();
                    var toAttr = attrs[to].attribute(toName).orElseThrow(() -> new IllegalStateException(
                            "@AliasFor on " + m + " references unknown attribute '" + toName + "' of @"
                                    + alias.annotation().getName()));
                    var fromAttr = attrs[i].attribute(m.getName()).orElseThrow();
                    if (fromAttr.type() != toAttr.type()) {
                        throw new IllegalStateException("@AliasFor on " + m + " must return "
                                + toAttr.type().getName() + " to override @" + alias.annotation().getSimpleName()
                                + "." + toName + " but returns " + fromAttr.type().getName());
                    }
                    links.add(new Link(i, fromAttr.index(), to, toAttr.index()));
                    reachesTarget |= to == n;
                }
            }
            if (links.isEmpty() || !reachesTarget) {
                return new MergePlan(chain, attrs, offsets, new Link[0], null, slots, attrs[n],
                        attrs[n].resolveAliases(chain[n]));
            }
            links.sort(Comparator.comparingInt(Link::from));
            Object[] targetBase = attrs[n].rawValues(chain[n]);
            return new MergePlan(chain, attrs, offsets, links.toArray(new Link[0]), targetBase, slots,
                    attrs[n], null);
        }

        @SuppressWarnings("unchecked")
        <A extends Annotation> A apply(Annotation root, Class<A> targetType) {
            if (plainTarget != null) {
                return (A) plainTarget;
            }
            // a plan holds either a plain target or the target's base values
            Object[] baseValues = Objects.requireNonNull(targetBase, "targetBase");
            Object[] slots = new Object[slotCount];
            Arrays.fill(slots, UNSET);
            boolean[] slotExplicit = new boolean[slotCount];
            int[] sourceLevel = new int[slotCount];
            Arrays.fill(sourceLevel, -1);
            int last = chain.length - 1;
            int currentFrom = -1;
            for (Link link : links) {
                if (link.from() != currentFrom) {
                    currentFrom = link.from();
                    if (currentFrom > 0 && attrs[currentFrom].hasAliases()) {
                        attrs[currentFrom].propagateSlots(slots, slotExplicit, sourceLevel, offsets[currentFrom], UNSET);
                    }
                }
                int fromSlot = offsets[link.from()] + link.fromIndex();
                Object value = slots[fromSlot];
                boolean isExplicit;
                int originLevel;
                if (value == UNSET) {
                    Annotation source = link.from() == 0 ? root : chain[link.from()];
                    value = attrs[link.from()].readResolved(source, link.fromIndex());
                    Object defaultValue = attrs[link.from()].defaultValue(link.fromIndex());
                    isExplicit = defaultValue == null || !Objects.deepEquals(value, defaultValue);
                    originLevel = link.from();
                } else {
                    isExplicit = slotExplicit[fromSlot];
                    originLevel = sourceLevel[fromSlot];
                }
                int toSlot = offsets[link.to()] + link.toIndex();
                if (slots[toSlot] == UNSET
                        || sourceLevel[toSlot] > originLevel
                        || (sourceLevel[toSlot] == originLevel && !slotExplicit[toSlot] && isExplicit)) {
                    slots[toSlot] = value;
                    slotExplicit[toSlot] = isExplicit;
                    sourceLevel[toSlot] = originLevel;
                }
            }
            Object[] values = baseValues.clone();
            boolean[] explicit = targetAttrs.hasAliases() ? new boolean[values.length] : null;
            boolean changed = false;
            int base = offsets[last];
            for (int k = 0; k < values.length; k++) {
                Object v = slots[base + k];
                if (v != UNSET) {
                    values[k] = SynthesizedAnnotations.copyIfArray(v);
                    changed = true;
                    if (explicit != null) {
                        explicit[k] = true;
                    }
                }
            }
            if (explicit != null) {
                changed |= targetAttrs.resolve(values, explicit);
            }
            return changed ? SynthesizedAnnotations.create(targetType, targetAttrs, values) : (A) chain[last];
        }
    }

    private static boolean isBuiltIn(Class<? extends Annotation> type) {
        return type.getName().startsWith("java.lang.annotation.") || BUILT_IN_ANNOTATIONS.contains(type);
    }
}
