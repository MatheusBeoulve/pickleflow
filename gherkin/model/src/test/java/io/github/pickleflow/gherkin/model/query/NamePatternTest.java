package io.github.pickleflow.gherkin.model.query;

import org.junit.jupiter.api.Test;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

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
    void globsMatchAcrossStarsLettersOfAnyCaseAndWholeCodePoints() {
        assertThat(NamePattern.of("*pay*card*").matches("Pay by CARD")).isTrue();
        assertThat(NamePattern.of("*pay*card*").matches("Card then pay")).isFalse();
        assertThat(NamePattern.of("a*b*c").matches("abc")).isTrue();
        assertThat(NamePattern.of("a*b*c").matches("aXbYbZc")).isTrue();
        assertThat(NamePattern.of("a*b*c").matches("aXbYcZ")).isFalse();
        assertThat(NamePattern.of("*?").matches("")).isFalse();
        assertThat(NamePattern.of("STRASSE*").matches("straße")).isFalse();
        assertThat(NamePattern.of("ÉTÉ?").matches("été!")).isTrue();
        assertThat(NamePattern.of("x?y").matches("x\uD83D\uDE00y")).isTrue();
        assertThat(NamePattern.of("*.feature").matches("billing/*.feature")).isTrue();
    }

    @Test
    void manyStarsAgainstALongNameMatchWithoutBacktracking() {
        String name = "a".repeat(20_000);
        NamePattern pattern = NamePattern.of("*a*a*a*a*a*a*a*a*b");

        assertTimeoutPreemptively(Duration.ofSeconds(2), () -> {
            assertThat(pattern.matches(name)).isFalse();
            assertThat(pattern.matches(name + "b")).isTrue();
        });
    }

    @Test
    void matchesEverythingWhenEmptyOrStar() {
        assertThat(NamePattern.of("").matches("anything")).isTrue();
        assertThat(NamePattern.of(" * ").matches("")).isTrue();
        assertThat(NamePattern.of("x")).isEqualTo(NamePattern.of(" x "));
    }
}
