package io.github.pickleflow.starter.standalone;

import com.google.inject.Module;
import io.github.pickleflow.platform.api.ConfiguredBy;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Runs scenarios with a Guice injector made from the {@link #modules()} named here: Guice has no test annotations of
 * its own, so this one carries what a scenario's injector is made of.
 *
 * <pre>{@code
 * @GuiceScenarios(modules = ShopModule.class)
 * @Where("@orders")                    // the scenarios tagged @orders; without it, every scenario
 * public class OrderSteps {
 *
 *     private final Orders orders;
 *
 *     public OrderSteps(Orders orders) {
 *         this.orders = orders;
 *     }
 *
 *     @When("the customer orders {string}")
 *     public void order(String item) { ... }
 * }
 * }</pre>
 *
 * <p>The injector is made once in a run for the class carrying this annotation, and its singletons are shared by the
 * scenarios it serves; the run's {@code Configuration} is bound in it, so a module's {@code @Provides} methods take
 * it. In each scenario, its glue, this class's included, is made from the injector: what a module binds or a scope
 * annotation scopes comes from Guice, and the glue and the classes its constructors take, which Guice would build
 * anew for each lookup, are made once for the scenario and closed, when {@link AutoCloseable}, when it ends.</p>
 *
 * <p>A scenario runs in one context. Where a class narrowed by {@code @Where} and one for every scenario both apply,
 * the narrowed one's is used; two narrowed ones, or two for every scenario, are an error of the build.</p>
 *
 * @since 0.1.0
 */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.TYPE)
@ConfiguredBy(GuiceScenariosConfigurer.class)
public @interface GuiceScenarios {

    /**
     * The modules the injector is made of, each made with a constructor taking nothing.
     *
     * @return module classes
     */
    Class<? extends Module>[] modules() default {};
}
