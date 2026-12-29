package io.github.pickleflow.injection.micronaut.internal;

import io.github.pickleflow.injection.api.Lifetime;
import io.micronaut.context.ApplicationContext;
import io.micronaut.inject.BeanDefinition;
import org.jspecify.annotations.Nullable;

import java.lang.reflect.Modifier;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

import static io.github.pickleflow.injection.micronaut.internal.MicronautContainer.validateScope;

/**
 * The state of one {@link io.github.pickleflow.injection.micronaut.MicronautObjectContainer}: its context, the glue
 * classes and instances added before a lifetime opens, and how a type resolves against them.
 */
public final class MicronautContainer {

    private static final Set<String> KNOWN_SCOPES = Set.of("run", "feature", "rule", "scenario");

    final ApplicationContext context;
    final boolean closeContextOnRunClose;
    final Map<Class<?>, Object> rootInstances = new LinkedHashMap<>();
    private final Set<Class<?>> dynamicGlueClasses = new LinkedHashSet<>();
    final Object lock = new Object();
    volatile boolean hasRootInstances;
    private volatile boolean opened;

    /**
     * @param context                running Micronaut application context
     * @param closeContextOnRunClose whether closing the {@code run} lifetime also closes {@code context}
     */
    public MicronautContainer(ApplicationContext context, boolean closeContextOnRunClose) {
        this.context = Objects.requireNonNull(context, "context");
        this.closeContextOnRunClose = closeContextOnRunClose;
    }

    /** Adds a glue class, made by the context when it has a bean definition of its own, else per lifetime. */
    public void addClass(Class<?> glueClass) {
        Objects.requireNonNull(glueClass, "glueClass");
        synchronized (lock) {
            requireNotOpened();
            if (glueClass.isInterface() || Modifier.isAbstract(glueClass.getModifiers())) {
                throw new IllegalArgumentException("Glue class must be concrete: " + glueClass.getName());
            }
            if (glueClass.getDeclaredConstructors().length == 0) {
                throw new IllegalArgumentException("Glue class has no constructor: " + glueClass.getName());
            }
            if (hasExactBeanDefinition(glueClass)) {
                return;
            }
            dynamicGlueClasses.add(glueClass);
        }
    }

    /** Adds an instance every lifetime resolves {@code type} to. */
    public <T> void addInstance(Class<T> type, T instance) {
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(instance, "instance");
        synchronized (lock) {
            requireNotOpened();
            rootInstances.put(type, instance);
            hasRootInstances = true;
        }
    }

    /** Opens the outermost lifetime, of {@code scope}; the container takes no more classes or instances. */
    public Lifetime open(String scope) {
        String valid = validateScope(scope);
        synchronized (lock) {
            opened = true;
        }
        return new MicronautLifetime(this, null, valid);
    }

    private boolean hasExactBeanDefinition(Class<?> glueClass) {
        for (BeanDefinition<?> definition : context.getBeanDefinitions(glueClass)) {
            if (glueClass.equals(definition.getBeanType())) {
                return true;
            }
        }
        return false;
    }

    /**
     * The bean definition {@code type} itself declares when it has no scope: Micronaut makes one for each injection,
     * as it does for a class whose only annotation is {@code @Inject} on its constructor, so its glue lives in the
     * lifetime that resolves it instead. A factory's product, or a bean of an explicit scope, is the context's.
     */
    <T> @Nullable BeanDefinition<T> unscopedClassDefinition(Class<T> type) {
        BeanDefinition<T> found = null;
        for (BeanDefinition<T> definition : context.getBeanDefinitions(type)) {
            if (type.equals(definition.getBeanType())) {
                if (found != null) {
                    return null;
                }
                found = definition;
            }
        }
        if (found == null || found.isSingleton() || found.getScope().isPresent()
                || !found.getDeclaringType().map(type::equals).orElse(true)) {
            return null;
        }
        return found;
    }

    <T> Optional<T> findSingleton(Class<T> type) {
        BeanDefinition<T> selected = null;
        boolean ambiguous = false;
        BeanDefinition<T> primary = null;
        for (BeanDefinition<T> def : context.getBeanDefinitions(type)) {
            if (!def.isSingleton()) {
                continue;
            }
            if (selected == null) {
                selected = def;
            } else {
                ambiguous = true;
            }
            if (def.isPrimary()) {
                if (primary != null) {
                    throw new IllegalStateException("Multiple Micronaut singleton beans match " + type.getName());
                }
                primary = def;
            }
        }
        if (selected == null) {
            return Optional.empty();
        }
        if (ambiguous) {
            if (primary == null) {
                throw new IllegalStateException("Multiple Micronaut singleton beans match " + type.getName());
            }
            selected = primary;
        }
        return Optional.of(context.getBean(selected));
    }

    @Nullable Class<?> findDynamicGlueClass(Class<?> wanted) {
        synchronized (lock) {
            if (dynamicGlueClasses.contains(wanted)) {
                return wanted;
            }
            Class<?> found = null;
            for (Class<?> candidate : dynamicGlueClasses) {
                if (wanted.isAssignableFrom(candidate)) {
                    if (found != null) {
                        throw new IllegalStateException("Multiple glue classes match " + wanted.getName());
                    }
                    found = candidate;
                }
            }
            return found;
        }
    }

    private void requireNotOpened() {
        if (opened) {
            throw new IllegalStateException("Cannot modify container after a lifetime has been opened");
        }
    }

    static String validateScope(String scope) {
        Objects.requireNonNull(scope, "scope");
        if (!KNOWN_SCOPES.contains(scope)) {
            throw new IllegalArgumentException("Unknown scope '" + scope + "'");
        }
        return scope;
    }
}
