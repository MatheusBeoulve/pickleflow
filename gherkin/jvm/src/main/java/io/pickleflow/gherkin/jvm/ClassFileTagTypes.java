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
import io.pickleflow.annotation.api.AliasFor;
import io.pickleflow.gherkin.model.annotation.AnnotationModel;
import io.pickleflow.gherkin.model.annotation.ComposedAnnotations;
import io.pickleflow.gherkin.model.tag.AttributeType;
import io.pickleflow.gherkin.model.tag.Meta;
import io.pickleflow.gherkin.model.tag.TagType;
import io.pickleflow.gherkin.model.tag.TagTypeReader;
import org.jspecify.annotations.Nullable;

import java.lang.reflect.Array;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;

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
                if (info.isPrivate()) {
                    continue;
                }
                try {
                    if (TagTypeReader.isMeta(reader, info)) {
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

    private static final class Reader implements TagTypeReader.TagAnnotationModel<ClassInfo, AnnotationInfo> {

        private final Map<String, TagType> types = new HashMap<>();

        TagType tagType(ClassInfo info) {
            TagType known = types.get(info.getName());
            if (known != null) {
                return known;
            }
            TagType type = TagTypeReader.read(this, info, this::tagType);
            types.put(info.getName(), type);
            return type;
        }

        @Override
        public String binaryName(ClassInfo type) {
            return type.getName();
        }

        @Override
        public String simpleName(ClassInfo type) {
            return type.getSimpleName();
        }

        @Override
        public List<AnnotationInfo> directAnnotations(ClassInfo type) {
            return type.getAnnotationInfo().directOnly();
        }

        /** The annotation {@code fqn} declared on {@code type} itself (ClassGraph also lists meta-annotations). */
        @Override
        public @Nullable AnnotationInfo directAnnotation(ClassInfo type, String fqn) {
            for (AnnotationInfo annotation : type.getAnnotationInfo().directOnly()) {
                if (annotation.getName().equals(fqn)) {
                    return annotation;
                }
            }
            return null;
        }

        @Override
        public String annotationName(AnnotationInfo usage) {
            return usage.getName();
        }

        @Override
        public @Nullable ClassInfo annotationType(AnnotationInfo usage) {
            return usage.getClassInfo();
        }

        @Override
        public Map<String, Object> annotationValues(AnnotationInfo usage) {
            return values(usage);
        }

        @Override
        public List<AnnotationModel.Member> attributes(ClassInfo type) {
            Map<String, Object> defaults = new HashMap<>();
            for (AnnotationParameterValue parameter : type.getAnnotationDefaultParameterValues()) {
                defaults.put(parameter.getName(), parameter.getValue());
            }
            List<MethodInfo> methods = new ArrayList<>(type.getDeclaredMethodInfo());
            methods.removeIf(method -> method.isStatic() || method.isSynthetic()
                    || method.getParameterInfo().length > 0 || method.getName().startsWith("<"));
            methods.sort(Comparator.comparing(MethodInfo::getName));
            List<AnnotationModel.Member> members = new ArrayList<>(methods.size());
            for (MethodInfo method : methods) {
                AnnotationInfo alias = method.getAnnotationInfo(ComposedAnnotations.ALIAS_FOR);
                AnnotationModel.AliasMeta aliasMeta = null;
                if (alias != null) {
                    Map<String, Object> aliasValues = values(alias);
                    String targetAnnotation = aliasValues.get("annotation") instanceof AnnotationClassRef ref
                            ? ref.getName() : "";
                    String targetAttribute = aliasValues.get("attribute") instanceof String attr ? attr : "";
                    aliasMeta = new AnnotationModel.AliasMeta(targetAnnotation, targetAttribute);
                }
                boolean hasDefault = defaults.containsKey(method.getName());
                members.add(new AnnotationModel.Member(
                        method.getName(),
                        type.getName() + "." + method.getName() + "()",
                        hasDefault ? defaults.get(method.getName()) : null,
                        hasDefault,
                        aliasMeta));
            }
            return members;
        }

        @Override
        public AttributeType attributeType(ClassInfo type,
                                           AnnotationModel.Member member,
                                           Function<ClassInfo, @Nullable TagType> nestedTagType) {
            MethodInfo method = findMethod(type, member.name());
            return attributeType(method.getTypeSignatureOrTypeDescriptor().getResultType(), nestedTagType);
        }

        @Override
        public @Nullable Object plainValue(@Nullable Object rawValue) {
            return plain(rawValue);
        }

        @Override
        public boolean isDirectlyDeprecated(ClassInfo type) {
            return directAnnotation(type, ComposedAnnotations.DEPRECATED) != null;
        }

        @Override
        public void validateMetaOverrideType(ClassInfo type,
                                             AnnotationModel.Member member,
                                             String targetMetaAttr,
                                             Class<?> expectedType) {
            MethodInfo method = findMethod(type, member.name());
            TypeSignature signature = method.getTypeSignatureOrTypeDescriptor().getResultType();
            if (!matchesType(signature, expectedType)) {
                throw new IllegalStateException("@AliasFor on " + member.description() + " must return "
                        + expectedType.getName() + " to override @Meta." + targetMetaAttr);
            }
        }

        private static MethodInfo findMethod(ClassInfo type, String name) {
            for (MethodInfo method : type.getDeclaredMethodInfo()) {
                if (!method.isStatic() && !method.isSynthetic() && method.getParameterInfo().length == 0
                        && method.getName().equals(name)) {
                    return method;
                }
            }
            throw new IllegalStateException("Missing attribute method '" + name + "' on " + type.getName());
        }

        private static boolean matchesType(TypeSignature signature, Class<?> expectedType) {
            if (expectedType.isArray()) {
                return signature instanceof ArrayTypeSignature array
                        && matchesType(array.getElementTypeSignature(), expectedType.getComponentType());
            }
            if (expectedType.isPrimitive()) {
                return signature instanceof BaseTypeSignature base
                        && base.getTypeStr().equals(expectedType.getName());
            }
            return signature instanceof ClassRefTypeSignature ref
                    && ref.getFullyQualifiedClassName().equals(expectedType.getName());
        }

        private static Map<String, Object> values(AnnotationInfo annotation) {
            Map<String, Object> values = new LinkedHashMap<>();
            for (AnnotationParameterValue parameter : annotation.getParameterValues(true)) {
                values.put(parameter.getName(), parameter.getValue());
            }
            return values;
        }

        private AttributeType attributeType(TypeSignature signature, Function<ClassInfo, @Nullable TagType> nestedTagType) {
            return switch (signature) {
                case ArrayTypeSignature array -> {
                    AttributeType element = attributeType(array.getElementTypeSignature(), nestedTagType);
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
                case ClassRefTypeSignature ref -> classType(ref, nestedTagType);
                default -> throw new IllegalArgumentException("unsupported attribute type " + signature);
            };
        }

        private AttributeType classType(ClassRefTypeSignature ref, Function<ClassInfo, @Nullable TagType> nestedTagType) {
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
                return AttributeType.tagOf(info.getSimpleName(),
                        Objects.requireNonNull(nestedTagType.apply(info), name));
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
