/**
 * Spring {@link org.springframework.core.env.Environment} implementation of
 * {@link io.github.pickleflow.config.api.Configuration}.
 */
module io.github.pickleflow.config.spring {
    requires transitive io.github.pickleflow.config.api;
    requires transitive spring.core;

    exports io.github.pickleflow.config.spring;
}
