package io.pickleflow.picocontainer;

import io.pickleflow.injection.api.InjectionException;
import io.pickleflow.injection.api.ObjectFactory;
import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PicoObjectFactoryTest {

    static final class PackagePrivateService {}

    public static final class ParentService {
        String id() {
            return "parent";
        }
    }

    public static final class ScopedState {
        private final ParentService service;
        int count;

        public ScopedState(ParentService service) {
            this.service = service;
        }

        ParentService service() {
            return service;
        }
    }

    @Test
    void cachesInstancesPerScopeAndIsolatesChildScopes() {
        try (ObjectFactory root = new PicoObjectFactory()) {
            root.register(ParentService.class);
            ParentService rootService = root.get(ParentService.class).orElseThrow();
            assertThat(root.get(ParentService.class)).containsSame(rootService);

            try (ObjectFactory childA = root.openScope();
                 ObjectFactory childB = root.openScope()) {
                childA.register(ScopedState.class);
                childB.register(ScopedState.class);

                ScopedState stateA1 = childA.get(ScopedState.class).orElseThrow();
                stateA1.count = 42;
                ScopedState stateA2 = childA.get(ScopedState.class).orElseThrow();
                assertThat(stateA2).isSameAs(stateA1);
                assertThat(stateA2.service()).isSameAs(rootService);

                ScopedState stateB = childB.get(ScopedState.class).orElseThrow();
                assertThat(stateB).isNotSameAs(stateA1);
                assertThat(stateB.count).isZero();
            }

            assertThat(root.get(ScopedState.class)).isEmpty();
        }
    }

    @Test
    void rejectsNonPublicGlueClassesFailFast() {
        try (ObjectFactory root = new PicoObjectFactory()) {
            assertThatThrownBy(() -> root.register(PackagePrivateService.class))
                    .isInstanceOf(InjectionException.class)
                    .hasMessageContaining("requires a public class with a public constructor");
        }
    }

    @Test
    void createsFactoryBindingsLazilyOncePerScopeWithoutReflection() {
        AtomicInteger created = new AtomicInteger();
        try (ObjectFactory root = new PicoObjectFactory()) {
            root.register(ParentService.class, new ParentService());
            try (ObjectFactory scenario = root.openScope()) {
                scenario.registerFactory(PackagePrivateService.class, objects -> {
                    created.incrementAndGet();
                    return new PackagePrivateService();
                });
                assertThat(created).hasValue(0);

                PackagePrivateService first = scenario.get(PackagePrivateService.class).orElseThrow();
                assertThat(scenario.get(PackagePrivateService.class)).containsSame(first);
                try (ObjectFactory child = scenario.openScope()) {
                    assertThat(child.get(PackagePrivateService.class)).containsSame(first);
                }
                assertThat(created).hasValue(1);

                scenario.registerFactory(PackagePrivateService.class, objects -> new PackagePrivateService());
                assertThat(scenario.get(PackagePrivateService.class)).containsSame(first);
            }
            assertThat(root.get(PackagePrivateService.class)).isEmpty();
        }
    }

    @Test
    void factoriesResolveDependenciesAndRejectCycles() {
        try (ObjectFactory root = new PicoObjectFactory()) {
            ParentService parent = new ParentService();
            root.register(ParentService.class, parent);
            root.registerFactory(ScopedState.class,
                    objects -> new ScopedState(objects.get(ParentService.class).orElseThrow()));
            assertThat(root.get(ScopedState.class).orElseThrow().service()).isSameAs(parent);

            root.registerFactory(PackagePrivateService.class, objects -> {
                objects.get(PackagePrivateService.class);
                return new PackagePrivateService();
            });
            assertThatThrownBy(() -> root.get(PackagePrivateService.class))
                    .isInstanceOf(InjectionException.class)
                    .hasStackTraceContaining("Circular dependency while creating");
        }
    }
}
