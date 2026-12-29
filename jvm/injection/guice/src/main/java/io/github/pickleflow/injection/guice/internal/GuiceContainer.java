package io.github.pickleflow.injection.guice.internal;

import com.google.inject.Binding;
import com.google.inject.CreationException;
import com.google.inject.Guice;
import com.google.inject.Injector;
import com.google.inject.Key;
import com.google.inject.Module;
import com.google.inject.Scope;
import com.google.inject.spi.Element;
import com.google.inject.spi.Elements;
import com.google.inject.spi.PrivateElements;
import io.github.pickleflow.injection.api.Lifetime;
import org.jspecify.annotations.Nullable;

import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import static io.github.pickleflow.injection.guice.internal.GuiceContainer.validateScope;

/**
 * The state of one {@link io.github.pickleflow.injection.guice.GuiceObjectContainer}: its modules, the glue classes and
 * instances added before a lifetime opens, and the injector made of them as the first lifetime opens.
 */
public final class GuiceContainer {

    /** Known PickleFlow lifetime scope names in hierarchy order. */
    private static final Set<String> KNOWN_SCOPES = Set.of("run", "feature", "rule", "scenario");

    private final List<Module> userModules;
    private final Set<Class<?>> glueClasses = new LinkedHashSet<>();
    final Map<Class<?>, Object> rootInstances = new LinkedHashMap<>();
    final Object lock = new Object();
    volatile boolean hasRootInstances;
    private volatile @Nullable ResolvedInjector resolved;

    /**
     * @param modules user Guice modules
     */
    public GuiceContainer(List<? extends Module> modules) {
        Objects.requireNonNull(modules, "modules");
        this.userModules = List.copyOf(modules);
    }

    /** Adds a glue class, bound in the injector made as the first lifetime opens. */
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
            glueClasses.add(glueClass);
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

    /** Opens the outermost lifetime, of {@code scope}, making the injector; the container takes no more. */
    public Lifetime open(String scope) {
        String validScope = validateScope(scope);
        ResolvedInjector active = ensureInjector();
        return new GuiceLifetime(active, this, null, validScope);
    }

    private ResolvedInjector ensureInjector() {
        ResolvedInjector existing = resolved;
        if (existing != null) {
            return existing;
        }
        synchronized (lock) {
            ResolvedInjector current = resolved;
            if (current == null) {
                List<Element> userElements = userModules.isEmpty() ? List.of() : Elements.getElements(userModules);
                Set<Key<?>> userBoundKeys = collectBoundKeys(userElements);
                try {
                    current = new ResolvedInjector(createInjector(glueClasses, userElements, userBoundKeys), Map.of());
                } catch (CreationException e) {
                    current = withoutBrokenGlue(userElements, userBoundKeys, e);
                }
                resolved = current;
            }
            return current;
        }
    }

    private Injector createInjector(Set<Class<?>> glue, List<Element> userElements, Set<Key<?>> userBoundKeys) {
        List<Module> modules = new ArrayList<>();
        modules.add(new PickleFlowScopeModule(Set.copyOf(glue), Map.copyOf(rootInstances), userBoundKeys));
        if (!userElements.isEmpty()) {
            modules.add(Elements.getModule(userElements));
        }
        return Guice.createInjector(modules);
    }

    /**
     * The injector of the glue classes Guice can bind alone, when it cannot bind them all: a glue class needing what
     * these modules do not bind, such as one a scenario's own injector binds, is left out, and fails where it is looked
     * up, with what Guice said of it. What fails with no glue class at all fails here.
     */
    private ResolvedInjector withoutBrokenGlue(List<Element> userElements, Set<Key<?>> userBoundKeys,
                                               CreationException all) {
        Set<Class<?>> bindable = new LinkedHashSet<>();
        Map<Class<?>, CreationException> broken = new LinkedHashMap<>();
        for (Class<?> glueClass : glueClasses) {
            try {
                createInjector(Set.of(glueClass), userElements, userBoundKeys);
                bindable.add(glueClass);
            } catch (CreationException alone) {
                broken.put(glueClass, alone);
            }
        }
        if (broken.isEmpty()) {
            throw new IllegalArgumentException("Cannot configure Guice injector for glue classes", all);
        }
        try {
            return new ResolvedInjector(createInjector(bindable, userElements, userBoundKeys), Map.copyOf(broken));
        } catch (CreationException e) {
            IllegalArgumentException failed = new IllegalArgumentException(
                    "Cannot configure Guice injector for glue classes", all);
            failed.addSuppressed(e);
            throw failed;
        }
    }

    /**
     * @param injector the injector
     * @param broken   the glue classes it leaves out, with what Guice said of each
     */
    record ResolvedInjector(Injector injector, Map<Class<?>, CreationException> broken) {}

    private static Set<Key<?>> collectBoundKeys(List<Element> elements) {
        if (elements.isEmpty()) {
            return Set.of();
        }
        Set<Key<?>> keys = new LinkedHashSet<>();
        for (Element element : elements) {
            if (element instanceof Binding<?> binding) {
                keys.add(binding.getKey());
            } else if (element instanceof PrivateElements priv) {
                keys.addAll(priv.getExposedKeys());
            }
        }
        return Set.copyOf(keys);
    }

    private void requireNotOpened() {
        if (resolved != null) {
            throw new IllegalStateException("Cannot modify container after a lifetime has been opened");
        }
    }

    /** The Guice scope keeping an object in the lifetime of {@code scope} active where it is looked up. */
    public static Scope lifetimeScope(String scope) {
        return new LifetimeScope(validateScope(scope));
    }

    static String validateScope(String scope) {
        Objects.requireNonNull(scope, "scope");
        if (!KNOWN_SCOPES.contains(scope)) {
            throw new IllegalArgumentException("Unknown scope '" + scope + "'");
        }
        return scope;
    }
}
