/**
 * Spring Boot Test ({@link org.springframework.test.context.TestContextManager}) integration for PickleFlow scopes.
 */
module io.github.pickleflow.starter.springboot.test {
    requires transitive io.github.pickleflow.starter.springboot;
    requires transitive spring.test;
    requires transitive spring.boot.test;
    requires spring.core;

    exports io.github.pickleflow.starter.springboot.test;
}
