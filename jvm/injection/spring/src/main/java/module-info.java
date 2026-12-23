/**
 * Spring {@link org.springframework.context.ConfigurableApplicationContext} implementation of
 * {@link io.github.pickleflow.injection.api.ObjectContainer} and {@link io.github.pickleflow.injection.api.Lifetime}.
 */
module io.github.pickleflow.injection.spring {
    requires transitive io.github.pickleflow.injection.api;
    requires transitive spring.context;
    requires transitive spring.beans;
    requires spring.core;
    requires transitive jakarta.inject;

    exports io.github.pickleflow.injection.spring;
}
