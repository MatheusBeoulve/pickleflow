import io.github.pickleflow.runner.ObjectContainerProvider;
import io.github.pickleflow.starter.springboot.SpringBootObjectContainerProvider;

/**
 * Shared runner-agnostic Spring Boot PickleFlow starter: the run's glue from a plain Spring context, and reporters;
 * scenarios get their application contexts from {@code @SpringScenarios} classes.
 */
module io.github.pickleflow.starter.springboot {
    requires transitive io.github.pickleflow.glue.annotation.api;
    requires transitive io.github.pickleflow.platform.runtime;
    requires transitive io.github.pickleflow.runner;
    requires transitive io.github.pickleflow.injection.spring;
    requires transitive io.github.pickleflow.config.spring;
    requires transitive io.github.pickleflow.reporting;
    requires transitive spring.boot;
    requires transitive spring.boot.autoconfigure;
    requires static io.avaje.spi;

    exports io.github.pickleflow.starter.springboot;

    provides ObjectContainerProvider with SpringBootObjectContainerProvider;
}
