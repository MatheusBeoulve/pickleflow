package io.pickleflow.gherkin.jvm;

import io.github.classgraph.AnnotationClassRef;
import io.github.classgraph.AnnotationEnumValue;
import io.github.classgraph.AnnotationInfo;
import io.github.classgraph.AnnotationParameterValue;
import io.github.classgraph.ArrayTypeSignature;
import io.github.classgraph.BaseTypeSignature;
import io.github.classgraph.ClassGraph;
import io.github.classgraph.ClassInfo;
import io.github.classgraph.ClassRefTypeSignature;
import io.github.classgraph.FieldInfo;
import io.github.classgraph.MethodInfo;
import io.github.classgraph.ScanResult;
import io.github.classgraph.TypeSignature;
import io.pickleflow.gherkin.model.tag.AttributeType;
import io.pickleflow.gherkin.model.tag.Meta;
import io.pickleflow.gherkin.model.tag.MetaTarget;
import io.pickleflow.gherkin.model.tag.TagAttribute;
import io.pickleflow.gherkin.model.tag.TagType;
import io.pickleflow.annotation.api.AliasFor;
import org.jspecify.annotations.Nullable;

import java.lang.reflect.Array;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * Reads {@link TagType}s from class files, without loading or initializing any class: what a language server does with
 * a project's class path. It reads what {@link TagTypes} reads by reflection, by the same rules: a direct {@link Meta
 * @Meta} wins, otherwise the nearest composed annotation carrying one, whose {@link AliasFor @AliasFor} attributes
 * override the {@code @Meta} values they name.
 *
 * <pre>{@code
 * List<TagType> types = ClassFileTagTypes.scan(projectLoader).tagTypes();
 * }</pre>
 *
 * @since 0.1.0
 */
public final class ClassFileTagTypes {

    private static final String META = Meta.class.getName();
    private static final String ALIAS_FOR = AliasFor.class.getName();
    private static final Set<String> NOT_CARRIERS = Set.of(Deprecated.class.getName(),
            FunctionalInterface.class.getName(), SafeVarargs.class.getName());

    private final Map<String, TagType> byClass;
    private final Map<String, String> unreadable;

    private ClassFileTagTypes(Map<String, TagType> byClass, Map<String, String> unreadable) {
        this.byClass = byClass;
        this.unreadable = unreadable;
    }

    /**
     * Scans the host JVM's class path and module path for annotation types carrying {@code @Meta}.
     *
     * @return the tag types found
     */
    public static ClassFileTagTypes scan() {
        return scan((ClassLoader) null);
    }

    /**
     * Scans the class path, the module path and {@code loader} for annotation types carrying {@code @Meta}.
     *
     * @param loader a further class loader to scan, such as a project's, or {@code null} for none
     * @return the tag types found
     */
    public static ClassFileTagTypes scan(@Nullable ClassLoader loader) {
        ClassGraph graph = new ClassGraph().enableClassInfo().enableMethodInfo().enableFieldInfo()
                .enableAnnotationInfo().ignoreClassVisibility().ignoreMethodVisibility().ignoreFieldVisibility();
        if (loader != null) {
            graph.addClassLoader(loader);
        }
        return scan(graph);
    }

    /**
     * Scans only the given classpath roots (directories or {@code .jar} archives) without loading or initializing any
     * class and without reading the host JVM's class path or module path.
     *
     * @param roots directories and archives to scan, in order
     * @return the tag types found
     */
    public static ClassFileTagTypes scan(Collection<Path> roots) {
        Objects.requireNonNull(roots, "roots");
        Set<Path> unique = new LinkedHashSet<>();
        for (Path root : roots) {
            unique.add(Objects.requireNonNull(root, "root").toAbsolutePath().normalize());
        }
        if (unique.isEmpty()) {
            return new ClassFileTagTypes(Map.of(), Map.of());
        }
        ClassGraph graph = new ClassGraph().enableClassInfo().enableMethodInfo().enableFieldInfo()
                .enableAnnotationInfo().ignoreClassVisibility().ignoreMethodVisibility().ignoreFieldVisibility()
                .overrideClasspath(unique);
        return scan(graph);
    }

    private static ClassFileTagTypes scan(ClassGraph graph) {
        try (ScanResult result = graph.scan()) {
            Reader reader = new Reader();
            Map<String, TagType> byClass = new LinkedHashMap<>();
            Map<String, String> unreadable = new LinkedHashMap<>();
            List<ClassInfo> found = new ArrayList<>(result.getClassesWithAnnotation(META).getAnnotations());
            found.sort(Comparator.comparing(ClassInfo::getName));
            for (ClassInfo info : found) {
                try {
                    if (reader.meta(info, new HashSet<>()) != null) {
                        byClass.put(info.getName(), reader.tagType(info));
                    }
                } catch (RuntimeException e) {
                    unreadable.put(info.getName(), Objects.requireNonNullElse(e.getMessage(), e.toString()));
                }
            }
            return new ClassFileTagTypes(
                    Collections.unmodifiableMap(new LinkedHashMap<>(byClass)),
                    Collections.unmodifiableMap(new LinkedHashMap<>(unreadable)));
        }
    }

    /**
     * @return the tag types found, ordered by their annotation's class name
     */
    public List<TagType> tagTypes() {
        return List.copyOf(byClass.values());
    }

    /**
     * @return the tag types found, keyed by their annotation's binary class name in class-name order
     */
    public Map<String, TagType> byClass() {
        return byClass;
    }

    /**
     * @return the {@code @Meta} annotation types that could not be read (an attribute type not on the class path, an
     *         invalid {@code @Meta}), by class name, with why
     */
    public Map<String, String> unreadable() {
        return unreadable;
    }

    /**
     * @param className an annotation type's binary name ({@code com.acme.Tags$Retry} for a nested one)
     * @return its tag type, or empty when it carries no {@code @Meta} or was not found
     */
    public Optional<TagType> tagType(String className) {
        return Optional.ofNullable(byClass.get(Objects.requireNonNull(className, "className")));
    }

    private static final class Reader {

        private final Map<String, TagType> types = new HashMap<>();

        TagType tagType(ClassInfo info) {
            TagType known = types.get(info.getName());
            if (known != null) {
                return known;
            }
            Map<String, Object> meta = meta(info, new HashSet<>());
            String value = meta != null ? (String) meta.getOrDefault("value", "") : "";
            String name = value.isBlank() ? info.getSimpleName() : value.strip();
            List<String> aliases = new ArrayList<>();
            if (meta != null) {
                for (Object alias : (Object[]) meta.getOrDefault("aliases", new Object[0])) {
                    if (!((String) alias).isBlank()) {
                        aliases.add(((String) alias).strip());
                    }
                }
            }
            List<MetaTarget> targets = new ArrayList<>();
            if (meta != null && meta.get("targets") instanceof Object[] written) {
                for (Object target : written) {
                    targets.add(MetaTarget.valueOf(((AnnotationEnumValue) target).getValueName()));
                }
            } else {
                targets.addAll(List.of(MetaTarget.values()));
            }
            Map<String, Object> defaults = new HashMap<>();
            for (AnnotationParameterValue parameter : info.getAnnotationDefaultParameterValues()) {
                defaults.put(parameter.getName(), parameter.getValue());
            }
            List<MethodInfo> methods = new ArrayList<>(info.getDeclaredMethodInfo());
            methods.removeIf(method -> method.isStatic() || method.isSynthetic()
                    || method.getParameterInfo().length > 0 || method.getName().startsWith("<"));
            methods.sort(Comparator.comparing(MethodInfo::getName));
            List<TagAttribute> attributes = new ArrayList<>();
            for (MethodInfo method : methods) {
                AttributeType type = attributeType(method.getTypeSignatureOrTypeDescriptor().getResultType());
                Object defaultValue = defaults.containsKey(method.getName()) ? plain(defaults.get(method.getName()))
                        : null;
                attributes.add(new TagAttribute(method.getName(), type, defaultValue, aliases(info, methods,
                        method.getName())));
            }
            String deprecatedReason = meta != null ? (String) meta.getOrDefault("deprecatedReason", "") : "";
            if (deprecatedReason.isEmpty() && info.getAnnotationInfo().directOnly().get(Deprecated.class.getName()) != null) {
                deprecatedReason = "Deprecated";
            }
            TagType type = new TagType(info.getName(), name, aliases,
                    meta != null ? (String) meta.getOrDefault("description", "") : "", targets,
                    meta != null && (Boolean) meta.getOrDefault("repeatable", false),
                    deprecatedReason, attributes);
            types.put(info.getName(), type);
            return type;
        }

        /**
         * The {@code @Meta} values of {@code info}: its own {@code @Meta}, else the nearest composed annotation's, with
         * that annotation's {@code @AliasFor} overrides applied; {@code null} when it carries none.
         */
        @Nullable Map<String, Object> meta(ClassInfo info, Set<String> visiting) {
            AnnotationInfo direct = direct(info, META);
            if (direct != null) {
                return values(direct);
            }
            if (!visiting.add(info.getName())) {
                return null;
            }
            Map<String, Object> nearest = null;
            int nearestDepth = Integer.MAX_VALUE;
            for (AnnotationInfo carrier : info.getAnnotationInfo().directOnly()) {
                ClassInfo carrierInfo = carrier.getClassInfo();
                if (carrierInfo == null || isBuiltIn(carrier.getName())) {
                    continue;
                }
                int depth = depth(carrierInfo, new HashSet<>(visiting));
                if (depth < nearestDepth) {
                    Map<String, Object> merged = meta(carrierInfo, new HashSet<>(visiting));
                    if (merged != null) {
                        nearestDepth = depth;
                        nearest = override(new LinkedHashMap<>(merged), carrierInfo, carrier);
                    }
                }
            }
            return nearest;
        }

        /** Meta-annotation hops from {@code info} to a {@code @Meta}; {@code MAX_VALUE} when there is none. */
        private int depth(ClassInfo info, Set<String> visiting) {
            if (direct(info, META) != null) {
                return 0;
            }
            if (!visiting.add(info.getName())) {
                return Integer.MAX_VALUE;
            }
            int best = Integer.MAX_VALUE;
            for (AnnotationInfo carrier : info.getAnnotationInfo().directOnly()) {
                ClassInfo carrierInfo = carrier.getClassInfo();
                if (carrierInfo != null && !isBuiltIn(carrier.getName())) {
                    int below = depth(carrierInfo, visiting);
                    if (below != Integer.MAX_VALUE) {
                        best = Math.min(best, below + 1);
                    }
                }
            }
            return best;
        }

        /** Applies the {@code @AliasFor(annotation = Meta.class)} attributes of a composed annotation's use. */
        private Map<String, Object> override(Map<String, Object> meta, ClassInfo composed, AnnotationInfo use) {
            Map<String, Object> given = values(use);
            for (MethodInfo method : composed.getDeclaredMethodInfo()) {
                AnnotationInfo alias = method.getAnnotationInfo(ALIAS_FOR);
                if (alias == null) {
                    continue;
                }
                Map<String, Object> aliasValues = values(alias);
                Object target = aliasValues.get("annotation");
                if (target instanceof AnnotationClassRef ref && ref.getName().equals(META)
                        && given.containsKey(method.getName())) {
                    String attribute = (String) aliasValues.getOrDefault("attribute", "");
                    meta.put(attribute.isEmpty() ? method.getName() : attribute, given.get(method.getName()));
                }
            }
            return meta;
        }

        /** The annotation {@code name} declared on {@code info} itself (ClassGraph also lists meta-annotations). */
        private static @Nullable AnnotationInfo direct(ClassInfo info, String name) {
            for (AnnotationInfo annotation : info.getAnnotationInfo().directOnly()) {
                if (annotation.getName().equals(name)) {
                    return annotation;
                }
            }
            return null;
        }

        private static Map<String, Object> values(AnnotationInfo annotation) {
            Map<String, Object> values = new LinkedHashMap<>();
            for (AnnotationParameterValue parameter : annotation.getParameterValues(true)) {
                values.put(parameter.getName(), parameter.getValue());
            }
            return values;
        }

        private static boolean isBuiltIn(String name) {
            return name.startsWith("java.lang.annotation.") || NOT_CARRIERS.contains(name);
        }

        /** The attributes of {@code info} that mirror {@code name} through {@code @AliasFor}, either way. */
        private static List<String> aliases(ClassInfo info, List<MethodInfo> methods, String name) {
            Set<String> aliases = new LinkedHashSet<>();
            for (MethodInfo method : methods) {
                AnnotationInfo alias = method.getAnnotationInfo(ALIAS_FOR);
                if (alias == null) {
                    continue;
                }
                Map<String, Object> values = values(alias);
                Object target = values.get("annotation");
                boolean intra = !(target instanceof AnnotationClassRef ref)
                        || ref.getName().equals("java.lang.annotation.Annotation") || ref.getName().equals(info.getName());
                if (!intra) {
                    continue;
                }
                String attribute = (String) values.getOrDefault("attribute", "");
                if (method.getName().equals(name)) {
                    aliases.add(attribute);
                } else if (attribute.equals(name)) {
                    aliases.add(method.getName());
                }
            }
            aliases.remove(name);
            aliases.remove("");
            return aliases.stream().sorted().toList();
        }

        private AttributeType attributeType(TypeSignature signature) {
            return switch (signature) {
                case ArrayTypeSignature array -> {
                    AttributeType element = attributeType(array.getElementTypeSignature());
                    yield element.arrayOf();
                }
                case BaseTypeSignature base -> AttributeType.of(switch (base.getTypeStr()) {
                    case "boolean" -> AttributeType.Kind.BOOLEAN;
                    case "char" -> AttributeType.Kind.CHAR;
                    case "byte" -> AttributeType.Kind.BYTE;
                    case "short" -> AttributeType.Kind.SHORT;
                    case "int" -> AttributeType.Kind.INT;
                    case "long" -> AttributeType.Kind.LONG;
                    case "float" -> AttributeType.Kind.FLOAT;
                    case "double" -> AttributeType.Kind.DOUBLE;
                    default -> throw new IllegalArgumentException("unsupported attribute type " + base.getTypeStr());
                });
                case ClassRefTypeSignature ref -> classType(ref);
                default -> throw new IllegalArgumentException("unsupported attribute type " + signature);
            };
        }

        private AttributeType classType(ClassRefTypeSignature ref) {
            String name = ref.getFullyQualifiedClassName();
            if (name.equals("java.lang.String")) {
                return AttributeType.of(AttributeType.Kind.STRING);
            }
            if (name.equals("java.lang.Class")) {
                return AttributeType.of(AttributeType.Kind.CLASS);
            }
            ClassInfo info = ref.getClassInfo();
            if (info == null) {
                throw new IllegalArgumentException("attribute type " + name + " is not on the scanned class path");
            }
            if (info.isEnum()) {
                List<String> constants = new ArrayList<>();
                for (FieldInfo constant : info.getEnumConstants()) {
                    constants.add(constant.getName());
                }
                return AttributeType.enumOf(info.getSimpleName(), constants);
            }
            if (info.isAnnotation()) {
                return AttributeType.tagOf(info.getSimpleName(), tagType(info));
            }
            throw new IllegalArgumentException("unsupported attribute type " + name);
        }

        /** A class file's annotation value as a plain value (see {@code TagValues}). */
        private @Nullable Object plain(@Nullable Object value) {
            if (value != null && value.getClass().isArray()) {
                List<Object> plain = new ArrayList<>();
                for (int i = 0; i < Array.getLength(value); i++) {
                    plain.add(Objects.requireNonNull(plain(Array.get(value, i)), "an array holds no null"));
                }
                return List.copyOf(plain);
            }
            return switch (value) {
                case null -> null;
                case AnnotationEnumValue constant -> constant.getValueName();
                case AnnotationClassRef type -> type.getName();
                case AnnotationInfo nested -> {
                    Map<String, Object> values = new LinkedHashMap<>();
                    List<Map.Entry<String, Object>> entries = new ArrayList<>(values(nested).entrySet());
                    entries.sort(Map.Entry.comparingByKey());
                    for (Map.Entry<String, Object> entry : entries) {
                        values.put(entry.getKey(), Objects.requireNonNull(plain(entry.getValue()), entry.getKey()));
                    }
                    yield values;
                }
                default -> value;
            };
        }
    }
}
