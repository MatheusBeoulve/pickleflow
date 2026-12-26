package io.github.pickleflow.intellij.java.execution;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class AssertionFailuresUnitTest {

    @Test
    void readsTheThrownClassOffTheFirstLineOfAStackTrace() {
        assertThat(AssertionFailures.thrownClass("""
                org.opentest4j.AssertionFailedError: expected: <1> but was: <2>
                \tat sample.CartSteps.count(CartSteps.java:12)
                """)).isEqualTo("org.opentest4j.AssertionFailedError");
        assertThat(AssertionFailures.thrownClass("java.lang.AssertionError\n\tat sample.A.b(A.java:1)"))
                .isEqualTo("java.lang.AssertionError");
        assertThat(AssertionFailures.thrownClass("sample.Outer$Broken: no"))
                .isEqualTo("sample.Outer$Broken");
    }

    @Test
    void findsNoThrownClassWithoutAStackTrace() {
        assertThat(AssertionFailures.thrownClass(null)).isNull();
        assertThat(AssertionFailures.thrownClass("")).isNull();
        assertThat(AssertionFailures.thrownClass("Sample Cart failed: 2 scenarios")).isNull();
    }

    @Test
    void namesTheAssertionLibrariesFailuresAsAssertions() {
        assertThat(AssertionFailures.byName("java.lang.AssertionError")).isTrue();
        assertThat(AssertionFailures.byName("org.opentest4j.AssertionFailedError")).isTrue();
        assertThat(AssertionFailures.byName("org.junit.ComparisonFailure")).isTrue();
        assertThat(AssertionFailures.byName("org.opentest4j.MultipleFailuresError")).isTrue();
        assertThat(AssertionFailures.byName("org.assertj.core.error.AssertJMultipleFailuresError")).isTrue();
        assertThat(AssertionFailures.byName("java.lang.IllegalStateException")).isFalse();
        assertThat(AssertionFailures.byName("java.lang.NullPointerException")).isFalse();
    }
}
