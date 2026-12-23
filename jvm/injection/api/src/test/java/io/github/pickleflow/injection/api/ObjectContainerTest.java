package io.github.pickleflow.injection.api;

import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Constructor;
import java.lang.reflect.InvocationTargetException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ObjectContainerTest {

    interface Clock {
        long millis();
    }

    record Settings(String baseUrl) {
    }

    /** Lives in the "outer" scope, by the test framework's own rule. */
    static final class Browser implements AutoCloseable {
        static final AtomicInteger OPENED = new AtomicInteger();
        final int id = OPENED.incrementAndGet();
        boolean closed;

        @Override
        public void close() {
            closed = true;
        }
    }

    /** Glue: constructed by the framework, with its dependencies. */
    static final class CheckoutSteps {
        final Browser browser;
        final Settings settings;

        CheckoutSteps(Browser browser, Settings settings) {
            this.browser = browser;
            this.settings = settings;
        }
    }

    @Test
    void frameworkConstructsGlueWithItsDependencies() {
        ObjectContainer container = new TinyContainer(Map.of(Browser.class, "outer"));
        container.addClass(CheckoutSteps.class);
        container.addClass(Browser.class);
        container.addInstance(Settings.class, new Settings("https://shop.test"));

        try (Lifetime outer = container.open("outer"); Lifetime inner = outer.open("inner")) {
            CheckoutSteps steps = inner.getInstance(CheckoutSteps.class);

            assertThat(steps.settings.baseUrl()).isEqualTo("https://shop.test");
            assertThat(steps.browser).isSameAs(outer.getInstance(Browser.class));
            assertThat(inner.getInstance(CheckoutSteps.class)).isSameAs(steps);
        }
    }

    @Test
    void eachLifetimeHasItsOwnObjectsAndDisposesThemWhenClosed() {
        ObjectContainer container = new TinyContainer(Map.of(Browser.class, "outer"));
        container.addClass(CheckoutSteps.class);
        container.addClass(Browser.class);
        container.addInstance(Settings.class, new Settings("https://shop.test"));

        Lifetime outer = container.open("outer");
        CheckoutSteps first;
        try (Lifetime inner = outer.open("inner")) {
            first = inner.getInstance(CheckoutSteps.class);
        }
        try (Lifetime inner = outer.open("inner")) {
            CheckoutSteps second = inner.getInstance(CheckoutSteps.class);
            assertThat(second).isNotSameAs(first);
            assertThat(second.browser).as("outer objects outlive inner lifetimes").isSameAs(first.browser);
        }

        outer.close();
        assertThat(first.browser.closed).isTrue();
        outer.close();
        assertThatThrownBy(() -> outer.getInstance(Browser.class)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void instancesAddedToALifetimeAreSeenInsideItOnly() {
        ObjectContainer container = new TinyContainer(Map.of());
        Clock clock = () -> 42L;

        try (Lifetime outer = container.open("outer")) {
            try (Lifetime inner = outer.open("inner")) {
                inner.addInstance(Clock.class, clock);
                try (Lifetime innermost = inner.open("inner")) {
                    assertThat(innermost.getInstance(Clock.class)).isSameAs(clock);
                }
            }
            assertThatThrownBy(() -> outer.getInstance(Clock.class)).isInstanceOf(NoSuchElementException.class);
        }
    }

    @Test
    void lookupsMatchAssignableTypes() {
        ObjectContainer container = new TinyContainer(Map.of());
        container.addInstance(Settings.class, new Settings("https://shop.test"));

        try (Lifetime outer = container.open("outer")) {
            assertThat(outer.getInstance(Record.class)).isInstanceOf(Settings.class);
        }
    }

    @Test
    void misuseIsReported() {
        ObjectContainer container = new TinyContainer(Map.of());

        assertThatThrownBy(() -> container.open("nowhere")).isInstanceOf(IllegalArgumentException.class);
        try (Lifetime outer = container.open("outer")) {
            assertThatThrownBy(() -> container.addClass(Browser.class)).isInstanceOf(IllegalStateException.class);
            assertThatThrownBy(() -> outer.open("nowhere")).isInstanceOf(IllegalArgumentException.class);
        }
    }

    /**
     * The smallest framework honoring the contract: it constructs classes through their only constructor, knows the
     * scopes "outer" and "inner", and keeps each class in the scope its rules name, or else in the lifetime asked.
     */
    private static final class TinyContainer implements ObjectContainer {

        private static final Set<String> SCOPES = Set.of("outer", "inner");

        private final Map<Class<?>, String> scopeOf;
        private final Set<Class<?>> classes = new LinkedHashSet<>();
        private final Map<Class<?>, Object> instances = new LinkedHashMap<>();
        private boolean opened;

        TinyContainer(Map<Class<?>, String> scopeOf) {
            this.scopeOf = scopeOf;
        }

        @Override
        public void addClass(Class<?> glueClass) {
            requireNotOpened();
            classes.add(glueClass);
        }

        @Override
        public <T> void addInstance(Class<T> type, T instance) {
            requireNotOpened();
            instances.put(type, instance);
        }

        @Override
        public Lifetime open(String scope) {
            opened = true;
            return new TinyLifetime(this, null, known(scope));
        }

        private void requireNotOpened() {
            if (opened) {
                throw new IllegalStateException("a lifetime is already open");
            }
        }

        private static String known(String scope) {
            if (!SCOPES.contains(scope)) {
                throw new IllegalArgumentException("no scope named '" + scope + "'");
            }
            return scope;
        }
    }

    private static final class TinyLifetime implements Lifetime {

        private final TinyContainer container;
        private final @Nullable TinyLifetime parent;
        private final String scope;
        private final Map<Class<?>, Object> objects = new LinkedHashMap<>();
        private final List<TinyLifetime> children = new ArrayList<>();
        private boolean closed;

        TinyLifetime(TinyContainer container, @Nullable TinyLifetime parent, String scope) {
            this.container = container;
            this.parent = parent;
            this.scope = scope;
        }

        @Override
        public <T> T getInstance(Class<T> type) {
            requireOpen();
            Object found = find(type);
            if (found != null) {
                return type.cast(found);
            }
            Class<?> creatable = container.classes.stream().filter(type::isAssignableFrom).findFirst()
                    .orElseThrow(() -> new NoSuchElementException("no " + type.getName()));
            return type.cast(home(creatable).create(creatable));
        }

        @Override
        public <T> void addInstance(Class<T> type, T instance) {
            requireOpen();
            objects.put(type, instance);
        }

        @Override
        public void onClose(AutoCloseable resource) {}

        @Override
        public <T> Optional<T> findInstance(Class<T> type) {
            try {
                return Optional.of(getInstance(type));
            } catch (NoSuchElementException e) {
                return Optional.empty();
            }
        }

        @Override
        public Lifetime open(String scope) {
            requireOpen();
            TinyLifetime child = new TinyLifetime(container, this, TinyContainer.known(scope));
            children.add(child);
            return child;
        }

        @Override
        public void close() {
            if (closed) {
                return;
            }
            children.forEach(TinyLifetime::close);
            for (Object object : objects.values()) {
                if (object instanceof AutoCloseable closeable) {
                    try {
                        closeable.close();
                    } catch (Exception e) {
                        throw new IllegalStateException(e);
                    }
                }
            }
            closed = true;
        }

        private @Nullable Object find(Class<?> type) {
            for (TinyLifetime lifetime = this; lifetime != null; lifetime = lifetime.parent) {
                for (Map.Entry<Class<?>, Object> entry : lifetime.objects.entrySet()) {
                    if (type.isAssignableFrom(entry.getKey())) {
                        return entry.getValue();
                    }
                }
            }
            return container.instances.entrySet().stream().filter(entry -> type.isAssignableFrom(entry.getKey()))
                    .map(Map.Entry::getValue).findFirst().orElse(null);
        }

        private TinyLifetime home(Class<?> type) {
            String wanted = container.scopeOf.get(type);
            for (TinyLifetime lifetime = this; lifetime != null; lifetime = lifetime.parent) {
                if (lifetime.scope.equals(wanted)) {
                    return lifetime;
                }
            }
            return this;
        }

        private Object create(Class<?> type) {
            Object existing = objects.get(type);
            if (existing != null) {
                return existing;
            }
            Constructor<?> constructor = type.getDeclaredConstructors()[0];
            Object[] arguments = new Object[constructor.getParameterCount()];
            for (int i = 0; i < arguments.length; i++) {
                arguments[i] = getInstance(constructor.getParameterTypes()[i]);
            }
            try {
                constructor.setAccessible(true);
                Object created = constructor.newInstance(arguments);
                objects.put(type, created);
                return created;
            } catch (ReflectiveOperationException e) {
                throw new IllegalArgumentException("cannot construct " + type.getName(),
                        e instanceof InvocationTargetException target ? target.getCause() : e);
            }
        }

        private void requireOpen() {
            if (closed) {
                throw new IllegalStateException("the lifetime is closed");
            }
        }
    }
}
