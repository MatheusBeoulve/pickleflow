package io.github.pickleflow.gherkin.model.query;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class NamePatternTest {

    @Test
    void matchesSubstringsIgnoringCase() {
        NamePattern pattern = NamePattern.of("card");

        assertThat(pattern.matches("Complete CARD payment")).isTrue();
        assertThat(pattern.matches("Token validation")).isFalse();
        assertThat(pattern.matches(null)).isFalse();
    }

    @Test
    void matchesGlobsAgainstTheWholeName() {
        assertThat(NamePattern.of("Checkout*").matches("Checkout Processing")).isTrue();
        assertThat(NamePattern.of("Checkout*").matches("My Checkout")).isFalse();
        assertThat(NamePattern.of("v?.0").matches("V2.0")).isTrue();
        assertThat(NamePattern.of("v?.0").matches("v2x0")).isFalse();
        assertThat(NamePattern.of("**/billing/**").matches("/features/billing/invoice.feature")).isTrue();
        assertThat(NamePattern.of("a+b(*)").matches("a+b(c)")).isTrue();
    }

    @Test
    void matchesEverythingWhenEmptyOrStar() {
        assertThat(NamePattern.of("").matches("anything")).isTrue();
        assertThat(NamePattern.of(" * ").matches("")).isTrue();
        assertThat(NamePattern.of("x")).isEqualTo(NamePattern.of(" x "));
    }
}
