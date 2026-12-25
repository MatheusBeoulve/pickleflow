package io.github.pickleflow.starter.micronauttest.specs;

import io.micronaut.context.annotation.Requires;
import io.micronaut.test.context.TestContext;
import io.micronaut.test.context.TestExecutionListener;
import jakarta.inject.Singleton;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/** Records what Micronaut Test's listeners are told, with the test, method and failure they are told of. */
@Singleton
@Requires(property = "fixture.listening")
public class RecordingListener implements TestExecutionListener {
    public static final List<String> EVENTS = new CopyOnWriteArrayList<>();

    private static void record(String event, TestContext context) {
        StringBuilder line = new StringBuilder(event).append(':').append(context.getTestName());
        if (context.getTestMethod() != null) {
            line.append(":method");
        }
        if (context.getTestInstance() instanceof ListenedTest) {
            line.append(":instance");
        }
        if (context.getTestException() != null) {
            line.append(':').append(context.getTestException().getMessage());
        }
        EVENTS.add(line.toString());
    }

    @Override
    public void beforeTestClass(TestContext testContext) {
        record("beforeTestClass", testContext);
    }

    @Override
    public void beforeTestMethod(TestContext testContext) {
        record("beforeTestMethod", testContext);
    }

    @Override
    public void beforeTestExecution(TestContext testContext) {
        record("beforeTestExecution", testContext);
    }

    @Override
    public void afterTestExecution(TestContext testContext) {
        record("afterTestExecution", testContext);
    }

    @Override
    public void afterTestMethod(TestContext testContext) {
        record("afterTestMethod", testContext);
    }

    @Override
    public void afterTestClass(TestContext testContext) {
        record("afterTestClass", testContext);
    }
}
