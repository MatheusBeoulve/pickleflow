import io.pickleflow.runner.core.ConfigurationProvider;
import io.pickleflow.runner.core.ObjectContainerProvider;
import io.pickleflow.starter.springboot.testng.SpringApplicationCustomizer;
import io.pickleflow.starter.springboot.testng.SpringBootTestNGConfigurationProvider;
import io.pickleflow.starter.springboot.testng.SpringBootTestNGObjectContainerProvider;

/**
 * Spring Boot TestNG starter wiring Spring Environment, Spring ApplicationContext lifetimes, the TestNG runner, and
 * reporters.
 */
module io.pickleflow.starter.springboot.testng {
    requires transitive io.pickleflow.glue.annotation.api;
    requires transitive io.pickleflow.processor.api;
    requires transitive io.pickleflow.runtime;
    requires transitive io.pickleflow.runner.testng;
    requires transitive io.pickleflow.injection.spring;
    requires transitive io.pickleflow.config.spring;
    requires transitive io.pickleflow.reporting.console;
    requires transitive io.pickleflow.reporting.junitxml;
    requires transitive spring.boot;
    requires transitive spring.boot.autoconfigure;
    requires static io.avaje.spi;

    exports io.pickleflow.starter.springboot.testng;

    uses SpringApplicationCustomizer;

    provides ConfigurationProvider with SpringBootTestNGConfigurationProvider;
    provides ObjectContainerProvider with SpringBootTestNGObjectContainerProvider;
}
