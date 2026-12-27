package io.github.pickleflow.starter.micronaut.test;

import io.github.pickleflow.platform.api.ConfiguredBy;
import io.micronaut.test.extensions.junit5.annotation.MicronautTest;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Runs scenarios as tests of the class carrying it: its {@code @MicronautTest} annotation (or the default
 * {@code @MicronautTest} implied by this annotation), its {@code @Property} annotations and its {@code @MockBean}
 * factory methods describe the application context the scenarios run in, as they describe a JUnit test's.
 *
 * <pre>{@code
 * @MicronautScenarios
 * @Where("@orders")                    // the scenarios tagged @orders; without it, every scenario
 * public class OrderSteps {
 *
 *     @Inject Orders orders;
 *     @Inject StockService stock;
 *
 *     @MockBean(DefaultStockService.class)
 *     StockService stock() {
 *         return mock(StockService.class);
 *     }
 *
 *     @Given("the stock of {string} is {int}")
 *     public void stockIs(String sku, int quantity) { ... }
 * }
 * }</pre>
 *
 * <p>In each scenario the class's glue object is the test instance: Micronaut Test injects it as it injects a test's,
 * its mocks in place, and its listeners see the scenario as one test method, so test transactions wrap the scenario.
 * The other glue of the scenario is made from the same context: it takes its beans, the mocks included, through its
 * constructor. Mocks belong on this class alone, as on a JUnit test class: glue declaring {@code @MockBean} elsewhere
 * is an error of the build, and fails the scenario.</p>
 *
 * <p>A scenario runs in one context. Where a class narrowed by {@code @Where} and one for every scenario both apply,
 * the narrowed one's is used; two narrowed ones, or two for every scenario, are an error of the build.</p>
 *
 * @since 0.1.0
 */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.TYPE)
@MicronautTest
@ConfiguredBy(value = MicronautTestConfigurer.class, exclusive = "io.micronaut.test.annotation.MockBean",
        exclusiveOnClass = {
                "io.micronaut.test.extensions.junit5.annotation.MicronautTest",
                "io.micronaut.context.annotation.Property",
                "io.micronaut.context.annotation.Properties",
                "io.micronaut.context.annotation.PropertySource",
                "io.micronaut.context.annotation.Requires"})
public @interface MicronautScenarios {
}
