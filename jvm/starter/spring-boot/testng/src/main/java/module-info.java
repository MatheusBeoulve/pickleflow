/**
 * Spring Boot TestNG starter wiring Spring Environment, Spring ApplicationContext lifetimes, the TestNG runner, and
 * reporters.
 */
module io.github.pickleflow.starter.springboot.testng {
    requires transitive io.github.pickleflow.starter.springboot.core;
    requires transitive io.github.pickleflow.runner.testng;
}
