/**
 * Spring Boot TestNG starter wiring Spring Environment, Spring ApplicationContext lifetimes, the TestNG runner, and
 * reporters.
 */
module io.pickleflow.starter.springboot.testng {
    requires transitive io.pickleflow.starter.springboot.core;
    requires transitive io.pickleflow.runner.testng;
}
