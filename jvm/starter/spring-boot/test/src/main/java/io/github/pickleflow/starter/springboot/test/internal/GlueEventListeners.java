package io.github.pickleflow.starter.springboot.test.internal;

import org.jspecify.annotations.Nullable;
import org.springframework.context.ApplicationEvent;
import org.springframework.context.ApplicationListener;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.event.ApplicationListenerMethodAdapter;
import org.springframework.context.event.EventListener;
import org.springframework.context.expression.BeanFactoryResolver;
import org.springframework.context.expression.MethodBasedEvaluationContext;
import org.springframework.core.DefaultParameterNameDiscoverer;
import org.springframework.core.ParameterNameDiscoverer;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.core.annotation.MergedAnnotations;
import org.springframework.expression.Expression;
import org.springframework.expression.spel.standard.SpelExpressionParser;
import org.springframework.util.ClassUtils;
import org.springframework.util.ObjectUtils;
import org.springframework.util.ReflectionUtils;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.concurrent.CompletionStage;
import java.util.function.BooleanSupplier;

/**
 * Listens for a glue object's {@link EventListener} methods while its scope runs, as a bean's listen while the context
 * runs, through Spring's own {@link ApplicationListenerMethodAdapter}: the event types, payloads, {@code classes},
 * {@code @Order}, {@code condition} and the events a method returns, published in turn, are as for a bean. An event
 * reaches the glue object when it is published on a thread running the glue object's scope, as cucumber-spring
 * delivers to the glue of the scenario its thread runs.
 */
final class GlueEventListeners {

    /** Named, as spring-tx need not be on the class path. */
    private static final String TRANSACTIONAL_EVENT_LISTENER =
            "org.springframework.transaction.event.TransactionalEventListener";

    private static final SpelExpressionParser PARSER = new SpelExpressionParser();
    private static final ParameterNameDiscoverer PARAMETER_NAMES = new DefaultParameterNameDiscoverer();
    private static final ClassValue<List<ListenerSpec>> LISTENER_SPECS = new ClassValue<>() {
        @Override
        protected List<ListenerSpec> computeValue(Class<?> type) {
            List<ListenerSpec> found = new ArrayList<>();
            ReflectionUtils.doWithMethods(type, method -> {
                if (method.isBridge() || !AnnotatedElementUtils.hasAnnotation(method, EventListener.class)) {
                    return;
                }
                if (MergedAnnotations.from(method).isPresent(TRANSACTIONAL_EVENT_LISTENER)) {
                    found.add(new ListenerSpec(method, null,
                            "@TransactionalEventListener is not supported on glue: "
                                    + method.getDeclaringClass().getName() + "#" + method.getName()));
                    return;
                }
                EventListener annotation = AnnotatedElementUtils.findMergedAnnotation(method, EventListener.class);
                String rawCondition = annotation != null ? annotation.condition() : null;
                Expression condition = rawCondition == null || rawCondition.isBlank()
                        ? null : PARSER.parseExpression(rawCondition);
                found.add(new ListenerSpec(method, condition, null));
            }, method -> method.getDeclaringClass() != Object.class);
            return List.copyOf(found);
        }
    };

    private record ListenerSpec(Method method, @Nullable Expression condition, @Nullable String unsupported) {}

    private GlueEventListeners() {}

    /**
     * Adds a listener to {@code context} for each {@link EventListener} method of {@code glue}.
     *
     * @param context the context publishing the events
     * @param glue    the glue object, or what stands for it, such as a proxy
     * @param running whether the glue object's scope runs on the current thread
     * @return the listeners added, to remove when the glue object is destroyed
     * @throws IllegalStateException for a {@code @TransactionalEventListener}, which only a transaction publishes
     */
    static List<ApplicationListener<?>> add(ConfigurableApplicationContext context, Object glue,
                                            BooleanSupplier running) {
        Class<?> type = ClassUtils.getUserClass(glue);
        List<ListenerSpec> specs = LISTENER_SPECS.get(type);
        if (specs.isEmpty()) {
            return List.of();
        }
        List<ApplicationListener<?>> added = new ArrayList<>(specs.size());
        for (ListenerSpec spec : specs) {
            if (spec.unsupported() != null) {
                throw new IllegalStateException(spec.unsupported());
            }
            GlueListener listener = new GlueListener(context, glue, type, spec.method(), spec.condition(), running);
            context.addApplicationListener(listener);
            added.add(listener);
        }
        return List.copyOf(added);
    }

    /**
     * @param context   the context the listeners were added to
     * @param listeners what {@link #add} added
     */
    static void remove(ConfigurableApplicationContext context, List<ApplicationListener<?>> listeners) {
        for (ApplicationListener<?> listener : listeners) {
            context.removeApplicationListener(listener);
        }
    }

    /**
     * Spring's listener of one {@link EventListener} method, calling it on the glue object rather than a bean it looks
     * up, and only for events of the glue object's scope. Spring evaluates a {@code condition} and publishes what the
     * method returns with what only its own scanning sets up, so this does both itself, as Spring does.
     */
    private static final class GlueListener extends ApplicationListenerMethodAdapter {

        private final ConfigurableApplicationContext context;
        private final Object glue;
        private final Method method;
        private final BooleanSupplier running;
        private final @Nullable Expression condition;

        GlueListener(ConfigurableApplicationContext context, Object glue, Class<?> type, Method method,
                     @Nullable Expression condition, BooleanSupplier running) {
            super("pickleflow.glue." + type.getName(), type, method);
            this.context = context;
            this.glue = glue;
            this.method = getTargetMethod();
            this.running = running;
            this.condition = condition;
        }

        @Override
        protected Object getTargetBean() {
            return glue;
        }

        /** None for Spring to evaluate: {@link #processEvent} evaluates it, as Spring would. */
        @Override
        protected @Nullable String getCondition() {
            return null;
        }

        @Override
        public void processEvent(ApplicationEvent event) {
            if (!running.getAsBoolean()) {
                return;
            }
            @Nullable Object[] args = resolveArguments(event);
            if (args == null || !matches(event, args)) {
                return;
            }
            Object result = doInvoke(args);
            if (result != null) {
                handleResult(result);
            }
        }

        private boolean matches(ApplicationEvent event, @Nullable Object[] args) {
            if (condition == null) {
                return true;
            }
            MethodBasedEvaluationContext evaluation =
                    new MethodBasedEvaluationContext(new Root(event, args), method, args, PARAMETER_NAMES);
            evaluation.setBeanResolver(new BeanFactoryResolver(context.getBeanFactory()));
            Object value = condition.getValue(evaluation);
            return Boolean.TRUE.equals(value) || (value instanceof String text
                    && ("true".equalsIgnoreCase(text) || "on".equalsIgnoreCase(text)
                    || "yes".equalsIgnoreCase(text) || "1".equals(text)));
        }

        @Override
        protected void handleResult(Object result) {
            if (result instanceof CompletionStage<?> stage) {
                stage.whenComplete((published, failure) -> {
                    if (failure != null) {
                        handleAsyncError(failure);
                    } else if (published != null) {
                        publish(published);
                    }
                });
            } else {
                publish(result);
            }
        }

        private void publish(Object result) {
            if (result.getClass().isArray()) {
                for (Object event : ObjectUtils.toObjectArray(result)) {
                    publishOne(event);
                }
            } else if (result instanceof Collection<?> events) {
                for (Object event : events) {
                    publishOne(event);
                }
            } else {
                publishOne(result);
            }
        }

        private void publishOne(@Nullable Object event) {
            if (event != null) {
                context.publishEvent(event);
            }
        }
    }

    /** What a {@code condition} reads as {@code #root}, as Spring gives it: the event and the method's arguments. */
    static final class Root {

        private final ApplicationEvent event;
        private final @Nullable Object[] args;

        Root(ApplicationEvent event, @Nullable Object[] args) {
            this.event = event;
            this.args = args;
        }

        /** @return the event, as {@code #root.event} reads it */
        public ApplicationEvent getEvent() {
            return event;
        }

        /** @return the arguments, as {@code #root.args} reads them */
        public @Nullable Object[] getArgs() {
            return args;
        }
    }
}
