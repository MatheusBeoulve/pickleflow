package tck.contexts;

import io.github.pickleflow.platform.api.ConfigurationScope;
import io.github.pickleflow.platform.api.ContextConfigurer;

/** Gives a scenario the context the class it is made with describes. */
public final class ShopContext implements ContextConfigurer {

    private final Class<?> described;

    public ShopContext(Class<?> described) {
        this.described = described;
    }

    @Override
    public void configure(ConfigurationScope scope) {
        scope.lifetime().addInstance(Class.class, described);
    }
}
