package io.github.pickleflow.injection.micronaut;

import io.micronaut.context.event.ApplicationEventListener;

import java.lang.annotation.Annotation;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.List;

/** The {@code @EventListener} methods of glue, called as the glue's lifetime hears events. */
final class GlueEvents {

    /** Micronaut's {@code @EventListener}, named, as micronaut-context need not be on the class path. */
    static final String EVENT_LISTENER = "io.micronaut.runtime.event.annotation.EventListener";

    /** Micronaut AOP's {@code @Adapter}, which a generated listener names the class it calls with. */
    static final String ADAPTER = "io.micronaut.aop.Adapter";

    /** A listener hearing nothing. */
    @SuppressWarnings("rawtypes")
    static final ApplicationEventListener SILENT = new ApplicationEventListener<Object>() {
        @Override
        public void onApplicationEvent(Object event) {
            // silenced: the glue's lifetime delivers to the glue
        }

        @Override
        public boolean supports(Object event) {
            return false;
        }

        @Override
        public String toString() {
            return "silenced glue listener";
        }
    };

    private static final ClassValue<List<Method>> LISTENERS = new ClassValue<>() {
        @Override
        protected List<Method> computeValue(Class<?> type) {
            List<Method> found = new ArrayList<>();
            for (Class<?> current = type; current != null && current != Object.class;
                 current = current.getSuperclass()) {
                for (Method method : current.getDeclaredMethods()) {
                    if (!method.isBridge() && !Modifier.isStatic(method.getModifiers())
                            && method.getParameterCount() == 1 && annotated(method, EVENT_LISTENER)) {
                        method.setAccessible(true);
                        found.add(method);
                    }
                }
            }
            return List.copyOf(found);
        }
    };

    private static final ClassValue<Boolean> GLUE = new ClassValue<>() {
        @Override
        protected Boolean computeValue(Class<?> type) {
            for (Class<?> current = type; current != null && current != Object.class;
                 current = current.getSuperclass()) {
                for (Method method : current.getDeclaredMethods()) {
                    for (Annotation annotation : method.getAnnotations()) {
                        if (annotation.annotationType().getName().startsWith("io.github.pickleflow.")) {
                            return true;
                        }
                    }
                }
            }
            return false;
        }
    };

    private GlueEvents() {}

    /** Whether objects of {@code type} have {@code @EventListener} methods. */
    static boolean listens(Class<?> type) {
        return !LISTENERS.get(type).isEmpty();
    }

    /** Whether {@code type} is glue: a class with a method PickleFlow binds, such as a step. */
    static boolean isGlue(Class<?> type) {
        return GLUE.get(type);
    }

    /** Calls each {@code @EventListener} method of {@code glue} taking {@code event}. */
    static void deliver(Object glue, Object event) {
        for (Method method : LISTENERS.get(glue.getClass())) {
            if (method.getParameterTypes()[0].isInstance(event)) {
                try {
                    method.invoke(glue, event);
                } catch (InvocationTargetException e) {
                    Throwable cause = e.getCause();
                    if (cause instanceof RuntimeException runtime) {
                        throw runtime;
                    }
                    if (cause instanceof Error error) {
                        throw error;
                    }
                    throw new IllegalStateException("Event listener " + method + " failed", cause);
                } catch (IllegalAccessException e) {
                    throw new IllegalStateException("Cannot call event listener " + method, e);
                }
            }
        }
    }

    private static boolean annotated(Method method, String annotation) {
        for (Annotation present : method.getAnnotations()) {
            if (present.annotationType().getName().equals(annotation)) {
                return true;
            }
        }
        return false;
    }
}
