package io.pickleflow.reflect;

import io.pickleflow.annotation.api.AliasFor;
import org.jspecify.annotations.Nullable;
import java.lang.annotation.Annotation;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Immutable, {@link ClassValue}-cached description of the attributes (members) of an annotation type,
 * plus fast accessors for reading, comparing, merging, and synthesizing annotation instances.
 *
 * <p>The reflection work (member discovery, accessibility, defaults, name lookup, alias groups) is done
 * once per annotation type; afterwards reading an attribute is an array index plus a single accessor
 * invocation.</p>
 *
 * <p><b>Aliases:</b> attributes of one annotation that are declared interchangeable with
 * {@link AliasFor @AliasFor} (without an {@code annotation} target) form an alias group. All value-reading
 * methods of this class report the <em>resolved</em> value of such attributes: the member set explicitly
 * (differing from its default) is propagated to the whole group, and two members holding different
 * non-default values are rejected with an {@link IllegalStateException}.</p>
 *
 * @since 1.0.0
 */
public final class AnnotationAttributes {

    private static final ClassValue<AnnotationAttributes> CACHE = new ClassValue<>() {
        @Override
        @SuppressWarnings("unchecked")
        protected AnnotationAttributes computeValue(Class<?> type) {
            return new AnnotationAttributes((Class<? extends Annotation>) type);
        }
    };

    private static final int[][] NO_GROUPS = new int[0][];

    /**
     * One attribute (member) of an annotation type.
     *
     * @param name         attribute name
     * @param type         declared return type
     * @param defaultValue declared default, or {@code null} when the attribute is required
     * @param index        position in {@link AnnotationAttributes#attributes()} (sorted by name)
     */
    public record Attribute(String name, Class<?> type, @Nullable Object defaultValue, int index) {
        /**
         * Returns {@code true} when the attribute declares no default and must always be supplied.
         *
         * @return {@code true} if required
         */
        public boolean isRequired() {
            return defaultValue == null;
        }
    }

    private final Class<? extends Annotation> annotationType;
    private final Attribute[] attributes;
    private final Method[] accessors;
    private final @Nullable MethodHandle[] readers;   // accessor as (Annotation)Object, or null to fall back to reflection
    private final Map<Method, Integer> indexByMethod;
    private final Map<String, Attribute> byName;
    private final int[][] groups;   // alias groups (member indexes, ascending), each of size >= 2
    private final int[] groupOf;    // member index -> group id, or -1

    private AnnotationAttributes(Class<? extends Annotation> annotationType) {
        if (!annotationType.isAnnotation()) {
            throw new IllegalArgumentException(annotationType.getName() + " is not an annotation type");
        }
        this.annotationType = annotationType;
        List<Method> methods = new ArrayList<>();
        for (Method m : annotationType.getDeclaredMethods()) {
            if (m.getParameterCount() == 0 && !m.isSynthetic() && !Modifier.isStatic(m.getModifiers())) {
                methods.add(m);
            }
        }
        methods.sort(Comparator.comparing(Method::getName));
        this.attributes = new Attribute[methods.size()];
        this.accessors = new Method[methods.size()];
        this.readers = new MethodHandle[methods.size()];
        Map<Method, Integer> methodIndex = new HashMap<>(Math.max(4, methods.size() * 2));
        Map<String, Attribute> index = new HashMap<>(Math.max(4, methods.size() * 2));
        for (int i = 0; i < methods.size(); i++) {
            Method m = methods.get(i);
            m.trySetAccessible();
            accessors[i] = m;
            readers[i] = reader(m);
            methodIndex.put(m, i);
            attributes[i] = new Attribute(m.getName(), m.getReturnType(), m.getDefaultValue(), i);
            index.put(m.getName(), attributes[i]);
        }
        this.byName = Map.copyOf(index);
        this.indexByMethod = Map.copyOf(methodIndex);
        this.groupOf = new int[attributes.length];
        Arrays.fill(groupOf, -1);
        this.groups = buildAliasGroups();
    }

    private int[][] buildAliasGroups() {
        int n = attributes.length;
        int[] parent = new int[n];
        for (int i = 0; i < n; i++) {
            parent[i] = i;
        }
        boolean any = false;
        for (int i = 0; i < n; i++) {
            AliasFor alias = accessors[i].getAnnotation(AliasFor.class);
            if (alias == null || (alias.annotation() != Annotation.class && alias.annotation() != annotationType)) {
                continue;
            }
            String partnerName = alias.attribute();
            String where = "@AliasFor on " + accessors[i];
            if (partnerName.isEmpty()) {
                throw new IllegalStateException(where + " must name the aliased attribute of the same annotation");
            }
            Attribute partner = byName.get(partnerName);
            if (partner == null) {
                throw new IllegalStateException(where + " references unknown attribute '" + partnerName + "'");
            }
            if (partner.index() == i) {
                throw new IllegalStateException(where + " cannot alias itself");
            }
            Attribute self = attributes[i];
            if (self.type() != partner.type()) {
                throw new IllegalStateException(where + ": aliased attributes must have the same type ("
                        + self.type().getName() + " vs " + partner.type().getName() + ")");
            }
            if (self.defaultValue() == null || partner.defaultValue() == null
                    || !Objects.deepEquals(self.defaultValue(), partner.defaultValue())) {
                throw new IllegalStateException(where + ": aliased attributes must declare the same default value");
            }
            int a = find(parent, i);
            int b = find(parent, partner.index());
            if (a != b) {
                parent[Math.max(a, b)] = Math.min(a, b);
            }
            any = true;
        }
        if (!any) {
            return NO_GROUPS;
        }
        Map<Integer, List<Integer>> byRoot = new LinkedHashMap<>();
        for (int i = 0; i < n; i++) {
            byRoot.computeIfAbsent(find(parent, i), ignored -> new ArrayList<>()).add(i);
        }
        List<int[]> result = new ArrayList<>();
        for (List<Integer> members : byRoot.values()) {
            if (members.size() > 1) {
                int[] group = members.stream().mapToInt(Integer::intValue).toArray();
                for (int member : group) {
                    groupOf[member] = result.size();
                }
                result.add(group);
            }
        }
        return result.toArray(new int[0][]);
    }

    private static int find(int[] parent, int i) {
        while (parent[i] != i) {
            parent[i] = parent[parent[i]];
            i = parent[i];
        }
        return i;
    }

    /**
     * Returns the cached attribute description for the given annotation type.
     *
     * @param annotationType the annotation type
     * @return the description (never {@code null})
     * @throws IllegalArgumentException if the type is not an annotation type
     * @throws IllegalStateException    if the type declares invalid {@code @AliasFor} aliases
     */
    public static AnnotationAttributes of(Class<? extends Annotation> annotationType) {
        Objects.requireNonNull(annotationType, "annotationType must not be null");
        return CACHE.get(annotationType);
    }

    /**
     * Returns the described annotation type.
     *
     * @return annotation class
     */
    public Class<? extends Annotation> annotationType() {
        return annotationType;
    }

    /**
     * Returns the number of declared attributes.
     *
     * @return attribute count
     */
    public int size() {
        return attributes.length;
    }

    /**
     * Returns all declared attributes sorted by name.
     *
     * @return unmodifiable list of attributes
     */
    public List<Attribute> attributes() {
        return Collections.unmodifiableList(Arrays.asList(attributes));
    }

    /**
     * Returns {@code true} if at least one pair of attributes of this type are declared as intra-annotation aliases.
     *
     * @return {@code true} when aliases exist
     */
    public boolean hasAliases() {
        return groups.length > 0;
    }

    /**
     * Returns {@code true} if the annotation type declares an attribute with this name.
     *
     * @param name attribute name
     * @return {@code true} if declared
     */
    public boolean has(String name) {
        return byName.containsKey(name);
    }

    /**
     * Finds a declared attribute descriptor by name.
     *
     * @param name attribute name
     * @return optional attribute descriptor
     */
    public Optional<Attribute> attribute(String name) {
        return Optional.ofNullable(byName.get(name));
    }

    /**
     * Reads one attribute value from the given instance, resolving intra-annotation aliases.
     *
     * @param annotation an instance of the described annotation type
     * @param name       attribute name
     * @return the attribute value
     * @throws IllegalArgumentException if the instance has the wrong type or the attribute is undeclared
     * @throws IllegalStateException    if aliased attributes hold conflicting values
     */
    public Object get(Annotation annotation, String name) {
        return readResolved(annotation, requireAttribute(name).index());
    }

    /**
     * Reads all attribute values at once, ordered as {@link #attributes()}, with aliases resolved.
     *
     * @param annotation an instance of the described annotation type
     * @return the values array
     */
    public Object[] values(Annotation annotation) {
        Object[] values = rawValues(annotation);
        resolve(values, null);
        return values;
    }

    /**
     * Reads all attribute values into a name-ordered map, with aliases resolved.
     *
     * @param annotation an instance of the described annotation type
     * @return an unmodifiable, name-ordered map
     */
    public Map<String, Object> toMap(Annotation annotation) {
        Object[] values = values(annotation);
        Map<String, Object> map = new LinkedHashMap<>(Math.max(4, values.length * 2));
        for (int i = 0; i < values.length; i++) {
            map.put(attributes[i].name(), SynthesizedAnnotations.copyIfArray(values[i]));
        }
        return Collections.unmodifiableMap(map);
    }

    /**
     * Returns {@code true} if the attribute (after alias resolution) holds its declared default.
     *
     * @param annotation an instance of the described annotation type
     * @param name       attribute name
     * @return {@code true} when equal to the declared default
     */
    public boolean isDefault(Annotation annotation, String name) {
        Attribute attribute = requireAttribute(name);
        return attribute.defaultValue() != null
                && Objects.deepEquals(attribute.defaultValue(), readResolved(annotation, attribute.index()));
    }

    /**
     * Checks that every expected attribute exists and holds the expected value (deep equality, aliases resolved).
     *
     * @param annotation an instance of the described annotation type
     * @param expected   attribute name to expected value
     * @return {@code true} if all expectations hold; an empty map always matches
     */
    public boolean matches(Annotation annotation, Map<String, ?> expected) {
        requireInstance(annotation);
        if (expected == null || expected.isEmpty()) {
            return true;
        }
        for (Map.Entry<String, ?> e : expected.entrySet()) {
            Attribute attribute = byName.get(e.getKey());
            if (attribute == null || !Objects.deepEquals(e.getValue(), readResolved(annotation, attribute.index()))) {
                return false;
            }
        }
        return true;
    }

    /**
     * Compares two instances of the described type attribute by attribute (deep equality, aliases resolved).
     *
     * @param a first instance
     * @param b second instance
     * @return {@code true} if both hold identical attribute values
     */
    @SuppressWarnings("ReferenceEquality") // identity fast path
    public boolean sameAttributes(Annotation a, Annotation b) {
        if (a == b) {
            return true;
        }
        return Objects.deepEquals(values(a), values(b));
    }

    /**
     * Returns an instance in which aliased attributes agree with each other. When the type declares no
     * aliases or the instance is already consistent, the instance itself is returned without allocation.
     *
     * @param annotation an instance of the described annotation type
     * @param <A>        the annotation type
     * @return the resolved instance
     * @throws IllegalStateException if aliased attributes hold conflicting values
     */
    @SuppressWarnings("unchecked")
    public <A extends Annotation> A resolveAliases(A annotation) {
        requireInstance(annotation);
        if (groups.length == 0) {
            return annotation;
        }
        Object[] values = rawValues(annotation);
        if (!resolve(values, null)) {
            return annotation;
        }
        return SynthesizedAnnotations.create((Class<A>) annotationType, this, values);
    }

    /**
     * Combines several instances of the described type, nearest first, attribute by attribute.
     *
     * @param nearestFirst the instances, most specific first; must not be empty
     * @param <A>          the annotation type
     * @return the combined instance
     * @throws IllegalArgumentException if the list is empty or contains an instance of another type
     */
    @SuppressWarnings("unchecked")
    public <A extends Annotation> A fill(List<? extends A> nearestFirst) {
        if (nearestFirst == null || nearestFirst.isEmpty()) {
            throw new IllegalArgumentException("Nothing to fill from");
        }
        A first = nearestFirst.get(0);
        if (nearestFirst.size() == 1) {
            requireInstance(first);
            return first;
        }
        Object[] result = values(first);
        boolean[] open = new boolean[result.length];
        int openCount = 0;
        for (int i = 0; i < result.length; i++) {
            if (attributes[i].defaultValue() != null && Objects.deepEquals(result[i], attributes[i].defaultValue())) {
                open[i] = true;
                openCount++;
            }
        }
        if (openCount == 0) {
            return first;
        }
        boolean changed = false;
        for (int k = 1; k < nearestFirst.size() && openCount > 0; k++) {
            Object[] candidate = values(nearestFirst.get(k));
            for (int i = 0; i < candidate.length; i++) {
                if (open[i] && !Objects.deepEquals(candidate[i], attributes[i].defaultValue())) {
                    result[i] = candidate[i];
                    open[i] = false;
                    openCount--;
                    changed = true;
                }
            }
        }
        return changed ? SynthesizedAnnotations.create((Class<A>) annotationType, this, result) : first;
    }

    /**
     * Synthesizes a proxy instance of {@link #annotationType()} populated from {@code attributeValues}
     * combined with declared defaults and resolved intra-annotation {@link AliasFor @AliasFor} aliases.
     *
     * @param attributeValues attribute name-to-value entries (may be {@code null} or empty when all attributes have defaults)
     * @param <A>             annotation type
     * @return synthesized annotation instance honouring the {@link Annotation} contract
     * @throws IllegalArgumentException if an unknown attribute is supplied, a value is {@code null},
     *                                  a required attribute is missing, or a value has an incompatible type
     * @throws IllegalStateException    if aliased attributes conflict
     */
    @SuppressWarnings({"unchecked", "TypeParameterUnusedInFormals"})
    public <A extends Annotation> A synthesize(Map<String, ?> attributeValues) {
        Map<String, ?> safeValues = attributeValues != null ? attributeValues : Map.of();
        for (String key : safeValues.keySet()) {
            requireAttribute(key);
        }
        Object[] resolved = new Object[attributes.length];
        boolean[] explicit = hasAliases() ? new boolean[attributes.length] : null;
        for (int i = 0; i < attributes.length; i++) {
            Attribute attr = attributes[i];
            if (safeValues.containsKey(attr.name())) {
                Object supplied = safeValues.get(attr.name());
                if (supplied == null) {
                    throw new IllegalArgumentException(
                            "Attribute '" + attr.name() + "' of @" + annotationType.getSimpleName() + " must not be null");
                }
                Class<?> expectedType = Types.box(attr.type());
                if (!expectedType.isInstance(supplied)) {
                    throw new IllegalArgumentException(
                            "Attribute '" + attr.name() + "' of @" + annotationType.getSimpleName()
                                    + " requires " + attr.type().getName() + " but got " + supplied.getClass().getName());
                }
                resolved[i] = SynthesizedAnnotations.copyIfArray(supplied);
                if (explicit != null) {
                    explicit[i] = true;
                }
            } else if (attr.defaultValue() != null) {
                resolved[i] = SynthesizedAnnotations.copyIfArray(attr.defaultValue());
            } else {
                throw new IllegalArgumentException(
                        "@" + annotationType.getSimpleName() + " is missing required attribute '" + attr.name() + "'");
            }
        }
        if (explicit != null) {
            resolve(resolved, explicit);
        }
        return SynthesizedAnnotations.create((Class<A>) annotationType, this, resolved);
    }

    // ── Package-private helpers used by Annotations ─────────────────────────

    @Nullable Object defaultValue(int index) {
        return attributes[index].defaultValue();
    }

    @SuppressWarnings("ReferenceEquality") // identity comparison against private sentinel 'unset'
    void propagateSlots(Object[] slots, boolean[] explicit, int[] sourceLevel, int offset, Object unset) {
        for (int[] group : groups) {
            int chosen = -1;
            for (int i : group) {
                int slot = offset + i;
                if (slots[slot] != unset) {
                    if (chosen < 0
                            || sourceLevel[slot] < sourceLevel[offset + chosen]
                            || (sourceLevel[slot] == sourceLevel[offset + chosen]
                                && !explicit[offset + chosen] && explicit[slot])) {
                        chosen = i;
                    }
                }
            }
            if (chosen < 0) {
                continue;
            }
            Object value = slots[offset + chosen];
            boolean isExplicit = explicit[offset + chosen];
            int originLevel = sourceLevel[offset + chosen];
            for (int i : group) {
                int slot = offset + i;
                if (slots[slot] == unset) {
                    slots[slot] = value;
                    explicit[slot] = isExplicit;
                    sourceLevel[slot] = originLevel;
                }
            }
        }
    }

    Object[] rawValues(Annotation annotation) {
        requireInstance(annotation);
        Object[] values = new Object[accessors.length];
        for (int i = 0; i < accessors.length; i++) {
            values[i] = read(i, annotation);
        }
        return values;
    }

    boolean resolve(Object[] values, boolean @Nullable [] explicit) {
        boolean changed = false;
        for (int[] group : groups) {
            int chosen = -1;
            if (explicit != null) {
                for (int i : group) {
                    if (explicit[i]) {
                        chosen = pick(chosen, i, values);
                    }
                }
            }
            if (chosen < 0) {
                for (int i : group) {
                    if (!Objects.deepEquals(values[i], attributes[i].defaultValue())) {
                        chosen = pick(chosen, i, values);
                    }
                }
            }
            if (chosen < 0) {
                continue;
            }
            Object value = values[chosen];
            for (int i : group) {
                if (!Objects.deepEquals(values[i], value)) {
                    values[i] = SynthesizedAnnotations.copyIfArray(value);
                    changed = true;
                }
            }
        }
        return changed;
    }

    private int pick(int current, int candidate, Object[] values) {
        if (current < 0) {
            return candidate;
        }
        if (!Objects.deepEquals(values[current], values[candidate])) {
            throw conflict(attributes[current].name(), attributes[candidate].name());
        }
        return current;
    }

    private IllegalStateException conflict(String first, String second) {
        return new IllegalStateException("Attributes '" + first + "' and '" + second + "' of @"
                + annotationType.getSimpleName() + " are aliases of each other but declare different values");
    }

    Object readResolved(Annotation annotation, int index) {
        requireInstance(annotation);
        int g = groupOf[index];
        if (g < 0) {
            return read(index, annotation);
        }
        int chosen = -1;
        @Nullable Object chosenValue = null;
        for (int i : groups[g]) {
            Object value = read(i, annotation);
            if (!Objects.deepEquals(value, attributes[i].defaultValue())) {
                if (chosen < 0) {
                    chosen = i;
                    chosenValue = value;
                } else if (!Objects.deepEquals(chosenValue, value)) {
                    throw conflict(attributes[chosen].name(), attributes[i].name());
                }
            }
        }
        if (chosenValue != null) {
            return chosenValue;
        }
        // every attribute of the group holds its default, so the attribute has one: a required one never does
        return SynthesizedAnnotations.copyIfArray(Objects.requireNonNull(attributes[index].defaultValue()));
    }

    private Attribute requireAttribute(String name) {
        Attribute attribute = byName.get(name);
        if (attribute == null) {
            throw new IllegalArgumentException(
                    "@" + annotationType.getSimpleName() + " has no attribute '" + name + "'");
        }
        return attribute;
    }

    private void requireInstance(Annotation annotation) {
        if (!annotationType.isInstance(annotation)) {
            throw new IllegalArgumentException("Expected an instance of @" + annotationType.getName()
                    + " but got " + (annotation == null ? "null" : annotation.annotationType().getName()));
        }
    }

    /** The position of {@code method} in {@link #attributes()}, or {@code -1} when it is not an attribute. */
    int indexOf(Method method) {
        Integer index = indexByMethod.get(method);
        return index == null ? -1 : index;
    }

    /** A handle reading the attribute from any instance, or {@code null} when the accessor cannot be unreflected. */
    private static @Nullable MethodHandle reader(Method accessor) {
        try {
            return MethodHandles.lookup().unreflect(accessor).asType(MethodType.methodType(Object.class, Annotation.class));
        } catch (IllegalAccessException | RuntimeException inaccessible) {
            return null;
        }
    }

    private Object read(int index, Annotation annotation) {
        MethodHandle reader = readers[index];
        Method accessor = accessors[index];
        try {
            return reader != null ? (Object) reader.invokeExact(annotation) : accessor.invoke(annotation);
        } catch (InvocationTargetException e) {
            throw new IllegalStateException("Cannot read @" + annotationType.getSimpleName() + "."
                    + accessor.getName(), e.getCause() != null ? e.getCause() : e);
        } catch (IllegalAccessException e) {
            throw new IllegalStateException("Cannot access @" + annotationType.getSimpleName() + "."
                    + accessor.getName(), e);
        } catch (Error e) {
            throw e;
        } catch (Throwable e) {
            throw new IllegalStateException("Cannot read @" + annotationType.getSimpleName() + "."
                    + accessor.getName(), e);
        }
    }
}
