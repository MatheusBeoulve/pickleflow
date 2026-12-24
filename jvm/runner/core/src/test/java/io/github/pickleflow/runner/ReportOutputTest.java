package io.github.pickleflow.runner;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

class ReportOutputTest {

    @Test
    void writesToStandardOutputAsItComesWithoutClosingIt() throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        PrintStream stream = new PrintStream(bytes, false, StandardCharsets.UTF_8);
        try (ReportOutput out = ReportOutput.stdout(stream)) {
            out.append("one\n").append('2').append("x3y", 1, 2);
            assertThat(bytes.toString(StandardCharsets.UTF_8)).as("flushed at once").isEqualTo("one\n23");
        }
        stream.print("still open");
        stream.flush();
        assertThat(stream.checkError()).isFalse();
    }

    @Test
    void writesAFileAsItGoesCreatingItsDirectoriesOnlyOnceWrittenTo(@TempDir Path dir) throws Exception {
        Path file = dir.resolve("a/b/results.ndjson");
        try (ReportOutput out = ReportOutput.stream(file)) {
            assertThat(file.getParent()).doesNotExist();
            out.append("{\"event\":\"started\"}\n");
            assertThat(file).as("each line out at once").hasContent("{\"event\":\"started\"}");
        }
        ReportOutput.stream(dir.resolve("never/written.ndjson")).close();
        assertThat(dir.resolve("never")).doesNotExist();
    }

    @Test
    void writesADocumentInItsPlaceOnlyWhenClosedAndNotAtAllWhenNothingWasWritten(@TempDir Path dir) throws Exception {
        Path file = dir.resolve("xml/TEST-pickleflow.xml");
        Files.createDirectories(file.getParent());
        Files.writeString(file, "the last run's");
        try (ReportOutput out = ReportOutput.document(file)) {
            out.append("<testsuites>").append("</testsuites>");
            assertThat(file).as("never half written").hasContent("the last run's");
        }
        assertThat(file).hasContent("<testsuites></testsuites>");
        try (Stream<Path> files = Files.list(file.getParent())) {
            assertThat(files).containsExactly(file);
        }

        ReportOutput.document(dir.resolve("none/TEST-pickleflow.xml")).close();
        assertThat(dir.resolve("none")).doesNotExist();
    }
}
