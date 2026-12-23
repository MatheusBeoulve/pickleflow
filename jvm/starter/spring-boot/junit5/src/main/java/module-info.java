/**
 * Spring Boot starter wiring Spring Environment, Spring ApplicationContext lifetimes, the JUnit 5 runner, and
 * reporters.
 */
module io.github.pickleflow.starter.springboot {
    requires transitive io.github.pickleflow.starter.springboot.core;
    requires transitive io.github.pickleflow.runner.junit5;
}
