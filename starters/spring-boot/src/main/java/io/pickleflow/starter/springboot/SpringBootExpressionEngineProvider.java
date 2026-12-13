package io.pickleflow.starter.springboot;

import io.avaje.spi.ServiceProvider;
import io.pickleflow.config.api.Configuration;
import io.pickleflow.expression.api.ExpressionContext;
import io.pickleflow.expression.api.ExpressionEngine;
import io.pickleflow.expression.api.ExpressionException;
import io.pickleflow.expression.spel.SpelCustomizer;
import io.pickleflow.expression.spel.SpelExpressionEngine;
import io.pickleflow.runner.core.ExpressionEngineProvider;
import io.pickleflow.runner.core.PickleFlowRuntime;
import org.jspecify.annotations.Nullable;
import org.springframework.core.convert.ConversionService;
import org.springframework.expression.spel.support.StandardTypeConverter;

import java.util.HashSet;
import java.util.Objects;
import java.util.Optional;
import java.util.ServiceLoader;
import java.util.Set;

/**
 * Spring Boot {@link ExpressionEngineProvider} overriding standalone defaults at priority {@value #PRIORITY},
 * discovering {@link io.pickleflow.expression.spel.SpelCustomizer}s, wiring Spring's {@link ConversionService} when
 * available, and falling back to the active Spring {@code ApplicationContext} for {@code @bean} lookups outside a
 * lifetime.
 */
@ServiceProvider(ExpressionEngineProvider.class)
public final class SpringBootExpressionEngineProvider implements ExpressionEngineProvider {

    /** Provider selection priority overriding standalone defaults. */
    public static final int PRIORITY = 100;

    /** Creates a new Spring Boot expression engine provider for {@link java.util.ServiceLoader}. */
    public SpringBootExpressionEngineProvider() {}

    @Override
    public String name() {
        return "spel";
    }

    @Override
    public int priority() {
        return PRIORITY;
    }

    @Override
    public ExpressionEngine create(Configuration configuration, ClassLoader loader) {
        Objects.requireNonNull(configuration, "configuration");
        Objects.requireNonNull(loader, "loader");
        SpelExpressionEngine.Builder builder = SpelExpressionEngine.builder();
        configuration.get(PickleFlowRuntime.EXPRESSION_CACHE_SIZE_KEY, Integer.class)
                .ifPresent(builder::cacheSize);
        Set<Class<?>> seenCustomizers = new HashSet<>();
        if (configuration instanceof SpringBootConfiguration bootConfig) {
            bootConfig.context().getBeanProvider(SpelCustomizer.class).orderedStream()
                    .forEach(customizer -> {
                        if (seenCustomizers.add(customizer.getClass())) {
                            builder.customizer(customizer);
                        }
                    });
        }
        ServiceLoader.load(SpelCustomizer.class, loader).stream()
                .map(ServiceLoader.Provider::get)
                .filter(customizer -> seenCustomizers.add(customizer.getClass()))
                .forEach(builder::customizer);
        if (!(configuration instanceof SpringBootConfiguration bootConfig)) {
            return builder.build();
        }
        ConversionService conversionService = resolveConversionService(bootConfig);
        if (conversionService != null) {
            builder.typeConverter(new StandardTypeConverter(conversionService));
        }
        return new SpringBeanExpressionEngine(builder.build(), bootConfig);
    }

    private static @Nullable ConversionService resolveConversionService(SpringBootConfiguration bootConfig) {
        ConversionService bean = bootConfig.context()
                .getBeanProvider(ConversionService.class)
                .getIfAvailable();
        if (bean != null) {
            return bean;
        }
        ConversionService factoryService = bootConfig.context().getBeanFactory().getConversionService();
        if (factoryService != null) {
            return factoryService;
        }
        return bootConfig.context().getEnvironment().getConversionService();
    }

    private record SpringBeanExpressionEngine(SpelExpressionEngine delegate, SpringBootConfiguration bootConfig)
            implements ExpressionEngine {

        @Override
        public void validate(String expression) throws ExpressionException {
            delegate.validate(expression);
        }

        @Override
        public <T> Optional<T> evaluate(String expression, ExpressionContext context, Class<T> clazz)
                throws ExpressionException, ClassCastException {
            if (context.restricted()) {
                return delegate.evaluate(expression, context, clazz);
            }
            ExpressionContext springAware = new ExpressionContext() {
                @Override
                public Optional<Object> variable(String name) {
                    return context.variable(name);
                }

                @Override
                public Optional<Object> bean(String name) {
                    Optional<Object> local = context.bean(name);
                    return local.isPresent() ? local : bootConfig.findBean(name);
                }

                @Override
                public boolean restricted() {
                    return false;
                }
            };
            return delegate.evaluate(expression, springAware, clazz);
        }
    }
}
