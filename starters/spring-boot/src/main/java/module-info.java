/**
 * Spring Boot starter wiring Spring Environment, Spring ApplicationContext lifetimes, the JUnit 5 runner, and
 * reporters.
 */
module io.pickleflow.starter.springboot {
    requires transitive io.pickleflow.starter.springboot.core;
    requires transitive io.pickleflow.runner.junit5;
}
