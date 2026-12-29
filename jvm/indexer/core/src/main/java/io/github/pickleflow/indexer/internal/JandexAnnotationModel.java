package io.github.pickleflow.indexer.internal;

import io.github.pickleflow.annotation.api.AnnotationModel;
import io.github.pickleflow.annotation.api.ComposedAnnotations;
import org.jboss.jandex.AnnotationInstance;
import org.jboss.jandex.AnnotationTarget;
import org.jboss.jandex.AnnotationValue;
import org.jboss.jandex.ClassInfo;
import org.jboss.jandex.DotName;
import org.jboss.jandex.IndexView;
import org.jboss.jandex.Indexer;
import org.jboss.jandex.MethodInfo;
import org.jboss.jandex.Type;
import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * {@link AnnotationModel} adapter over a Jandex {@link IndexView}, supporting Java, Kotlin, Groovy, and Scala bytecode
 * without classloading or {@code javac} annotation processing.
 *
 * <p>Scoped to one indexing run: caches resolved annotation members, binary names, and default-merged values.</p>
 *
 * @since 0.1.0
 */
public final class JandexAnnotationModel implements AnnotationModel<ClassInfo, AnnotationInstance> {

    static final DotName ALIAS_FOR = DotName.createSimple(ComposedAnnotations.ALIAS_FOR);

    @FunctionalInterface
    public interface ClassBytesLookup {
        @Nullable InputStream open(String resourcePath);
    }

    private final IndexView index;
    private final @Nullable ClassBytesLookup lookup;
    private final Map<DotName, @Nullable ClassInfo> externalClasses = new HashMap<>();
    private final Map<DotName, List<AnnotationModel.Member>> attributesCache = new HashMap<>();
    private final IdentityHashMap<AnnotationInstance, Map<String, Object>> valuesCache = new IdentityHashMap<>();
    private final Map<DotName, Map<DotName, Boolean>> carrierCache = new HashMap<>();

    JandexAnnotationModel(IndexView index) {
        this(index, null);
    }

    public JandexAnnotationModel(IndexView index, @Nullable ClassBytesLookup lookup) {
        this.index = Objects.requireNonNull(index, "index");
        this.lookup = lookup;
    }

    IndexView index() {
        return index;
    }

    @Nullable ClassInfo resolve(DotName name) {
        ClassInfo found = index.getClassByName(name);
        if (found != null) {
            return found;
        }
        if (externalClasses.containsKey(name)) {
            return externalClasses.get(name);
        }
        ClassInfo loaded = null;
        if (lookup != null) {
            String path = name.toString().replace('.', '/') + ".class";
            try (InputStream in = lookup.open(path)) {
                if (in != null) {
                    Indexer mini = new Indexer();
                    mini.index(in);
                    loaded = mini.complete().getClassByName(name);
                }
            } catch (IOException e) {
                throw new UncheckedIOException("cannot read class bytes for " + name, e);
            }
        }
        externalClasses.put(name, loaded);
        return loaded;
    }

    @Override
    public String binaryName(ClassInfo type) {
        return type.name().toString();
    }

    @Override
    public String simpleName(ClassInfo type) {
        return type.simpleName();
    }

    @Override
    public List<AnnotationInstance> directAnnotations(ClassInfo type) {
        List<AnnotationInstance> direct = type.declaredAnnotations();
        return direct.isEmpty() ? List.of() : direct;
    }

    @Override
    public String annotationName(AnnotationInstance usage) {
        return usage.name().toString();
    }

    @Override
    public @Nullable ClassInfo annotationType(AnnotationInstance usage) {
        return resolve(usage.name());
    }

    @Override
    public Map<String, Object> annotationValues(AnnotationInstance usage) {
        return values(usage);
    }

    @Override
    public List<AnnotationModel.Member> attributes(ClassInfo type) {
        List<AnnotationModel.Member> cached = attributesCache.get(type.name());
        if (cached != null) {
            return cached;
        }
        List<MethodInfo> methods = new ArrayList<>();
        for (MethodInfo method : type.methods()) {
            if (!Modifier.isStatic(method.flags()) && method.parametersCount() == 0
                    && !method.name().startsWith("<")) {
                methods.add(method);
            }
        }
        methods.sort(Comparator.comparing(MethodInfo::name));
        String ownerName = binaryName(type);
        List<AnnotationModel.Member> members = new ArrayList<>(methods.size());
        for (MethodInfo method : methods) {
            AnnotationInstance alias = method.declaredAnnotation(ALIAS_FOR);
            AnnotationModel.AliasMeta aliasMeta = null;
            if (alias != null) {
                Map<String, Object> aliasValues = values(alias);
                Object aliased = aliasValues.get("annotation");
                String targetAnnotation = aliased instanceof Type mirror
                        ? mirror.name().toString()
                        : (aliased instanceof String text ? text : "");
                String targetAttribute = aliasValues.get("attribute") instanceof String text ? text : "";
                aliasMeta = new AnnotationModel.AliasMeta(targetAnnotation, targetAttribute);
            }
            AnnotationValue defaultValue = method.defaultValue();
            String name = method.name();
            members.add(new AnnotationModel.Member(
                    name,
                    ownerName + "." + name + "()",
                    defaultValue != null ? plain(defaultValue) : null,
                    defaultValue != null,
                    aliasMeta));
        }
        List<AnnotationModel.Member> result = List.copyOf(members);
        attributesCache.put(type.name(), result);
        return result;
    }

    @Override
    public @Nullable Object plainValue(@Nullable Object rawValue) {
        return rawValue instanceof AnnotationValue value ? plain(value) : rawValue;
    }

    @Override
    public List<AnnotationInstance> repeatedAnnotations(AnnotationInstance usage) {
        AnnotationValue value = usage.value();
        if (value == null || value.kind() != AnnotationValue.Kind.ARRAY) {
            return List.of();
        }
        List<AnnotationValue> items = value.asArrayList();
        List<AnnotationInstance> nested = new ArrayList<>(items.size());
        for (AnnotationValue item : items) {
            if (item.kind() == AnnotationValue.Kind.NESTED) {
                nested.add(item.asNested());
            }
        }
        return nested;
    }

    /** Cached variant of {@link ComposedAnnotations#isCarrier}. */
    boolean isCarrier(ClassInfo type, String targetFqn) {
        DotName target = DotName.createSimple(targetFqn);
        return carrierCache.computeIfAbsent(target, ignored -> new HashMap<>())
                .computeIfAbsent(type.name(), ignored -> ComposedAnnotations.isCarrier(this, type, targetFqn));
    }

    /** Direct annotation values merged with defaults declared on the annotation class in the index or classpath. */
    Map<String, Object> values(AnnotationInstance usage) {
        Map<String, Object> cached = valuesCache.get(usage);
        if (cached != null) {
            return cached;
        }
        Map<String, Object> values = new LinkedHashMap<>();
        for (AnnotationValue value : rawValuesWithDefaults(usage)) {
            values.put(value.name(), plain(value));
        }
        valuesCache.put(usage, values);
        return values;
    }

    List<AnnotationValue> rawValuesWithDefaults(AnnotationInstance usage) {
        if (index.getClassByName(usage.name()) != null) {
            return usage.valuesWithDefaults(index);
        }
        ClassInfo def = resolve(usage.name());
        if (def == null) {
            return usage.values();
        }
        Map<String, AnnotationValue> merged = new LinkedHashMap<>();
        for (MethodInfo method : def.methods()) {
            AnnotationValue defaultValue = method.defaultValue();
            if (defaultValue != null && !Modifier.isStatic(method.flags()) && method.parametersCount() == 0) {
                merged.put(method.name(), defaultValue);
            }
        }
        for (AnnotationValue value : usage.values()) {
            merged.put(value.name(), value);
        }
        return new ArrayList<>(merged.values());
    }

    /** Direct annotations declared on any Jandex {@link AnnotationTarget}. */
    static List<AnnotationInstance> annotationsOf(AnnotationTarget target) {
        return switch (target.kind()) {
            case CLASS -> target.asClass().declaredAnnotations();
            case METHOD -> target.asMethod().declaredAnnotations();
            case METHOD_PARAMETER -> target.asMethodParameter().declaredAnnotations();
            default -> List.of();
        };
    }

    static @Nullable AnnotationInstance directAnnotation(AnnotationTarget target, DotName name) {
        for (AnnotationInstance instance : annotationsOf(target)) {
            if (instance.name().equals(name)) {
                return instance;
            }
        }
        return null;
    }

    /** Converts a Jandex {@link AnnotationValue} into plain Java data matching {@link AnnotationModel}. */
    static Object plain(AnnotationValue value) {
        return switch (value.kind()) {
            case BOOLEAN -> value.asBoolean();
            case BYTE -> value.asByte();
            case SHORT -> value.asShort();
            case INTEGER -> value.asInt();
            case LONG -> value.asLong();
            case FLOAT -> value.asFloat();
            case DOUBLE -> value.asDouble();
            case CHARACTER -> value.asChar();
            case STRING -> value.asString();
            case ENUM -> value.asEnum();
            case CLASS -> value.asClass();
            case NESTED -> value.asNested();
            case ARRAY -> {
                List<AnnotationValue> raw = value.asArrayList();
                List<Object> items = new ArrayList<>(raw.size());
                for (AnnotationValue item : raw) {
                    items.add(plain(item));
                }
                yield items;
            }
            case UNKNOWN -> value.toString();
        };
    }

    /** Plain value suitable for tag filter matching (types as binary names, nested annotations as maps). */
    static Object filterPlain(AnnotationValue value) {
        return switch (value.kind()) {
            case CLASS -> value.asClass().name().toString().replace('$', '.');
            case NESTED -> {
                Map<String, Object> entries = new LinkedHashMap<>();
                for (AnnotationValue nested : value.asNested().values()) {
                    entries.put(nested.name(), filterPlain(nested));
                }
                yield entries;
            }
            case ARRAY -> {
                List<AnnotationValue> raw = value.asArrayList();
                List<Object> items = new ArrayList<>(raw.size());
                for (AnnotationValue item : raw) {
                    items.add(filterPlain(item));
                }
                yield items;
            }
            default -> plain(value);
        };
    }

    static List<String> strings(@Nullable Object value) {
        List<String> strings = new ArrayList<>();
        if (value instanceof List<?> list) {
            for (Object item : list) {
                if (item instanceof String text) {
                    strings.add(text);
                }
            }
        } else if (value instanceof String text) {
            strings.add(text);
        }
        return strings;
    }

    static <E extends Enum<E>> E enumValue(Class<E> type, @Nullable Object value, E fallback) {
        if (value instanceof String name) {
            for (E constant : type.getEnumConstants()) {
                if (constant.name().equals(name)) {
                    return constant;
                }
            }
        }
        return fallback;
    }

    /** Erased Java type name matching {@code ElementAnnotations.erased}: e.g., {@code java.util.List}, {@code int}. */
    static String erased(Type type) {
        return switch (type.kind()) {
            case CLASS, PARAMETERIZED_TYPE -> type.name().toString().replace('$', '.');
            case ARRAY -> erased(type.asArrayType().constituent()) + "[]".repeat(type.asArrayType().dimensions());
            case PRIMITIVE -> type.asPrimitiveType().name().toString();
            case VOID -> "void";
            case TYPE_VARIABLE -> type.asTypeVariable().bounds().isEmpty()
                    ? "java.lang.Object" : erased(type.asTypeVariable().bounds().get(0));
            default -> type.toString();
        };
    }

    /** Binary class name matching {@code Elements.getBinaryName}: preserves {@code $} for nested types. */
    static String binaryType(Type type) {
        return switch (type.kind()) {
            case CLASS, PARAMETERIZED_TYPE -> type.name().toString();
            case ARRAY -> binaryType(type.asArrayType().constituent()) + "[]".repeat(type.asArrayType().dimensions());
            case PRIMITIVE -> type.asPrimitiveType().name().toString();
            case VOID -> "void";
            default -> type.toString();
        };
    }

    static String simpleType(Type type) {
        return switch (type.kind()) {
            case CLASS, PARAMETERIZED_TYPE -> {
                String full = type.name().toString();
                int sep = Math.max(full.lastIndexOf('.'), full.lastIndexOf('$'));
                yield sep >= 0 ? full.substring(sep + 1) : full;
            }
            default -> erased(type);
        };
    }
}
