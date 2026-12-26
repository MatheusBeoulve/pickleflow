package io.github.pickleflow.starter.springtest;

import io.github.pickleflow.injection.api.Lifetime;
import io.github.pickleflow.injection.spring.SpringObjectContainer;
import io.github.pickleflow.platform.api.Configurer;
import io.github.pickleflow.platform.tck.ConfigurerContract;
import io.github.pickleflow.starter.springboot.test.SpringTestConfigurer;
import jakarta.inject.Inject;
import org.junit.jupiter.api.AfterEach;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.test.context.TestContext;
import org.springframework.test.context.TestExecutionListener;
import org.springframework.test.context.TestExecutionListeners;
import org.springframework.test.context.TestExecutionListeners.MergeMode;

class SpringTestConfigurerContractTest extends ConfigurerContract {

    @AfterEach
    void clearContexts() {
        SpringTestConfigurer.clearCache();
    }

    @Override
    protected Lifetime newRunLifetime() {
        return SpringObjectContainer.standalone().open("run");
    }

    @Override
    protected Configurer newConfigurer() {
        return SpringTestConfigurer.of(ShelfTest.class);
    }

    @Override
    protected Class<?> contextObject() {
        return Shelf.class;
    }

    @Override
    protected Class<? extends ContextGlue> glue() {
        return Clerk.class;
    }

    /** Glue taking what only the context gives, which the context does not hold. */
    public static final class Clerk extends ContextGlue {
        /** @param shelf the context's */
        @Inject
        public Clerk(Shelf shelf) {
            super(shelf);
        }
    }

    /** What only the test context gives. */
    public static final class Shelf {}

    /** The test context's configuration. */
    @Configuration(proxyBeanMethods = false)
    static class ShelfConfig {
        @Bean
        Shelf shelf() {
            return new Shelf();
        }
    }

    @Override
    protected Class<? extends ContextGlue> testGlue() {
        return ShelfTest.class;
    }

    /** The test class each scope runs as a test of, glue taking what only its context gives. */
    @SpringBootTest(classes = ShelfConfig.class)
    @TestExecutionListeners(listeners = PreparedAsTest.class, mergeMode = MergeMode.MERGE_WITH_DEFAULTS)
    public static final class ShelfTest extends ContextGlue {
        /** @param shelf the context's */
        public ShelfTest(Shelf shelf) {
            super(shelf);
        }
    }

    /** Tells the test instance Spring prepares that it did. */
    public static final class PreparedAsTest implements TestExecutionListener {
        @Override
        public void prepareTestInstance(TestContext testContext) {
            ((ContextGlue) testContext.getTestInstance()).preparedAsTestInstance();
        }
    }
}
