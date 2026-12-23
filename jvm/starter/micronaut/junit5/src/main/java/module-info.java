/**
 * Micronaut starter bundling {@code io.github.pickleflow.starter.micronaut.core} with the JUnit 5 runner.
 */
module io.github.pickleflow.starter.micronaut {
    requires transitive io.github.pickleflow.starter.micronaut.core;
    requires transitive io.github.pickleflow.runner.junit5;
}
