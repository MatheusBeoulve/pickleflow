package io.github.pickleflow.glue.annotation.api;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Marks a glue method converting a step's {@link io.github.pickleflow.gherkin.model.DocString DocString} of the given content
 * types (for example {@code "json"}, {@code "application/json"}, {@code "xml"}) into its return type: it takes the
 * DocString's body as a {@link String} and is called for every step whose bound method takes that type as its trailing
 * argument. Without content types it converts the DocStrings written without one. When a {@link DataTableType} also
 * converts into the same return type, a step taking that type accepts either a DataTable or a DocString. Two methods
 * converting one content type into one type are an error. Visibility across packages and build modules follows
 * {@link Glue}. An instance method runs on the glue object of the scenario's lifetime, as the steps do; a static
 * method needs none.
 *
 * <pre>{@code
 * record Order(String sku, int quantity) {}
 *
 * @DocStringType({"json", "application/json"})
 * Order order(String body) {
 *     return mapper.readValue(body, Order.class);
 * }
 *
 * }{@literal @}{@code When("the shopper submits the order:")
 * void submit(Order order) { ... }
 * }</pre>
 *
 * @since 0.1.0
 */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.METHOD)
public @interface DocStringType {

    /**
     * @return the content types of the DocStrings it converts; none, the default, for the DocStrings written without
     *         a content type
     */
    String[] value() default {};
}
