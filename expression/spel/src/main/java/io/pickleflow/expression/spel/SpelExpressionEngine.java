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
import org.springframework.expression.spel.support.SimpleEvaluationContext;
import org.springframework.expression.spel.support.StandardEvaluationContext;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Supplier;

/**
 * {@link ExpressionEngine} backed by Spring Expression Language (SpEL).
 *
 * <p>Supports {@code #variable} lookups against {@link ExpressionContext#variable(String)}, {@code @bean} lookups
 * against {@link ExpressionContext#bean(String)} when unrestricted, {@link Map} property access (for example
 * {@code #scenario.name}), and safe evaluation via {@link SimpleEvaluationContext} when
 * {@link ExpressionContext#restricted()} is {@code true}.</p>
 */
@ServiceProvider(ExpressionEngine.class)
public final class SpelExpressionEngine implements ExpressionEngine {

    private static final PropertyAccessor MAP_ACCESSOR = new MapPropertyAccessor();

    private final ExpressionParser parser = new SpelExpressionParser();

    /** Creates a new SpEL expression engine. */
    public SpelExpressionEngine() {}

    @Override
    public <T> Optional<T> evaluate(String expression, ExpressionContext context, Class<T> clazz)
            throws ExpressionException, ClassCastException {
        Objects.requireNonNull(expression, "expression");
        Objects.requireNonNull(context, "context");
        Objects.requireNonNull(clazz, "clazz");
        Expression parsed;
        try {
            parsed = parser.parseExpression(expression);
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

    @SuppressWarnings("unchecked")
    private static <T> T convertResult(String expression, Object raw, TypeConverter converter, Class<T> clazz) {
        Class<?> targetClass = boxPrimitive(clazz);
        if (targetClass.isInstance(raw)) {
            return (T) targetClass.cast(raw);
        }
        if (targetClass == String.class) {
            return (T) targetClass.cast(String.valueOf(raw));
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
                ClassCastException failure = new ClassCastException("Expression '" + expression + "' evaluated to "
                        + raw.getClass().getName() + ", which cannot be converted to " + clazz.getName());
                failure.initCause(e);
                throw failure;
            }
        }
        throw new ClassCastException("Expression '" + expression + "' evaluated to "
                + raw.getClass().getName() + ", which cannot be converted to " + clazz.getName());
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

    private static EvaluationContext createEvaluationContext(ExpressionContext context) {
        if (context.restricted()) {
            SimpleEvaluationContext restricted = SimpleEvaluationContext
                    .forPropertyAccessors(MAP_ACCESSOR, DataBindingPropertyAccessor.forReadOnlyAccess())
                    .withInstanceMethods()
                    .withAssignmentDisabled()
                    .build();
            return new ContextAdapter(restricted, context);
        }
        StandardEvaluationContext standard = new StandardEvaluationContext();
        standard.addPropertyAccessor(MAP_ACCESSOR);
        standard.setBeanResolver((evalCtx, beanName) -> {
            try {
                return context.bean(beanName)
                        .orElseThrow(() -> new AccessException("No bean named '" + beanName + "' is available"));
            } catch (AccessException e) {
                throw e;
            } catch (RuntimeException e) {
                throw new AccessException("Failed resolving bean '" + beanName + "': " + e.getMessage(), e);
            }
        });
        return new ContextAdapter(standard, context);
    }

    /**
     * Bridges {@link ExpressionContext#variable(String)} into a SpEL {@link EvaluationContext} while preserving
     * local SpEL variables and the underlying security/capability configuration.
     */
    private static final class ContextAdapter implements EvaluationContext {

        private final EvaluationContext delegate;
        private final ExpressionContext context;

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
            delegate.setVariable(name, value);
        }

        @Override
        public TypedValue assignVariable(String name, Supplier<TypedValue> valueSupplier) {
            return delegate.assignVariable(name, valueSupplier);
        }

        @Override
        public boolean isAssignmentEnabled() {
            return delegate.isAssignmentEnabled();
        }

        @Override
        public @Nullable Object lookupVariable(String name) {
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
