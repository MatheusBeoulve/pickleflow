/**
 * Spring {@link org.springframework.core.env.Environment} implementation of
 * {@link io.pickleflow.config.api.Configuration}.
 */
module io.pickleflow.config.spring {
    requires transitive io.pickleflow.config.api;
    requires transitive spring.core;

    exports io.pickleflow.config.spring;
}
