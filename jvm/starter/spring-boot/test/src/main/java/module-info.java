/**
 * Spring Boot Test ({@link org.springframework.test.context.TestContextManager}) integration for PickleFlow scopes.
 */
module io.github.pickleflow.starter.springboot.test {
    requires transitive io.github.pickleflow.starter.springboot.core;
    requires transitive spring.test;
    requires transitive spring.boot.test;

    exports io.github.pickleflow.starter.springboot.test;
}
