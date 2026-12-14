package io.pickleflow.expression.cel;

import com.google.protobuf.NullValue;
import dev.cel.common.CelAbstractSyntaxTree;
import dev.cel.common.CelOptions;
import dev.cel.common.CelValidationException;
import dev.cel.common.CelValidationResult;
import dev.cel.compiler.CelCompiler;
import dev.cel.compiler.CelCompilerBuilder;
import dev.cel.compiler.CelCompilerFactory;
import dev.cel.extensions.CelExtensions;
import dev.cel.parser.CelStandardMacro;
import dev.cel.runtime.CelEvaluationException;
import dev.cel.runtime.CelFunctionBinding;
import dev.cel.runtime.CelRuntime;
import dev.cel.runtime.CelRuntimeBuilder;
import dev.cel.runtime.CelRuntimeFactory;
import dev.cel.runtime.CelVariableResolver;
import io.avaje.spi.ServiceProvider;
import io.pickleflow.expression.api.ExpressionContext;
import io.pickleflow.expression.api.ExpressionEngine;
import io.pickleflow.expression.api.ExpressionException;
import org.jspecify.annotations.Nullable;

import java.io.Serial;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.ServiceLoader;

/**
 * {@link ExpressionEngine} backed by Google Common Expression Language (CEL).
 *
 * <p>CEL is non-Turing-complete, side-effect-free, and has no reflection escape hatches. Variables resolve against
 * {@link ExpressionContext#variable(String)}, and when {@link ExpressionContext#restricted()} is {@code false},
 * missing variables fall back to {@link ExpressionContext#bean(String)}. Because CEL has no reflection over arbitrary
 * Java classes, beans and variables exposed directly to CEL must use CEL-compatible values (maps, lists, primitives,
 * strings, or Protobuf messages) unless wrapped via custom CEL functions. Dotted configuration properties can also be
 * read with the built-in {@code prop('key')} and {@code prop('key', 'default')} functions.</p>
 */
@ServiceProvider(ExpressionEngine.class)
public final class CelExpressionEngine implements ExpressionEngine {

    /** Default maximum number of compiled CEL programs cached per runtime mode. */
    public static final int DEFAULT_CACHE_SIZE = 1024;

    private static final CelOptions RESTRICTED_OPTIONS = CelOptions.current()
            .enableHeterogeneousNumericComparisons(true)
            .maxExpressionCodePointSize(10_000)
            .maxParseRecursionDepth(64)
            .maxParseExpressionNodeCount(256)
            .comprehensionMaxIterations(1_000)
            .maxRegexProgramSize(1_000)
            .build();

    private static final ThreadLocal<@Nullable ExpressionContext> ACTIVE_CONTEXT = new ThreadLocal<>();

    private final CelCompiler unrestrictedCompiler;
    private final CelCompiler restrictedCompiler;
    private final CelRuntime unrestrictedRuntime;
    private final CelRuntime restrictedRuntime;
    private final @Nullable Map<String, CelRuntime.Program> unrestrictedCache;
    private final @Nullable Map<String, CelRuntime.Program> restrictedCache;

    /** Creates a new CEL expression engine with default settings. */
    public CelExpressionEngine() {
        this(builder());
    }

    private CelExpressionEngine(Builder builder) {
        List<CelCustomizer> ordered = builder.customizers.stream()
                .sorted(Comparator.comparingInt(CelCustomizer::order))
                .toList();

        CelCompilerBuilder restrictedCompilerBuilder = baseCompilerBuilder().setOptions(RESTRICTED_OPTIONS);
        for (CelCustomizer customizer : ordered) {
            customizer.customizeRestrictedCompiler(restrictedCompilerBuilder);
        }
        this.restrictedCompiler = restrictedCompilerBuilder.build();

        CelCompilerBuilder unrestrictedCompilerBuilder = baseCompilerBuilder();
        for (CelCustomizer customizer : ordered) {
            customizer.customizeCompiler(unrestrictedCompilerBuilder);
        }
        this.unrestrictedCompiler = unrestrictedCompilerBuilder.build();

        CelRuntimeBuilder restrictedBuilder = baseRuntimeBuilder().setOptions(RESTRICTED_OPTIONS);
        for (CelCustomizer customizer : ordered) {
            customizer.customizeRestrictedRuntime(restrictedBuilder);
        }
        this.restrictedRuntime = restrictedBuilder.build();

        CelRuntimeBuilder unrestrictedBuilder = baseRuntimeBuilder();
        if (!builder.functions.isEmpty()) {
            unrestrictedBuilder.addFunctionBindings(builder.functions);
        }
        for (CelCustomizer customizer : ordered) {
            customizer.customizeRuntime(unrestrictedBuilder);
        }
        this.unrestrictedRuntime = unrestrictedBuilder.build();

        if (builder.cacheSize > 0) {
            this.unrestrictedCache = Collections.synchronizedMap(new BoundedLruCache<>(builder.cacheSize));
            this.restrictedCache = Collections.synchronizedMap(new BoundedLruCache<>(builder.cacheSize));
        } else {
            this.unrestrictedCache = null;
            this.restrictedCache = null;
        }
    }

    private static CelCompilerBuilder baseCompilerBuilder() {
        return CelCompilerFactory.standardCelCompilerBuilder()
                .setStandardMacros(CelStandardMacro.STANDARD_MACROS)
                .addLibraries(
                        CelExtensions.strings(),
                        CelExtensions.math(),
                        CelExtensions.sets(),
                        CelExtensions.lists(),
                        CelExtensions.bindings(),
                        CelExtensions.optional(),
                        CelExtensions.comprehensions(),
                        CelExtensions.regex());
    }

    private static CelRuntimeBuilder baseRuntimeBuilder() {
        return CelRuntimeFactory.plannerRuntimeBuilder()
                .addFunctionBindings(CelFunctionBinding.fromOverloads(
                        "prop",
                        CelFunctionBinding.from("prop_string", String.class, CelExpressionEngine::lookupProperty),
                        CelFunctionBinding.from("prop_string_string", String.class, String.class,
                                CelExpressionEngine::lookupProperty),
                        CelFunctionBinding.from("prop_string_long", String.class, Long.class,
                                CelExpressionEngine::lookupProperty),
                        CelFunctionBinding.from("prop_string_bool", String.class, Boolean.class,
                                CelExpressionEngine::lookupProperty),
                        CelFunctionBinding.from("prop_string_double", String.class, Double.class,
                                CelExpressionEngine::lookupProperty)))
                .addLibraries(
                        CelExtensions.strings(),
                        CelExtensions.math(),
                        CelExtensions.sets(),
                        CelExtensions.lists(),
                        CelExtensions.optional(),
                        CelExtensions.comprehensions(),
                        CelExtensions.regex());
    }

    /**
     * Starts a fluent {@link Builder} for configuring a {@link CelExpressionEngine}.
     *
     * @return new builder
     */
    public static Builder builder() {
        return new Builder();
    }

    @Override
    public void validate(String expression) throws ExpressionException {
        Objects.requireNonNull(expression, "expression");
        parseAst(expression, unrestrictedCompiler);
    }

    @Override
    public <T> Optional<T> evaluate(String expression, ExpressionContext context, Class<T> clazz)
            throws ExpressionException, ClassCastException {
        Objects.requireNonNull(expression, "expression");
        Objects.requireNonNull(context, "context");
        Objects.requireNonNull(clazz, "clazz");

        CelRuntime.Program program = programFor(expression, context.restricted());
        Map<String, Optional<Object>> memo = new HashMap<>();
        CelVariableResolver resolver = name -> memo.computeIfAbsent(name, key -> resolveVariable(key, context));
        ExpressionContext previous = ACTIVE_CONTEXT.get();
        ACTIVE_CONTEXT.set(context);
        Object raw;
        try {
            raw = program.eval(resolver);
        } catch (CelEvaluationException e) {
            throw new ExpressionException("Failed evaluating CEL expression '" + expression + "': " + e.getMessage(), e);
        } catch (ExpressionException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new ExpressionException("Failed evaluating CEL expression '" + expression + "': " + e.getMessage(), e);
        } finally {
            if (previous == null) {
                ACTIVE_CONTEXT.remove();
            } else {
                ACTIVE_CONTEXT.set(previous);
            }
        }
        if (raw == null || raw == NullValue.NULL_VALUE || raw instanceof dev.cel.common.values.NullValue) {
            return Optional.empty();
        }
        return Optional.of(convertResult(expression, raw, clazz));
    }

    private CelRuntime.Program programFor(String expression, boolean restricted) {
        Map<String, CelRuntime.Program> targetCache = restricted ? restrictedCache : unrestrictedCache;
        if (targetCache == null) {
            return compileProgram(expression, restricted);
        }
        CelRuntime.Program cached = targetCache.get(expression);
        if (cached != null) {
            return cached;
        }
        CelRuntime.Program compiled = compileProgram(expression, restricted);
        targetCache.putIfAbsent(expression, compiled);
        return compiled;
    }

    private CelRuntime.Program compileProgram(String expression, boolean restricted) {
        CelCompiler targetCompiler = restricted ? restrictedCompiler : unrestrictedCompiler;
        CelAbstractSyntaxTree ast = parseAst(expression, targetCompiler);
        CelRuntime targetRuntime = restricted ? restrictedRuntime : unrestrictedRuntime;
        try {
            return targetRuntime.createProgram(ast);
        } catch (CelEvaluationException e) {
            throw new ExpressionException(
                    "Failed planning CEL expression '" + expression + "': " + e.getMessage(), e);
        }
    }

    private static CelAbstractSyntaxTree parseAst(String expression, CelCompiler targetCompiler) {
        CelValidationResult parsed = targetCompiler.parse(expression);
        if (parsed.hasError()) {
            throw new ExpressionException(
                    "Invalid CEL expression '" + expression + "': " + parsed.getErrorString());
        }
        try {
            return parsed.getAst();
        } catch (CelValidationException e) {
            throw new ExpressionException("Invalid CEL expression '" + expression + "': " + e.getMessage(), e);
        }
    }

    private static final class BoundedLruCache<V> extends LinkedHashMap<String, V> {

        @Serial
        private static final long serialVersionUID = 1L;
        private final int maxEntries;

        private BoundedLruCache(int maxEntries) {
            super(Math.min(maxEntries, 64), 0.75f, true);
            this.maxEntries = maxEntries;
        }

        @Override
        protected boolean removeEldestEntry(Map.Entry<String, V> eldest) {
            return size() > maxEntries;
        }
    }

    private static Object lookupProperty(String key) {
        ExpressionContext context = ACTIVE_CONTEXT.get();
        if (context == null) {
            return NullValue.NULL_VALUE;
        }
        return context.variable(key)
                .map(CelExpressionEngine::normalizeForCel)
                .orElse(NullValue.NULL_VALUE);
    }

    private static Object lookupProperty(String key, String defaultValue) {
        ExpressionContext context = ACTIVE_CONTEXT.get();
        if (context == null) {
            return defaultValue;
        }
        return context.variable(key)
                .map(CelExpressionEngine::normalizeForCel)
                .orElse(defaultValue);
    }

    private static Object lookupProperty(String key, Long defaultValue) {
        ExpressionContext context = ACTIVE_CONTEXT.get();
        if (context == null) {
            return defaultValue;
        }
        Optional<Object> value = context.variable(key);
        if (value.isEmpty()) {
            return defaultValue;
        }
        Object raw = value.get();
        if (raw instanceof Number number) {
            return number.longValue();
        }
        if (raw instanceof String text) {
            return Long.valueOf(text.trim());
        }
        throw new IllegalArgumentException(
                "Cannot convert property '" + key + "' of type " + raw.getClass().getName() + " to Long");
    }

    private static Object lookupProperty(String key, Boolean defaultValue) {
        ExpressionContext context = ACTIVE_CONTEXT.get();
        if (context == null) {
            return defaultValue;
        }
        Optional<Object> value = context.variable(key);
        if (value.isEmpty()) {
            return defaultValue;
        }
        Object raw = value.get();
        if (raw instanceof Boolean bool) {
            return bool;
        }
        if (raw instanceof String text) {
            String normalized = text.trim();
            if ("true".equalsIgnoreCase(normalized)) {
                return true;
            }
            if ("false".equalsIgnoreCase(normalized)) {
                return false;
            }
        }
        throw new IllegalArgumentException(
                "Cannot convert property '" + key + "' of type " + raw.getClass().getName() + " to Boolean");
    }

    private static Object lookupProperty(String key, Double defaultValue) {
        ExpressionContext context = ACTIVE_CONTEXT.get();
        if (context == null) {
            return defaultValue;
        }
        Optional<Object> value = context.variable(key);
        if (value.isEmpty()) {
            return defaultValue;
        }
        Object raw = value.get();
        if (raw instanceof Number number) {
            return number.doubleValue();
        }
        if (raw instanceof String text) {
            return Double.valueOf(text.trim());
        }
        throw new IllegalArgumentException(
                "Cannot convert property '" + key + "' of type " + raw.getClass().getName() + " to Double");
    }

    private static Optional<Object> resolveVariable(String name, ExpressionContext context) {
        Optional<Object> variable = context.variable(name);
        if (variable.isPresent()) {
            return Optional.of(normalizeForCel(variable.get()));
        }
        if (!context.restricted()) {
            Optional<Object> bean = context.bean(name);
            if (bean.isPresent()) {
                return Optional.of(normalizeForCel(bean.get()));
            }
        }
        return Optional.empty();
    }

    private static Object normalizeForCel(Object value) {
        return normalizeForCel(value, new IdentityHashMap<>());
    }

    private static Object normalizeForCel(Object value, IdentityHashMap<Object, Boolean> visiting) {
        return switch (value) {
            case Integer i -> Long.valueOf(i.longValue());
            case Short s -> Long.valueOf(s.longValue());
            case Byte b -> Long.valueOf(b.longValue());
            case Float f -> Double.valueOf(f.doubleValue());
            case Map<?, ?> map -> normalizeMap(map, visiting);
            case List<?> list -> normalizeList(list, visiting);
            default -> value;
        };
    }

    private static Map<Object, Object> normalizeMap(Map<?, ?> map, IdentityHashMap<Object, Boolean> visiting) {
        if (map.isEmpty()) {
            return Map.of();
        }
        if (visiting.put(map, Boolean.TRUE) != null) {
            throw new ExpressionException("Cyclic reference detected while normalizing CEL value");
        }
        try {
            Map<Object, Object> copy = new LinkedHashMap<>(map.size());
            map.forEach((key, val) -> {
                if (key != null) {
                    Object normalizedKey = normalizeForCel(key, visiting);
                    Object normalizedVal = val == null ? NullValue.NULL_VALUE : normalizeForCel(val, visiting);
                    copy.put(normalizedKey, normalizedVal);
                }
            });
            return Collections.unmodifiableMap(copy);
        } finally {
            visiting.remove(map);
        }
    }

    private static List<Object> normalizeList(List<? extends @Nullable Object> list,
                                              IdentityHashMap<Object, Boolean> visiting) {
        if (list.isEmpty()) {
            return List.of();
        }
        if (visiting.put(list, Boolean.TRUE) != null) {
            throw new ExpressionException("Cyclic reference detected while normalizing CEL value");
        }
        try {
            List<Object> copy = new ArrayList<>(list.size());
            for (Object item : list) {
                copy.add(item == null ? NullValue.NULL_VALUE : normalizeForCel(item, visiting));
            }
            return Collections.unmodifiableList(copy);
        } finally {
            visiting.remove(list);
        }
    }

    @SuppressWarnings("unchecked")
    private static <T> T convertResult(String expression, Object raw, Class<T> clazz) {
        Class<?> targetClass = boxPrimitive(clazz);
        if (targetClass.isInstance(raw)) {
            return (T) targetClass.cast(raw);
        }
        if (targetClass == String.class) {
            return (T) targetClass.cast(String.valueOf(raw));
        }
        if (raw instanceof Long number) {
            if (targetClass == Integer.class) {
                try {
                    return (T) targetClass.cast(Math.toIntExact(number));
                } catch (ArithmeticException e) {
                    throw conversionFailure(expression, raw, clazz, e);
                }
            }
            if (targetClass == Short.class) {
                if (number < Short.MIN_VALUE || number > Short.MAX_VALUE) {
                    throw conversionFailure(expression, raw, clazz, null);
                }
                return (T) targetClass.cast((short) number.longValue());
            }
            if (targetClass == Byte.class) {
                if (number < Byte.MIN_VALUE || number > Byte.MAX_VALUE) {
                    throw conversionFailure(expression, raw, clazz, null);
                }
                return (T) targetClass.cast((byte) number.longValue());
            }
            if (targetClass == Double.class) {
                return (T) targetClass.cast(number.doubleValue());
            }
            if (targetClass == Float.class) {
                return (T) targetClass.cast(number.floatValue());
            }
        }
        if (raw instanceof Double number && targetClass == Float.class) {
            if (Double.isFinite(number) && Math.abs(number) > Float.MAX_VALUE) {
                throw conversionFailure(expression, raw, clazz, null);
            }
            return (T) targetClass.cast(number.floatValue());
        }
        throw conversionFailure(expression, raw, clazz, null);
    }

    private static ClassCastException conversionFailure(String expression,
                                                        Object raw,
                                                        Class<?> clazz,
                                                        @Nullable Throwable cause) {
        ClassCastException failure = new ClassCastException("Expression '" + expression + "' evaluated to "
                + raw.getClass().getName() + ", which cannot be converted to " + clazz.getName());
        if (cause != null) {
            failure.initCause(cause);
        }
        return failure;
    }

    private static Class<?> boxPrimitive(Class<?> type) {
        if (!type.isPrimitive()) {
            return type;
        }
        if (type == int.class) {
            return Integer.class;
        }
        if (type == boolean.class) {
            return Boolean.class;
        }
        if (type == long.class) {
            return Long.class;
        }
        if (type == double.class) {
            return Double.class;
        }
        if (type == float.class) {
            return Float.class;
        }
        if (type == short.class) {
            return Short.class;
        }
        if (type == byte.class) {
            return Byte.class;
        }
        if (type == char.class) {
            return Character.class;
        }
        return type;
    }

    /**
     * Fluent builder configuring a {@link CelExpressionEngine}.
     */
    public static final class Builder {

        private int cacheSize = DEFAULT_CACHE_SIZE;
        private final List<CelFunctionBinding> functions = new ArrayList<>();
        private final List<CelCustomizer> customizers = new ArrayList<>();

        private Builder() {
        }

        /**
         * Sets the maximum number of compiled CEL programs to cache per mode ({@code 0} disables caching).
         *
         * @param maxEntries maximum cached programs
         * @return this builder
         * @throws IllegalArgumentException if {@code maxEntries} is negative
         */
        public Builder cacheSize(int maxEntries) {
            if (maxEntries < 0) {
                throw new IllegalArgumentException("cacheSize must not be negative: " + maxEntries);
            }
            this.cacheSize = maxEntries;
            return this;
        }

        /**
         * Registers a custom CEL function binding for unrestricted evaluations.
         *
         * @param binding CEL function binding
         * @return this builder
         */
        public Builder function(CelFunctionBinding binding) {
            this.functions.add(Objects.requireNonNull(binding, "binding"));
            return this;
        }

        /**
         * Registers a {@link CelCustomizer}.
         *
         * @param customizer CEL customizer
         * @return this builder
         */
        public Builder customizer(CelCustomizer customizer) {
            this.customizers.add(Objects.requireNonNull(customizer, "customizer"));
            return this;
        }

        /**
         * Discovers {@link CelCustomizer} services via {@link ServiceLoader} using {@code loader}.
         *
         * @param loader class loader for service discovery
         * @return this builder
         */
        @SuppressWarnings("Java9UndeclaredServiceUsage") // module has no module-info (dev.cel is unmodularized)
        public Builder discover(ClassLoader loader) {
            Objects.requireNonNull(loader, "loader");
            ServiceLoader.load(CelCustomizer.class, loader).stream()
                    .map(ServiceLoader.Provider::get)
                    .forEach(this.customizers::add);
            return this;
        }

        /**
         * Builds the configured {@link CelExpressionEngine}.
         *
         * @return configured engine
         */
        public CelExpressionEngine build() {
            return new CelExpressionEngine(this);
        }
    }
}
