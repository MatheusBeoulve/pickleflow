/**
 * Micronaut starter bundling {@code io.github.pickleflow.starter.micronaut} with the JUnit 5 runner.
 *
 * <p>Named after JUnit Jupiter rather than its artifact's {@code junit5}: a module name ending in digits draws a
 * javac warning unless the module holds a package of that name, and this one holds none.</p>
 */
module io.github.pickleflow.starter.micronaut.jupiter {
    requires transitive io.github.pickleflow.starter.micronaut;
    requires transitive io.github.pickleflow.runner.junit5;
}
