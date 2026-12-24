package io.github.pickleflow.reporting;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;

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
}
