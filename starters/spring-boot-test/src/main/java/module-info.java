/**
 * Spring Boot Test ({@link org.springframework.test.context.TestContextManager}) integration for PickleFlow scopes.
 */
module io.pickleflow.starter.springboot.test {
    requires transitive io.pickleflow.starter.springboot.core;
    requires transitive spring.test;
    requires transitive spring.boot.test;

    exports io.pickleflow.starter.springboot.test;
}
