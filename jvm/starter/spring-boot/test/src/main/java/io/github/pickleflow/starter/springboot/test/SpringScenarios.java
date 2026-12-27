package io.github.pickleflow.starter.springboot.test;

import io.github.pickleflow.platform.api.ConfiguredBy;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Runs scenarios as tests of the class carrying it: the Spring test annotations it carries, such as
 * {@code @SpringBootTest}, {@code @WebMvcTest}, {@code @ActiveProfiles} or {@code @TestPropertySource}, describe the
 * application context the scenarios run in, as they describe a JUnit test's.
 *
 * <pre>{@code
 * @SpringScenarios
 * @Where("@orders")                    // the scenarios tagged @orders; without it, every scenario
 * @WebMvcTest(OrderController.class)
 * public class OrderSteps {
 *
 *     @MockitoBean StockService stock;
 *     @Autowired MockMvcTester mvc;
 *
 *     @Given("the stock of {string} is {int}")
 *     public void stockIs(String sku, int quantity) { ... }
 * }
 * }</pre>
 *
 * <p>In each scenario the class's glue object is the test instance: Spring prepares it as it prepares a test's, its
 * {@code @Autowired} fields filled and its {@code @MockitoBean} and {@code @MockitoSpyBean} fields given the beans they
 * override, and Spring's test listeners see the scenario as one test method. The other glue of the scenario is made
 * from the same context: it takes its beans, the mocks included, through its constructor. A bean override belongs on
 * this class alone, as on a JUnit test class: glue declaring one elsewhere is an error of the build, and
 * fails the scenario.</p>
 *
 * <p>A scenario runs in one context. Where a class narrowed by {@code @Where} and one for every scenario both apply,
 * the narrowed one's is used; two narrowed ones, or two for every scenario, are an error of the build.</p>
 *
 * @since 0.1.0
 */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.TYPE)
@ConfiguredBy(value = SpringTestConfigurer.class, exclusive = {
        "org.springframework.test.context.bean.override.mockito.MockitoBean",
        "org.springframework.test.context.bean.override.mockito.MockitoSpyBean",
        "org.springframework.test.context.bean.override.convention.TestBean",
        "org.springframework.boot.test.mock.mockito.MockBean",
        "org.springframework.boot.test.mock.mockito.SpyBean",
        "org.springframework.test.context.DynamicPropertySource",
        "org.springframework.test.annotation.DirtiesContext",
        "org.springframework.test.context.jdbc.Sql",
        "org.springframework.test.context.jdbc.SqlGroup",
        "org.springframework.test.context.jdbc.SqlConfig",
        "org.springframework.test.context.jdbc.SqlMergeMode"}, exclusiveOnClass = {
        "org.springframework.test.context.BootstrapWith",
        "org.springframework.boot.test.context.SpringBootTest",
        "org.springframework.test.context.ContextConfiguration",
        "org.springframework.test.context.ContextHierarchy",
        "org.springframework.test.context.TestPropertySource",
        "org.springframework.test.context.TestPropertySources",
        "org.springframework.test.context.ActiveProfiles",
        "org.springframework.context.annotation.Import"},
        unsupported = "org.springframework.beans.factory.annotation.Lookup",
        managed = {"org.springframework.stereotype.Component", "jakarta.inject.Named"})
public @interface SpringScenarios {
}
