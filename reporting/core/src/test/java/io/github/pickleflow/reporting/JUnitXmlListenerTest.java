package io.github.pickleflow.reporting;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class JUnitXmlListenerTest {

    @ParameterizedTest(name = "{0} ns is {1} s")
    @CsvSource({
        "0,             0.000",
        "499999,        0.000",
        "500000,        0.001",
        "7000000,       0.007",
        "14000000,      0.014",
        "1234000000,    1.234",
        "59999500000,   60.000",
        "3600000000000, 3600.000"})
    void writesSecondsToTheMillisecondTheSameOnEveryHost(long nanos, String seconds) {
        assertThat(JUnitXmlListener.seconds(Duration.ofNanos(nanos))).isEqualTo(seconds);
    }

    @Test
    void writesDurationsLongerThanNanosecondsCountInALong() {
        assertThat(JUnitXmlListener.seconds(Duration.ofMillis(Long.MAX_VALUE))).isEqualTo("9223372036854775.807");
        assertThat(JUnitXmlListener.seconds(Duration.ofDays(200 * 365))).isEqualTo("6307200000.000");
        assertThat(JUnitXmlListener.seconds(Duration.ofSeconds(Long.MAX_VALUE, 999_999_999)))
                .isEqualTo("9223372036854775808.000");
    }

    @Test
    void refusesANegativeDurationAsNoOutcomeHasOne() {
        assertThatThrownBy(() -> JUnitXmlListener.seconds(Duration.ofMillis(-1)))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
