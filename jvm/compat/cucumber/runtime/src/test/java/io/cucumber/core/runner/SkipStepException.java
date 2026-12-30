package io.cucumber.core.runner;

import org.jspecify.annotations.NullMarked;

/**
 * As a library patching Cucumber's runner throws it, such as tzatziki for a guard that does not hold: Cucumber itself
 * has no such class.
 */
@NullMarked
public class SkipStepException extends RuntimeException {

    private static final long serialVersionUID = 1L;
}
