package io.pickleflow.injection.api;

import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Function;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ObjectFactoryTest {

    interface Clock {
        long millis();
    }

    static final class FixedClock implements Clock {
        @Override
        public long millis() {
            return 42L;
        }
    }

    abstract static class AbstractThing {
    }

    @Test
    void registersResolvesAndIsolatesChildScopes() {
        AtomicBoolean rootClosed = new AtomicBoolean();
        AtomicBoolean childClosed = new AtomicBoolean();

        try (InMemoryFactory root = new InMemoryFactory(null, rootClosed)) {
            root.register(FixedClock.class);
            root.register(Clock.class, "primary", () -> 100L);
            root.register(Clock.class, "secondary", () -> 200L);

            assertThat(root.get(FixedClock.class)).map(FixedClock::millis).contains(42L);
            assertThat(root.get(Clock.class, "primary")).map(Clock::millis).contains(100L);
            assertThat(root.get(Clock.class, "secondary")).map(Clock::millis).contains(200L);
            assertThat(root.get(String.class)).isEmpty();

            try (ObjectFactory child = new InMemoryFactory(root, childClosed)) {
                child.register(String.class, "scenario-1");
                assertThat(child.get(FixedClock.class)).map(FixedClock::millis).contains(42L);
                assertThat(child.get(Clock.class, "primary")).map(Clock::millis).contains(100L);
                assertThat(child.get(String.class)).contains("scenario-1");
                assertThat(root.get(String.class)).isEmpty();
            }

            assertThat(childClosed).isTrue();
            assertThat(rootClosed).isFalse();
            assertThat(root.get(String.class)).isEmpty();
        }

        assertThat(rootClosed).isTrue();
    }

    @Test
    void openScopeAndFailuresRaiseInjectionExceptionCleanly() {
        try (ObjectFactory root = new InMemoryFactory(null, new AtomicBoolean())) {
            try (ObjectFactory child = root.openScope()) {
                child.register(Integer.class, 7);
                assertThat(child.get(Integer.class)).contains(7);
            }
            assertThat(root.get(Integer.class)).isEmpty();
            assertThatThrownBy(() -> root.register(AbstractThing.class))
                    .isInstanceOf(InjectionException.class)
                    .hasMessageContaining("AbstractThing");
        }
    }

    private static final class InMemoryFactory implements ObjectFactory {

        private final InMemoryFactory parent;
        private final AtomicBoolean closed;
        private final Map<Class<?>, Object> byType = new HashMap<>();
        private final Map<NamedKey, Object> byName = new HashMap<>();
        private boolean isClosed;

        private InMemoryFactory(@Nullable InMemoryFactory parent, AtomicBoolean closed) {
            this.parent = parent;
            this.closed = closed;
        }

        @Override
        public <T> Optional<T> get(Class<T> type) {
            ensureOpen();
            Object local = byType.get(type);
            if (local != null) {
                return Optional.of(type.cast(local));
            }
            return parent != null ? parent.get(type) : Optional.empty();
        }

        @Override
        public <T> Optional<T> get(Class<T> type, String name) {
            ensureOpen();
            Object local = byName.get(new NamedKey(type, name));
            if (local != null) {
                return Optional.of(type.cast(local));
            }
            return parent != null ? parent.get(type, name) : Optional.empty();
        }

        @Override
        public void register(Class<?> type) {
            ensureOpen();
            try {
                byType.put(type, type.getDeclaredConstructor().newInstance());
            } catch (ReflectiveOperationException e) {
                throw new InjectionException("Cannot instantiate " + type.getName(), e);
            }
        }

        @Override
        public <T> void register(Class<T> type, T instance) {
            ensureOpen();
            byType.put(type, type.cast(instance));
        }

        @Override
        public <T> void register(Class<T> type, String name, T instance) {
            ensureOpen();
            byName.put(new NamedKey(type, name), type.cast(instance));
        }

        @Override
        public <T> void registerFactory(Class<T> type, Function<? super ObjectFactory, ? extends T> factory) {
            register(type, factory.apply(this));
        }

        @Override
        public ObjectFactory openScope() {
            ensureOpen();
            return new InMemoryFactory(this, new AtomicBoolean());
        }

        @Override
        public void close() {
            isClosed = true;
            byType.clear();
            byName.clear();
            closed.set(true);
        }

        private void ensureOpen() {
            if (isClosed) {
                throw new InjectionException("Scope already closed");
            }
        }

        private record NamedKey(Class<?> type, String name) {
        }
    }
}
