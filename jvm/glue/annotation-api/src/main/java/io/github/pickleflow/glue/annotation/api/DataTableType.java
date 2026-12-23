package io.github.pickleflow.glue.annotation.api;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Marks a glue method converting a step's {@link io.github.pickleflow.gherkin.model.DataTable DataTable} into its return type:
 * it takes the DataTable and is called for every step whose bound method takes that type as its trailing argument,
 * {@link Transpose transposed} first when that parameter says so. When a {@link DocStringType} also converts into the
 * same return type, a step taking that type accepts either a DataTable or a DocString. Two methods converting into one
 * type are an error. Visibility across packages and build modules follows {@link Glue}. An instance method runs on the
 * glue object of the scenario's lifetime, as the steps do; a static method needs none.
 *
 * <pre>{@code
 * record Customer(String name, String email) {}
 *
 * @DataTableType
 * List<Customer> customers(DataTable table) {
 *     return table.asMaps().stream().map(row -> new Customer(row.get("name"), row.get("email"))).toList();
 * }
 *
 * @Given("these customers:")
 * void knownCustomers(List<Customer> customers) { ... }
 * }</pre>
 *
 * @since 0.1.0
 */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.METHOD)
public @interface DataTableType {
}
