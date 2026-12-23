package io.github.pickleflow.cli.workspace;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;

/** The freshness found by walking the workspace is given again for a while, unless something says it changed. */
class FreshnessCacheTest {

    private static final Instant WRITTEN = Instant.parse("2026-12-18T10:00:00Z");

    @TempDir
    Path workspace;

    private final AtomicLong now = new AtomicLong();
    private Path vocabulary;
    private Path glue;

    private WorkspaceIndex index() throws IOException {
        vocabulary = Files.createDirectories(workspace.resolve(".pickleflow")).resolve("vocabulary.json");
        Files.writeString(vocabulary, "{ \"format\": 1 }", StandardCharsets.UTF_8);
        glue = Files.createDirectories(workspace.resolve("glue")).resolve("pay_steps.py");
        Files.writeString(glue, "def pays(): pass\n", StandardCharsets.UTF_8);
        Files.writeString(workspace.resolve("pickleflow.json"), """
                { "producers": [ { "name": "python", "run": "true", "watch": ["glue/**/*.py"] } ] }
                """, StandardCharsets.UTF_8);
        Files.setLastModifiedTime(vocabulary, FileTime.from(WRITTEN));
        Files.setLastModifiedTime(glue, FileTime.from(WRITTEN.minusSeconds(60)));
        return new WorkspaceIndex(WorkspaceConfig.load(workspace, null, false, false), now::get);
    }

    @Test
    void aFreshnessIsGivenAgainUntilItsTimeIsUp() throws IOException {
        WorkspaceIndex index = index();
        assertThat(index.freshness().status()).isEqualTo(WorkspaceIndex.Freshness.Status.FRESH);

        Files.setLastModifiedTime(glue, FileTime.from(WRITTEN.plusSeconds(60)));
        assertThat(index.freshness().status()).as("given again").isEqualTo(WorkspaceIndex.Freshness.Status.FRESH);
        now.addAndGet(WorkspaceIndex.FRESHNESS_REUSED_FOR.toNanos());
        assertThat(index.freshness().status()).isEqualTo(WorkspaceIndex.Freshness.Status.STALE);
    }

    @Test
    void aChangedFileADirtyIndexOrANewVocabularyIsFoundAtOnce() throws IOException {
        WorkspaceIndex index = index();
        assertThat(index.freshness().status()).isEqualTo(WorkspaceIndex.Freshness.Status.FRESH);

        Files.setLastModifiedTime(glue, FileTime.from(WRITTEN.plusSeconds(60)));
        index.fileChanged(glue);
        assertThat(index.freshness().status()).isEqualTo(WorkspaceIndex.Freshness.Status.STALE);

        // the producer ran: a vocabulary newer than the glue
        Files.setLastModifiedTime(vocabulary, FileTime.from(WRITTEN.plusSeconds(120)));
        assertThat(index.freshness().status()).isEqualTo(WorkspaceIndex.Freshness.Status.FRESH);

        Files.setLastModifiedTime(glue, FileTime.from(WRITTEN.plusSeconds(180)));
        index.markDirty();
        assertThat(index.freshness().status()).isEqualTo(WorkspaceIndex.Freshness.Status.STALE);
    }
}
