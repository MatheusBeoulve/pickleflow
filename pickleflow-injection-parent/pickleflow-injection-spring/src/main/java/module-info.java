/**
 * Spring {@link org.springframework.context.ConfigurableApplicationContext} implementation of
 * {@link io.pickleflow.injection.api.ObjectContainer} and {@link io.pickleflow.injection.api.Lifetime}.
 */
module io.pickleflow.injection.spring {
    requires transitive io.pickleflow.injection.api;
    requires transitive spring.context;
    requires transitive spring.beans;
    requires spring.core;
    requires transitive jakarta.inject;

    exports io.pickleflow.injection.spring;
}
