package io.github.pickleflow.starter.cdi;

import io.github.pickleflow.platform.api.ConfiguredBy;
import jakarta.enterprise.inject.spi.Extension;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Runs each scenario in a CDI SE container of its own, made as this annotation describes: CDI has no test
 * annotations of its own, so this one carries what the container is made of, as {@code SeContainerInitializer} is
 * given it.
 *
 * <pre>{@code
 * @CdiScenarios(beanClasses = InMemoryOrders.class, alternatives = FakePayments.class)
 * @Where("@orders")                    // the scenarios tagged @orders; without it, every scenario
 * public class OrderSteps {
 *
 *     @Inject Orders orders;
 *
 *     @When("the customer orders {string}")
 *     public void order(String item) { ... }
 * }
 * }</pre>
 *
 * <p>The container starts when the scenario first looks up an object and stops when it ends, so what is
 * {@code @ApplicationScoped} lives for the scenario, as under cucumber-jakarta-cdi. The run's {@code Configuration}
 * is a bean of it. In each scenario its glue, this class's included, comes from the container: a bean when it is one,
 * else made unmanaged, injected, once for the scenario, and disposed of when it ends.</p>
 *
 * <p>A scenario runs in one context. Where a class narrowed by {@code @Where} and one for every scenario both apply,
 * the narrowed one's is used; two narrowed ones, or two for every scenario, are an error of the build.</p>
 *
 * @since 0.1.0
 */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.TYPE)
@ConfiguredBy(CdiScenariosConfigurer.class)
public @interface CdiScenarios {

    /**
     * Whether the container discovers the bean archives on the class path, as it does by default; without it, its
     * beans are those named here alone.
     *
     * @return whether bean discovery is on
     */
    boolean discovery() default true;

    /**
     * Classes added as beans of the container.
     *
     * @return bean classes
     */
    Class<?>[] beanClasses() default {};

    /**
     * Classes whose packages, with the packages below them, are added to the container.
     *
     * @return classes naming packages
     */
    Class<?>[] packages() default {};

    /**
     * Portable extensions added to the container, each made with a constructor taking nothing.
     *
     * @return extension classes
     */
    Class<? extends Extension>[] extensions() default {};

    /**
     * Alternatives, or stereotypes of them, selected for the container.
     *
     * @return alternative classes
     */
    Class<?>[] alternatives() default {};
}
