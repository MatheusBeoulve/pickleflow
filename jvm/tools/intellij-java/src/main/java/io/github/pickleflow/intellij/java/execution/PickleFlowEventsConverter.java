package io.github.pickleflow.intellij.java.execution;

import com.intellij.execution.testframework.TestConsoleProperties;
import com.intellij.execution.testframework.sm.runner.OutputToGeneralTestEventsConverter;
import jetbrains.buildServer.messages.serviceMessages.ServiceMessage;
import jetbrains.buildServer.messages.serviceMessages.ServiceMessageVisitor;
import jetbrains.buildServer.messages.serviceMessages.TestFailed;

import java.text.ParseException;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Reads the TeamCity messages of a PickleFlow run into the test tree, telling a failed assertion from an error: the
 * reporter, which knows no language, fails every node alike, and a failure whose stack trace is no
 * {@link AssertionError}'s is marked an error here, so the tree and the gutter show it as one.
 */
final class PickleFlowEventsConverter extends OutputToGeneralTestEventsConverter {

    /** The attribute of {@code testFailed} that makes the failure an error. */
    private static final String ERROR = "error";

    private final AssertionFailures failures;

    PickleFlowEventsConverter(String testFrameworkName, TestConsoleProperties consoleProperties) {
        super(testFrameworkName, consoleProperties);
        this.failures = new AssertionFailures(consoleProperties.getProject());
    }

    @Override
    protected void processServiceMessage(ServiceMessage message, ServiceMessageVisitor visitor)
            throws ParseException {
        super.processServiceMessage(asError(message), visitor);
    }

    private ServiceMessage asError(ServiceMessage message) throws ParseException {
        if (!(message instanceof TestFailed failed) || failed.getAttributes().containsKey(ERROR)
                || failures.isAssertion(failed.getStacktrace())) {
            return message;
        }
        Map<String, String> attributes = new LinkedHashMap<>(failed.getAttributes());
        attributes.put(ERROR, "true");
        ServiceMessage error = ServiceMessage.parse(ServiceMessage.asString(failed.getMessageName(), attributes));
        return error != null ? error : message;
    }
}
