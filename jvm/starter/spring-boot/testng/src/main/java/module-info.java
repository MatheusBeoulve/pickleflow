/**
 * Spring Boot TestNG starter: the run's glue from a plain Spring context, the TestNG runner, and reporters.
 */
module io.github.pickleflow.starter.springboot.testng {
    requires transitive io.github.pickleflow.starter.springboot;
    requires transitive io.github.pickleflow.runner.testng;
}
