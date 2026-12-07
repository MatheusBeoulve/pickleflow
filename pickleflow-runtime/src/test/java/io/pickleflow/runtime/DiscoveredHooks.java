package io.pickleflow.runtime;

import io.pickleflow.injection.api.Lifetime;
import io.pickleflow.platform.api.EventListener;
import io.pickleflow.platform.api.Middleware;
import io.pickleflow.platform.api.RunHooks;

import java.util.List;
import java.util.function.Function;

/**
 * Run hooks {@link LauncherTest} discovers, as generated ones are: its test copies them into an unnamed module, so they
 * name nothing but the platform API, and say they ran through a system property.
 */
public final class DiscoveredHooks implements RunHooks {

    /** Set to the kind of node the around wrapped. */
    static final String PROPERTY = "pickleflow.test.discovered.around";

    @Override
    public List<Ordered<Middleware>> arounds() {
        return List.of(new Ordered<>(execution -> {
            System.setProperty(PROPERTY, execution.node().descriptor().kind().name());
            execution.proceed();
        }, 0));
    }

    @Override
    public List<Ordered<Function<Lifetime, EventListener>>> observers() {
        return List.of();
    }

    @Override
    public List<Class<?>> glue() {
        return List.of(DiscoveredHooks.class);
    }
}
