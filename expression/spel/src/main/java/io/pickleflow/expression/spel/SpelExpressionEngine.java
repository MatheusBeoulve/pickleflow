package io.pickleflow.expression.spel;

import io.avaje.spi.ServiceProvider;
import io.pickleflow.expression.api.ExpressionContext;
import io.pickleflow.expression.api.ExpressionEngine;
import io.pickleflow.expression.api.ExpressionException;
import org.jspecify.annotations.Nullable;
import org.springframework.core.convert.ConversionException;
import org.springframework.core.convert.TypeDescriptor;
import org.springframework.expression.AccessException;
import org.springframework.expression.BeanResolver;
import org.springframework.expression.ConstructorResolver;
import org.springframework.expression.EvaluationContext;
import org.springframework.expression.EvaluationException;
import org.springframework.expression.Expression;
import org.springframework.expression.ExpressionParser;
import org.springframework.expression.IndexAccessor;
import org.springframework.expression.MethodResolver;
import org.springframework.expression.OperatorOverloader;
import org.springframework.expression.ParseException;
import org.springframework.expression.PropertyAccessor;
import org.springframework.expression.TypeComparator;
import org.springframework.expression.TypeConverter;
import org.springframework.expression.TypeLocator;
import org.springframework.expression.TypedValue;
import org.springframework.expression.spel.standard.SpelExpressionParser;
import org.springframework.expression.spel.support.DataBindingPropertyAccessor;
import org.springframework.expression.spel.support.ReflectivePropertyAccessor;
import org.springframework.expression.spel.support.SimpleEvaluationContext;
import org.springframework.expression.spel.support.StandardEvaluationContext;

import java.io.Serial;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.ServiceLoader;
import java.util.Set;
import java.util.function.Supplier;

/**
 * {@link ExpressionEngine} backed by Spring Expression Language (SpEL).
 *
 * <p>Supports {@code #variable} lookups against {@link ExpressionContext#variable(String)}, {@code @bean} lookups
 * against {@link ExpressionContext#bean(String)} when unrestricted, {@link Map} property access (for example
 * {@code #scenario.name}), parsed-expression caching, custom {@link SpelCustomizer} extensions, and safe evaluation
 * via {@link SimpleEvaluationContext} when {@link ExpressionContext#restricted()} is {@code true}.</p>
 */
@ServiceProvider(ExpressionEngine.class)
public final class SpelExpressionEngine implements ExpressionEngine {

    /** Default maximum number of parsed SpEL expressions cached per engine instance. */
    public static final int DEFAULT_CACHE_SIZE = 1024;

    private static final PropertyAccessor MAP_ACCESSOR = new MapPropertyAccessor();

    private final ExpressionParser parser = new SpelExpressionParser();
    private final @Nullable Map<String, Expression> cache;
    private final Map<String, Method> functions;
    private final List<PropertyAccessor> propertyAccessors;
    private final @Nullable TypeConverter typeConverter;
    private final List<SpelCustomizer> customizers;

    /** Creates a new SpEL expression engine with default settings. */
    public SpelExpressionEngine() {
        this(builder());
    }

    private SpelExpressionEngine(Builder builder) {
        this.cache = builder.cacheSize > 0
                ? Collections.synchronizedMap(new BoundedLruCache<>(builder.cacheSize))
                : null;
        this.functions = Map.copyOf(builder.functions);
        this.propertyAccessors = List.copyOf(builder.propertyAccessors);
        this.typeConverter = builder.typeConverter;
        this.customizers = builder.customizers.stream()
                .sorted(Comparator.comparingInt(SpelCustomizer::order))
                .toList();
    }

    /**
     * Starts a fluent {@link Builder} for configuring a {@link SpelExpressionEngine}.
     *
     * @return new builder
     */
    public static Builder builder() {
        return new Builder();
    }

    @Override
    public void validate(String expression) throws ExpressionException {
        Objects.requireNonNull(expression, "expression");
        try {
            parse(expression);
        } catch (ParseException e) {
            throw new ExpressionException("Invalid SpEL expression '" + expression + "': " + e.getMessage(), e);
        }
    }

    @Override
    public <T> Optional<T> evaluate(String expression, ExpressionContext context, Class<T> clazz)
            throws ExpressionException, ClassCastException {
        Objects.requireNonNull(expression, "expression");
        Objects.requireNonNull(context, "context");
        Objects.requireNonNull(clazz, "clazz");
        Expression parsed;
        try {
            parsed = parse(expression);
        } catch (ParseException e) {
            throw new ExpressionException("Invalid SpEL expression '" + expression + "': " + e.getMessage(), e);
        }
        EvaluationContext evalContext = createEvaluationContext(context);
        Object raw;
        try {
            raw = parsed.getValue(evalContext);
        } catch (EvaluationException e) {
            throw new ExpressionException("Failed evaluating SpEL expression '" + expression + "': " + e.getMessage(), e);
        }
        if (raw == null) {
            return Optional.empty();
        }
        return Optional.of(convertResult(expression, raw, evalContext.getTypeConverter(), clazz));
    }

    private Expression parse(String expression) {
        if (cache == null) {
            return parser.parseExpression(expression);
        }
        Expression cached = cache.get(expression);
        if (cached != null) {
            return cached;
        }
        Expression parsed = parser.parseExpression(expression);
        cache.putIfAbsent(expression, parsed);
        return parsed;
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

    @SuppressWarnings("unchecked")
    private static <T> T convertResult(String expression, Object raw, TypeConverter converter, Class<T> clazz) {
        Class<?> targetClass = boxPrimitive(clazz);
        if (targetClass.isInstance(raw)) {
            return (T) targetClass.cast(raw);
        }
        TypeDescriptor sourceType = TypeDescriptor.forObject(raw);
        TypeDescriptor targetType = TypeDescriptor.valueOf(targetClass);
        if (converter.canConvert(sourceType, targetType)) {
            try {
                Object converted = converter.convertValue(raw, sourceType, targetType);
                if (targetClass.isInstance(converted)) {
                    return (T) targetClass.cast(converted);
                }
            } catch (EvaluationException | ConversionException e) {
                throw conversionFailure(expression, raw, clazz, e);
            }
        }
        if (targetClass == String.class) {
            return (T) targetClass.cast(String.valueOf(raw));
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

    private EvaluationContext createEvaluationContext(ExpressionContext context) {
        if (context.restricted()) {
            List<PropertyAccessor> accessors = new ArrayList<>(2 + propertyAccessors.size());
            accessors.add(MAP_ACCESSOR);
            accessors.addAll(propertyAccessors);
            accessors.add(DataBindingPropertyAccessor.forReadOnlyAccess());
            SimpleEvaluationContext.Builder simpleBuilder = SimpleEvaluationContext
                    .forPropertyAccessors(accessors.toArray(new PropertyAccessor[0]))
                    .withInstanceMethods()
                    .withAssignmentDisabled();
            if (typeConverter != null) {
                simpleBuilder.withTypeConverter(typeConverter);
            }
            for (SpelCustomizer customizer : customizers) {
                customizer.customizeRestricted(simpleBuilder, context);
            }
            return new ContextAdapter(simpleBuilder.build(), context);
        }
        StandardEvaluationContext standard = new StandardEvaluationContext();
        List<PropertyAccessor> accessors = new ArrayList<>(2 + propertyAccessors.size());
        accessors.add(MAP_ACCESSOR);
        accessors.addAll(propertyAccessors);
        accessors.add(new ReflectivePropertyAccessor());
        standard.setPropertyAccessors(accessors);
        if (typeConverter != null) {
            standard.setTypeConverter(typeConverter);
        }
        functions.forEach(standard::registerFunction);
        standard.setBeanResolver((evalCtx, beanName) -> {
            try {
                return context.bean(beanName)
                        .orElseThrow(() -> new AccessException("No bean named '" + beanName + "' is available"));
            } catch (RuntimeException e) {
                throw new AccessException("Failed resolving bean '" + beanName + "': " + e.getMessage(), e);
            }
        });
        for (SpelCustomizer customizer : customizers) {
            customizer.customize(standard, context);
        }
        return new ContextAdapter(standard, context);
    }

    /**
     * Fluent builder configuring a {@link SpelExpressionEngine}.
     */
    public static final class Builder {

        private int cacheSize = DEFAULT_CACHE_SIZE;
        private final Map<String, Method> functions = new LinkedHashMap<>();
        private final List<PropertyAccessor> propertyAccessors = new ArrayList<>();
        private @Nullable TypeConverter typeConverter;
        private final List<SpelCustomizer> customizers = new ArrayList<>();

        private Builder() {
        }

        /**
         * Sets the maximum number of parsed expressions to cache ({@code 0} disables caching).
         *
         * @param maxEntries maximum cached expressions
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
         * Registers a static Java method as a SpEL function {@code #name(...)} for unrestricted evaluations.
         *
         * @param name   function name
         * @param method static method to invoke
         * @return this builder
         * @throws IllegalArgumentException if {@code name} is blank or {@code method} is not static
         */
        public Builder function(String name, Method method) {
            Objects.requireNonNull(name, "name");
            Objects.requireNonNull(method, "method");
            if (name.isBlank()) {
                throw new IllegalArgumentException("Function name must not be blank");
            }
            if (!Modifier.isStatic(method.getModifiers())) {
                throw new IllegalArgumentException("SpEL function method must be static: " + method);
            }
            this.functions.put(name, method);
            return this;
        }

        /**
         * Adds a {@link PropertyAccessor} used in both unrestricted and restricted evaluation modes.
         *
         * @param accessor property accessor
         * @return this builder
         */
        public Builder propertyAccessor(PropertyAccessor accessor) {
            this.propertyAccessors.add(Objects.requireNonNull(accessor, "accessor"));
            return this;
        }

        /**
         * Configures a custom {@link TypeConverter} used in both unrestricted and restricted evaluation modes.
         *
         * @param converter SpEL type converter
         * @return this builder
         */
        public Builder typeConverter(TypeConverter converter) {
            this.typeConverter = Objects.requireNonNull(converter, "converter");
            return this;
        }

        /**
         * Registers a {@link SpelCustomizer}.
         *
         * @param customizer context customizer
         * @return this builder
         */
        public Builder customizer(SpelCustomizer customizer) {
            this.customizers.add(Objects.requireNonNull(customizer, "customizer"));
            return this;
        }

        /**
         * Discovers {@link SpelCustomizer} services via {@link ServiceLoader} using {@code loader}.
         *
         * @param loader class loader for service discovery
         * @return this builder
         */
        public Builder discover(ClassLoader loader) {
            Objects.requireNonNull(loader, "loader");
            ServiceLoader.load(SpelCustomizer.class, loader).stream()
                    .map(ServiceLoader.Provider::get)
                    .forEach(this.customizers::add);
            return this;
        }

        /**
         * Builds the configured {@link SpelExpressionEngine}.
         *
         * @return configured engine
         */
        public SpelExpressionEngine build() {
            return new SpelExpressionEngine(this);
        }
    }

    /**
     * Bridges {@link ExpressionContext#variable(String)} into a SpEL {@link EvaluationContext} while preserving
     * local SpEL variables and the underlying security/capability configuration.
     */
    private static final class ContextAdapter implements EvaluationContext {

        private final EvaluationContext delegate;
        private final ExpressionContext context;
        private final Set<String> localVariables = new HashSet<>();

        private ContextAdapter(EvaluationContext delegate, ExpressionContext context) {
            this.delegate = delegate;
            this.context = context;
        }

        @Override
        public TypedValue getRootObject() {
            return delegate.getRootObject();
        }

        @Override
        public List<PropertyAccessor> getPropertyAccessors() {
            return delegate.getPropertyAccessors();
        }

        @Override
        public List<IndexAccessor> getIndexAccessors() {
            return delegate.getIndexAccessors();
        }

        @Override
        public List<ConstructorResolver> getConstructorResolvers() {
            return delegate.getConstructorResolvers();
        }

        @Override
        public List<MethodResolver> getMethodResolvers() {
            return delegate.getMethodResolvers();
        }

        @Override
        public @Nullable BeanResolver getBeanResolver() {
            return delegate.getBeanResolver();
        }

        @Override
        public TypeLocator getTypeLocator() {
            return delegate.getTypeLocator();
        }

        @Override
        public TypeConverter getTypeConverter() {
            return delegate.getTypeConverter();
        }

        @Override
        public TypeComparator getTypeComparator() {
            return delegate.getTypeComparator();
        }

        @Override
        public OperatorOverloader getOperatorOverloader() {
            return delegate.getOperatorOverloader();
        }

        @Override
        public void setVariable(String name, @Nullable Object value) {
            localVariables.add(name);
            delegate.setVariable(name, value);
        }

        @Override
        public TypedValue assignVariable(String name, Supplier<TypedValue> valueSupplier) {
            localVariables.add(name);
            return delegate.assignVariable(name, valueSupplier);
        }

        @Override
        public boolean isAssignmentEnabled() {
            return delegate.isAssignmentEnabled();
        }

        @Override
        public @Nullable Object lookupVariable(String name) {
            if (localVariables.contains(name)) {
                return delegate.lookupVariable(name);
            }
            Object local = delegate.lookupVariable(name);
            if (local != null) {
                return local;
            }
            return context.variable(name).orElse(null);
        }
    }

    /**
     * Read-only {@link PropertyAccessor} for {@link Map} instances so {@code #scenario.name} works without
     * {@code spring-context}'s {@code MapAccessor}.
     */
    private static final class MapPropertyAccessor implements PropertyAccessor {

        @Override
        public Class<?>[] getSpecificTargetClasses() {
            return new Class<?>[] {Map.class};
        }

        @Override
        public boolean canRead(EvaluationContext context, @Nullable Object target, String name) {
            return target instanceof Map<?, ?> map && map.containsKey(name);
        }

        @Override
        public TypedValue read(EvaluationContext context, @Nullable Object target, String name)
                throws AccessException {
            if (!(target instanceof Map<?, ?> map)) {
                throw new AccessException("Target is not a Map");
            }
            return new TypedValue(map.get(name));
        }

        @Override
        public boolean canWrite(EvaluationContext context, @Nullable Object target, String name) {
            return false;
        }

        @Override
        public void write(EvaluationContext context, @Nullable Object target, String name, @Nullable Object newValue)
                throws AccessException {
            throw new AccessException("Maps are read-only in PickleFlow expressions");
        }
    }
}
