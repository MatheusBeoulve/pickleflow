package io.pickleflow.processor.api;

/**
 * Service provider interface supplying {@link Specification.Builder} instances from a runtime implementation such as
 * {@code pickleflow-platform}.
 */
@FunctionalInterface
public interface SpecificationProvider {

    /**
     * Creates a new specification builder with the given suite name.
     *
     * @param name display name of the root suite
     * @return fluent specification builder
     */
    Specification.Builder builder(String name);
}
