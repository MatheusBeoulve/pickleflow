package io.github.pickleflow.starter.micronaut.internal;

import io.github.pickleflow.config.api.Configuration;
import io.github.pickleflow.injection.api.Lifetime;
import io.github.pickleflow.injection.micronaut.MicronautObjectContainer;
import io.github.pickleflow.runner.ScopedLifetimeSupport;
import io.micronaut.context.ApplicationContext;
import io.micronaut.context.annotation.Bean;
import io.micronaut.context.annotation.Property;
import io.micronaut.context.annotation.Value;
import io.micronaut.inject.qualifiers.Qualifiers;
import jakarta.inject.Inject;
import jakarta.inject.Named;
import org.jspecify.annotations.Nullable;

import java.lang.annotation.Annotation;
import java.lang.reflect.Field;
import java.lang.reflect.Parameter;
import java.lang.reflect.ParameterizedType;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;

/** Thread-safe hierarchical {@link Lifetime} backed by a leased Micronaut {@link ApplicationContext}. */
public final class MicronautScopedLifetime implements Lifetime {

    private final Configuration configuration;
    private final Lifetime micronautDelegate;
    private final Lifetime rootFallback;
    private final @Nullable Lifetime enclosingAddedSource;
    private final @Nullable MicronautScopedLifetime enclosing;
    private final String scope;
    private final @Nullable AutoCloseable release;
    private final @Nullable Consumer<Class<?>> checkType;
    private final ApplicationContext context;
    private final Map<Class<?>, Object> addedInstances = new LinkedHashMap<>();
    private final Map<Class<?>, Object> dynamicInstances = new LinkedHashMap<>();
    private final List<AutoCloseable> dynamicCloseables = new ArrayList<>();
    private final List<AutoCloseable> ownedResources = new ArrayList<>();
    private final Set<MicronautScopedLifetime> children = new LinkedHashSet<>();
    private final Object stateLock = new Object();
    private volatile boolean hasAdded;
    private volatile boolean hasDynamic;
    private volatile boolean closed;

    /**
     * The lifetime a configured scope runs in: Micronaut's beans first, then the runner's lifetime.
     *
     * @param context              the leased or bound context
     * @param configuration        the configuration the lifetime offers
     * @param micronautDelegate    the lifetime of a container over {@code context}
     * @param rootFallback         the runner's lifetime, for what Micronaut does not make
     * @param enclosingAddedSource the lifetime the scope ran in before, whose added instances stay visible
     * @param scope                the scope's name
     * @param release              run once as the lifetime closes, to give the context back
     * @param checkType            rejects a type the binding does not allow, or {@code null}
     */
    public MicronautScopedLifetime(ApplicationContext context, Configuration configuration, Lifetime micronautDelegate,
                                   Lifetime rootFallback, Lifetime enclosingAddedSource, String scope,
                                   AutoCloseable release, @Nullable Consumer<Class<?>> checkType) {
        this(context, configuration, micronautDelegate, rootFallback, enclosingAddedSource, null, scope, release,
                checkType);
    }

    private MicronautScopedLifetime(ApplicationContext context,
                                    Configuration configuration,
                                    Lifetime micronautDelegate,
                                    Lifetime rootFallback,
                                    @Nullable Lifetime enclosingAddedSource,
                                    @Nullable MicronautScopedLifetime enclosing,
                                    String scope,
                                    @Nullable AutoCloseable release,
                                    @Nullable Consumer<Class<?>> checkType) {
        this.context = context;
        this.configuration = configuration;
        this.micronautDelegate = micronautDelegate;
        this.rootFallback = rootFallback;
        this.enclosingAddedSource = enclosingAddedSource;
        this.enclosing = enclosing;
        this.scope = scope;
        this.release = release;
        this.checkType = checkType;
    }

    @Override
    @SuppressWarnings("try")
    public <T> T getInstance(Class<T> type) {
        Objects.requireNonNull(type, "type");
        requireOpen();
        if (checkType != null) {
            checkType.accept(type);
        }
        Object added = findAdded(type);
        if (added != null) {
            return type.cast(added);
        }
        Object dynamic = findDynamic(type);
        if (dynamic != null) {
            return type.cast(dynamic);
        }
        if (type == Configuration.class) {
            return type.cast(configuration);
        }
        try (Lifetime.Scope ignored = enter()) {
            return micronautDelegate.getInstance(type);
        } catch (NoSuchElementException missingInMicronaut) {
            if (looksLikeMicronautBean(type)) {
                throw new NoSuchElementException(
                        "Class looks like a Micronaut bean but no BeanDefinition exists in the active context "
                                + "(check micronaut-inject-java annotation processor, @Requires conditions, or "
                                + "active environments): " + type.getName(), missingInMicronaut);
            }
            Optional<T> fromFallback = rootFallback.findInstance(type);
            if (fromFallback.isPresent()) {
                return fromFallback.get();
            }
            if (ScopedLifetimeSupport.isInstantiableGlueClass(
                    type, MicronautScopedLifetime::looksLikeMicronautBean, "io.micronaut.")) {
                return type.cast(getOrCreateDynamic(type));
            }
            throw missingInMicronaut;
        }
    }

    @Override
    public <T> Optional<T> findInstance(Class<T> type) {
        Objects.requireNonNull(type, "type");
        requireOpen();
        if (checkType != null) {
            checkType.accept(type);
        }
        Object added = findAdded(type);
        if (added != null) {
            return Optional.of(type.cast(added));
        }
        Object dynamic = findDynamic(type);
        if (dynamic != null) {
            return Optional.of(type.cast(dynamic));
        }
        if (type == Configuration.class) {
            return Optional.of(type.cast(configuration));
        }
        Optional<T> fromMicronaut = micronautDelegate.findInstance(type);
        if (fromMicronaut.isPresent()) {
            return fromMicronaut;
        }
        if (looksLikeMicronautBean(type)) {
            return Optional.empty();
        }
        return rootFallback.findInstance(type);
    }

    @Override
    public Lifetime.Scope enter() {
        requireOpen();
        Lifetime.Scope micronautScope = micronautDelegate.enter();
        Lifetime.Scope fallbackScope = rootFallback.enter();
        return new Lifetime.Scope() {
            private boolean exited;

            @Override
            public void close() {
                if (exited) {
                    return;
                }
                exited = true;
                try {
                    micronautScope.close();
                } finally {
                    fallbackScope.close();
                }
            }
        };
    }

    @Override
    public <T> void addInstance(Class<T> type, T instance) {
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(instance, "instance");
        synchronized (stateLock) {
            requireOpen();
            addedInstances.put(type, instance);
            hasAdded = true;
        }
    }

    @Override
    public void onClose(AutoCloseable resource) {
        Objects.requireNonNull(resource, "resource");
        synchronized (stateLock) {
            requireOpen();
            ownedResources.add(resource);
        }
    }

    @Override
    public Lifetime open(String childScope) {
        Objects.requireNonNull(childScope, "childScope");
        synchronized (stateLock) {
            requireOpen();
            Lifetime childMicronaut = micronautDelegate.open(childScope);
            MicronautScopedLifetime child = new MicronautScopedLifetime(
                    context, configuration, childMicronaut, rootFallback, enclosingAddedSource, this, childScope, null,
                    checkType);
            children.add(child);
            return child;
        }
    }

    @Override
    public void close() {
        List<MicronautScopedLifetime> openChildren;
        List<AutoCloseable> dynamicSnapshot;
        List<AutoCloseable> owned;
        synchronized (stateLock) {
            if (closed) {
                return;
            }
            closed = true;
            openChildren = new ArrayList<>(children);
            dynamicSnapshot = new ArrayList<>(dynamicCloseables);
            owned = new ArrayList<>(ownedResources);
            children.clear();
            addedInstances.clear();
            dynamicInstances.clear();
            dynamicCloseables.clear();
            ownedResources.clear();
        }
        if (enclosing != null) {
            enclosing.removeChild(this);
        }
        Throwable first = null;
        for (MicronautScopedLifetime child : openChildren) {
            try {
                child.close();
            } catch (Throwable e) {
                first = ScopedLifetimeSupport.recordFailure(first, e);
            }
        }
        Collections.reverse(dynamicSnapshot);
        for (AutoCloseable closeable : dynamicSnapshot) {
            try {
                closeable.close();
            } catch (Throwable e) {
                first = ScopedLifetimeSupport.recordFailure(first, e);
            }
        }
        try {
            micronautDelegate.close();
        } catch (Throwable e) {
            first = ScopedLifetimeSupport.recordFailure(first, e);
        }
        Collections.reverse(owned);
        for (AutoCloseable resource : owned) {
            try {
                resource.close();
            } catch (Throwable e) {
                first = ScopedLifetimeSupport.recordFailure(first, e);
            }
        }
        if (release != null) {
            try {
                release.close();
            } catch (Throwable e) {
                first = ScopedLifetimeSupport.recordFailure(first, e);
            }
        }
        ScopedLifetimeSupport.rethrowIfFailed(first, "Failed closing Micronaut context");
    }

    private void removeChild(MicronautScopedLifetime child) {
        synchronized (stateLock) {
            children.remove(child);
        }
    }

    /**
     * What a glue constructor's parameter takes, as Micronaut gives a bean constructor's: a {@code @Value}
     * resolved and converted, a {@code @Property} read, the bean a {@code @Named} or another qualifier names, an
     * {@code Optional} or a {@code List} of beans; any other parameter, by its type, as {@link #getInstance}
     * gives it.
     */
    private Object constructorArgument(Parameter parameter) {
        Class<?> type = parameter.getType();
        Value value = parameter.getAnnotation(Value.class);
        if (value != null) {
            String resolved = context.getEnvironment().getPlaceholderResolver()
                    .resolveRequiredPlaceholders(value.value());
            return context.getConversionService().convert(resolved, type).orElseThrow(() ->
                    new NoSuchElementException("Cannot convert " + resolved + " for " + parameter));
        }
        Property property = parameter.getAnnotation(Property.class);
        if (property != null) {
            return context.getProperty(property.name(), type).orElseThrow(() -> new NoSuchElementException(
                    "No property " + property.name() + " for " + parameter));
        }
        Named named = parameter.getAnnotation(Named.class);
        if (named != null) {
            return beanOf(type, Qualifiers.byName(named.value()), parameter);
        }
        for (Annotation annotation : parameter.getAnnotations()) {
            if (annotation.annotationType().isAnnotationPresent(jakarta.inject.Qualifier.class)) {
                return beanOf(type, Qualifiers.byStereotype(annotation.annotationType()), parameter);
            }
        }
        if (parameter.getParameterizedType() instanceof ParameterizedType generic
                && generic.getActualTypeArguments()[0] instanceof Class<?> element) {
            if (type == Optional.class) {
                return context.findBean(element);
            }
            if (type == List.class || type == Collection.class) {
                return List.copyOf(context.getBeansOfType(element));
            }
        }
        return getInstance(type);
    }

    private <T> T beanOf(Class<T> type, io.micronaut.context.Qualifier<T> qualifier, Parameter parameter) {
        return context.findBean(type, qualifier).orElseThrow(() -> new NoSuchElementException(
                "No Micronaut bean " + qualifier + " for " + parameter));
    }

    @SuppressWarnings("try")
    private Object getOrCreateDynamic(Class<?> glueType) {
        synchronized (stateLock) {
            requireOpen();
            Object existing = dynamicInstances.get(glueType);
            if (existing != null) {
                return existing;
            }
        }
        Object created;
        try (Lifetime.Scope ignored = enter()) {
            created = ScopedLifetimeSupport.instantiateWith(glueType, Inject.class, this::constructorArgument);
        }
        synchronized (stateLock) {
            if (closed) {
                IllegalStateException closedEx = new IllegalStateException(
                        "Lifetime for scope '" + scope + "' is already closed");
                if (created instanceof AutoCloseable closeable) {
                    try {
                        closeable.close();
                    } catch (VirtualMachineError e) {
                        throw e;
                    } catch (Throwable closing) {
                        closedEx.addSuppressed(closing);
                    }
                }
                throw closedEx;
            }
            Object race = dynamicInstances.get(glueType);
            if (race != null) {
                if (created instanceof AutoCloseable closeable) {
                    try {
                        closeable.close();
                    } catch (VirtualMachineError e) {
                        throw e;
                    } catch (Throwable ignored) {
                        // winner already recorded
                    }
                }
                return race;
            }
            dynamicInstances.put(glueType, created);
            hasDynamic = true;
            if (created instanceof AutoCloseable closeable) {
                dynamicCloseables.add(closeable);
            }
        }
        MicronautObjectContainer.listen(micronautDelegate, created);
        return created;
    }

    private @Nullable Object findAdded(Class<?> type) {
        for (MicronautScopedLifetime current = this; current != null; current = current.enclosing) {
            if (!current.hasAdded) {
                continue;
            }
            Object match = ScopedLifetimeSupport.findUniqueAssignableByKey(
                    current.addedInstances, type, current.stateLock);
            if (match != null) {
                return match;
            }
        }
        if (enclosingAddedSource instanceof MicronautScopedLifetime micronautAncestor) {
            return micronautAncestor.findAdded(type);
        }
        return null;
    }

    private @Nullable Object findDynamic(Class<?> type) {
        for (MicronautScopedLifetime current = this; current != null; current = current.enclosing) {
            if (!current.hasDynamic) {
                continue;
            }
            Object match = ScopedLifetimeSupport.findUniqueAssignableByKey(
                    current.dynamicInstances, type, current.stateLock);
            if (match != null) {
                return match;
            }
        }
        return null;
    }

    private void requireOpen() {
        if (closed) {
            throw new IllegalStateException("Lifetime for scope '" + scope + "' is already closed");
        }
    }

    /** The runner's lifetime {@code lifetime} falls back to, or {@code lifetime} itself when it is not one of these. */
    public static Lifetime rootFallbackOf(Lifetime lifetime) {
        return lifetime instanceof MicronautScopedLifetime scoped ? scoped.rootFallback : lifetime;
    }

    private static boolean looksLikeMicronautBean(Class<?> type) {
        for (Annotation annotation : type.getAnnotations()) {
            Class<? extends Annotation> annType = annotation.annotationType();
            if (annType == Bean.class || annType == jakarta.inject.Scope.class
                    || annType.isAnnotationPresent(Bean.class)
                    || annType.isAnnotationPresent(jakarta.inject.Scope.class)) {
                return true;
            }
        }
        // a constructor's @Value is no sign: glue takes one, as a bean does
        for (Field field : type.getDeclaredFields()) {
            if (field.isAnnotationPresent(Value.class) || field.isAnnotationPresent(Inject.class)) {
                return true;
            }
        }
        return false;
    }
}
