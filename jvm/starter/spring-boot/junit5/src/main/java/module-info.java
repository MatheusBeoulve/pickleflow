/**
 * Spring Boot starter: the run's glue from a plain Spring context, the JUnit 5 runner, and reporters.
 *
 * <p>Named after JUnit Jupiter rather than its artifact's {@code junit5}: a module name ending in digits draws a
 * javac warning unless the module holds a package of that name, and this one holds none.</p>
 */
module io.github.pickleflow.starter.springboot.jupiter {
    requires transitive io.github.pickleflow.starter.springboot;
    requires transitive io.github.pickleflow.runner.junit5;
}
