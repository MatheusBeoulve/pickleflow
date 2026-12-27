package io.github.pickleflow.starter.springboot.test;

import org.jspecify.annotations.Nullable;
import org.springframework.context.ApplicationEvent;
import org.springframework.context.ApplicationListener;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.PayloadApplicationEvent;
import org.springframework.context.event.EventListener;
import org.springframework.context.event.GenericApplicationListener;
import org.springframework.core.ResolvableType;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.core.annotation.MergedAnnotations;
import org.springframework.util.ReflectionUtils;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;

/**
 * Listens for a glue object's {@link EventListener} methods while its scope runs, as a bean's listen while the context
 * runs: an event reaches the glue object when it is published on a thread running the glue object's scope, as
 * cucumber-spring delivers to the glue of the scenario its thread runs.
 */
final class GlueEventListeners {

    /** Named, as spring-tx need not be on the class path. */
    private static final String TRANSACTIONAL_EVENT_LISTENER =
            "org.springframework.transaction.event.TransactionalEventListener";

    private GlueEventListeners() {}

    /**
     * Adds a listener to {@code context} for each {@link EventListener} method of {@code glue}.
     *
     * @param context the context publishing the events
     * @param glue    the glue object
     * @param running whether the glue object's scope runs on the current thread
     * @return the listeners added, to remove when the glue object is destroyed
     * @throws IllegalStateException for an {@link EventListener} with a {@code condition}, or one only a
     *                               transaction publishes, such as {@code @TransactionalEventListener}
     */
    static List<ApplicationListener<?>> add(ConfigurableApplicationContext context, Object glue,
                                            BooleanSupplier running) {
        List<ApplicationListener<?>> added = new ArrayList<>();
        ReflectionUtils.doWithMethods(glue.getClass(), method -> {
            EventListener listener = AnnotatedElementUtils.findMergedAnnotation(method, EventListener.class);
            if (listener == null || method.isBridge() || method.getDeclaringClass() == Object.class) {
                return;
            }
            check(method, listener);
            GlueListener made = new GlueListener(glue, method, eventTypes(method, listener), running);
            context.addApplicationListener(made);
            added.add(made);
        });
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

    private static void check(Method method, EventListener listener) {
        String where = method.getDeclaringClass().getName() + "#" + method.getName();
        if (!listener.condition().isEmpty()) {
            throw new IllegalStateException("@EventListener(condition = ...) is not supported on glue: " + where);
        }
        if (MergedAnnotations.from(method).isPresent(TRANSACTIONAL_EVENT_LISTENER)) {
            throw new IllegalStateException("@TransactionalEventListener is not supported on glue: " + where);
        }
        if (method.getParameterCount() > 1) {
            throw new IllegalStateException("An @EventListener method of glue takes one event at most: " + where);
        }
    }

    private static List<ResolvableType> eventTypes(Method method, EventListener listener) {
        List<ResolvableType> types = new ArrayList<>();
        for (Class<?> declared : listener.classes()) {
            types.add(ResolvableType.forClass(declared));
        }
        if (types.isEmpty()) {
            if (method.getParameterCount() == 0) {
                throw new IllegalStateException("An @EventListener method of glue without a parameter names its "
                        + "event classes: " + method.getDeclaringClass().getName() + "#" + method.getName());
            }
            types.add(ResolvableType.forMethodParameter(method, 0));
        }
        return types;
    }

    /** One {@link EventListener} method of a glue object. */
    private static final class GlueListener implements GenericApplicationListener {

        private final Object glue;
        private final Method method;
        private final List<ResolvableType> eventTypes;
        private final BooleanSupplier running;

        GlueListener(Object glue, Method method, List<ResolvableType> eventTypes, BooleanSupplier running) {
            this.glue = glue;
            this.method = method;
            this.eventTypes = eventTypes;
            this.running = running;
            ReflectionUtils.makeAccessible(method);
        }

        @Override
        public boolean supportsEventType(ResolvableType eventType) {
            for (ResolvableType declared : eventTypes) {
                if (declared.isAssignableFrom(eventType)) {
                    return true;
                }
                if (PayloadApplicationEvent.class.isAssignableFrom(eventType.toClass())) {
                    ResolvableType payload = eventType.as(PayloadApplicationEvent.class).getGeneric();
                    if (declared.isAssignableFrom(payload)
                            || (payload.hasUnresolvableGenerics() && declared.toClass() != Object.class
                            && !ApplicationEvent.class.isAssignableFrom(declared.toClass()))) {
                        return true;
                    }
                }
            }
            return false;
        }

        @Override
        public void onApplicationEvent(ApplicationEvent event) {
            if (!running.getAsBoolean()) {
                return;
            }
            Object argument = argument(event);
            if (argument == null) {
                return;
            }
            try {
                if (method.getParameterCount() == 0) {
                    method.invoke(glue);
                } else {
                    method.invoke(glue, argument);
                }
            } catch (InvocationTargetException e) {
                ReflectionUtils.rethrowRuntimeException(e.getTargetException());
            } catch (IllegalAccessException e) {
                throw new IllegalStateException("Cannot call " + method, e);
            }
        }

        /** What the method takes of {@code event}: the event, or its payload; {@code null} when neither fits. */
        private @Nullable Object argument(ApplicationEvent event) {
            if (method.getParameterCount() == 0) {
                return event;
            }
            Class<?> parameter = method.getParameterTypes()[0];
            if (parameter.isInstance(event)) {
                return event;
            }
            if (event instanceof PayloadApplicationEvent<?> payload && parameter.isInstance(payload.getPayload())) {
                return payload.getPayload();
            }
            return null;
        }
    }
}
