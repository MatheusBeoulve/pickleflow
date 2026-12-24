package io.github.pickleflow.reporting;

import org.junit.jupiter.api.Test;

import java.net.URI;

import static org.assertj.core.api.Assertions.assertThat;

class PlacesTest {

    private static final URI REPORT = URI.create("file:///work/build/reports/events.ndjson");

    @Test
    void writesAFileRelativeToTheReportsFile() {
        assertThat(Places.relative(REPORT, "file:///work/build/reports/a.feature")).isEqualTo("a.feature");
        assertThat(Places.relative(REPORT, "file:/work/src/test/resources/features/pay.feature"))
                .isEqualTo("../../src/test/resources/features/pay.feature");
        assertThat(Places.relative(REPORT, "file:///elsewhere/a.feature")).isEqualTo("../../../elsewhere/a.feature");
        assertThat(Places.relative(REPORT, "file:///work/build/reports/sub/../b.feature")).isEqualTo("b.feature");
        assertThat(Places.relative(REPORT, "file:///work/build/reports/caf%C3%A9%20au%20lait.feature"))
                .isEqualTo("caf%C3%A9%20au%20lait.feature");
    }

    @Test
    void writesAnyOtherPlaceAsTheRunGivesIt() {
        assertThat(Places.relative(REPORT, null)).isEmpty();
        assertThat(Places.relative(null, "file:///work/a.feature")).isEqualTo("file:///work/a.feature");
        assertThat(Places.relative(REPORT, "classpath:features/a.feature")).isEqualTo("classpath:features/a.feature");
        assertThat(Places.relative(REPORT, "jar:file:/lib.jar!/a.feature")).isEqualTo("jar:file:/lib.jar!/a.feature");
        assertThat(Places.relative(REPORT, "not a uri")).isEqualTo("not a uri");
        assertThat(Places.relative(URI.create("file:///C:/work/events.ndjson"), "file:///D:/work/a.feature"))
                .isEqualTo("file:///D:/work/a.feature");
        assertThat(Places.relative(URI.create("file:///C:/work/events.ndjson"), "file:///c:/work/a.feature"))
                .as("one drive, however written").isEqualTo("a.feature");
        assertThat(Places.relative(URI.create("file://server/share/events.ndjson"), "file:///share/a.feature"))
                .isEqualTo("file:///share/a.feature");
    }
}
