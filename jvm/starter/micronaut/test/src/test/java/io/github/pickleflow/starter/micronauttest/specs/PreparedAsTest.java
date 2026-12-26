package io.github.pickleflow.starter.micronauttest.specs;

import io.github.pickleflow.platform.tck.ConfigurerContract.ContextGlue;
import io.micronaut.context.annotation.Requires;
import io.micronaut.test.context.TestContext;
import io.micronaut.test.context.TestExecutionListener;
import jakarta.inject.Singleton;

/** Tells the test instance of a {@link ShelfTest} context that Micronaut Test prepared it as one. */
@Singleton
@Requires(property = "contract.shelf")
public class PreparedAsTest implements TestExecutionListener {

    @Override
    public void beforeTestMethod(TestContext testContext) {
        if (testContext.getTestInstance() instanceof ContextGlue glue) {
            glue.preparedAsTestInstance();
        }
    }
}
