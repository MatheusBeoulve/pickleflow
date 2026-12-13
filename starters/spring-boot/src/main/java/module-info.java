import io.pickleflow.expression.spel.SpelCustomizer;
import io.pickleflow.runner.core.ConfigurationProvider;
import io.pickleflow.runner.core.ExpressionEngineProvider;
import io.pickleflow.runner.core.ObjectContainerProvider;
import io.pickleflow.starter.springboot.SpringApplicationCustomizer;
import io.pickleflow.starter.springboot.SpringBootConfigurationProvider;
import io.pickleflow.starter.springboot.SpringBootExpressionEngineProvider;
import io.pickleflow.starter.springboot.SpringBootObjectContainerProvider;

/**
 * Spring Boot starter wiring Spring Environment, Spring ApplicationContext lifetimes, SpEL bean lookup, JUnit
 * Platform runner, and reporters.
 */
module io.pickleflow.starter.springboot {
    requires transitive io.pickleflow.glue.annotation.api;
    requires transitive io.pickleflow.processor.api;
    requires transitive io.pickleflow.runtime;
    requires transitive io.pickleflow.runner.junit;
    requires transitive io.pickleflow.injection.spring;
    requires transitive io.pickleflow.expression.spel;
    requires transitive io.pickleflow.config.spring;
    requires transitive io.pickleflow.reporting.console;
    requires transitive io.pickleflow.reporting.junitxml;
    requires transitive spring.boot;
    requires transitive spring.boot.autoconfigure;
    requires static io.avaje.spi;

    exports io.pickleflow.starter.springboot;

    uses SpringApplicationCustomizer;
    uses SpelCustomizer;

    provides ConfigurationProvider with SpringBootConfigurationProvider;
    provides ObjectContainerProvider with SpringBootObjectContainerProvider;
    provides ExpressionEngineProvider with SpringBootExpressionEngineProvider;
}
