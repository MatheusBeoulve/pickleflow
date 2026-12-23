package io.github.pickleflow.cli.mcp;

import io.github.pickleflow.cli.workspace.WorkspaceConfig;
import io.github.pickleflow.cli.workspace.WorkspaceIndex;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** A vocabulary older than the files its producer watches is stale, told from file times alone. */
class VocabularyFreshnessTest {

    private static final Instant WRITTEN = Instant.parse("2026-12-18T10:00:00Z");

    @TempDir
    Path workspace;

    @Test
    @SuppressWarnings("unchecked")
    void answersFromAVocabularyOlderThanItsSourcesSaySo() throws IOException {
        Path vocabulary = Files.createDirectories(workspace.resolve(".pickleflow")).resolve("vocabulary.json");
        Files.writeString(vocabulary, """
                { "format": 1, "stepTypes": [ { "id": "pay", "kind": "WHEN", "pattern": "the shopper pays" } ] }
                """, StandardCharsets.UTF_8);
        Path glue = Files.createDirectories(workspace.resolve("glue")).resolve("pay_steps.py");
        Files.writeString(glue, "def pays(): pass\n", StandardCharsets.UTF_8);
        Path notes = workspace.resolve("notes.txt");
        Files.writeString(notes, "unwatched\n", StandardCharsets.UTF_8);
        Files.writeString(workspace.resolve("pickleflow.json"), """
                { "producers": [ { "name": "python", "run": "true", "watch": ["glue/**/*.py"] } ] }
                """, StandardCharsets.UTF_8);
        Files.setLastModifiedTime(vocabulary, FileTime.from(WRITTEN));
        Files.setLastModifiedTime(notes, FileTime.from(WRITTEN.plusSeconds(60)));
        WorkspaceIndex index = new WorkspaceIndex(WorkspaceConfig.load(workspace, null, false, false));

        Files.setLastModifiedTime(glue, FileTime.from(WRITTEN.minusSeconds(60)));
        assertThat(index.freshness().status()).isEqualTo(WorkspaceIndex.Freshness.Status.FRESH);
        assertThat(McpTools.call(index, McpTools.TOOL_SEARCH_STEPS, Map.of("query", "pays")))
                .doesNotContainKey("staleVocabulary");

        Files.setLastModifiedTime(glue, FileTime.from(WRITTEN.plusSeconds(60)));
        index.fileChanged(glue); // as the workspace watcher tells it
        Map<String, Object> stale = (Map<String, Object>) McpTools.call(index, McpTools.TOOL_SEARCH_STEPS,
                Map.of("query", "pays")).get("staleVocabulary");
        assertThat(stale).containsEntry("status", "STALE")
                .containsEntry("changedSince", List.of("glue/pay_steps.py"))
                .containsEntry("producers", List.of("python"))
                .containsEntry("writtenAt", WRITTEN.toString());
        assertThat((Map<String, Object>) McpTools.call(index, McpTools.TOOL_VOCABULARY_SUMMARY, Map.of())
                .get("freshness")).containsEntry("status", "STALE");
        assertThat(McpTools.call(index, McpTools.TOOL_FORMAT_FEATURE, Map.of("content", "Feature: x\n")))
                .as("a tool that needs no vocabulary").doesNotContainKey("staleVocabulary");
    }

    @Test
    void withNoProducerWatchingFilesFreshnessIsUnknown() throws IOException {
        Files.writeString(workspace.resolve("pickleflow.json"), "{}", StandardCharsets.UTF_8);
        WorkspaceIndex index = new WorkspaceIndex(WorkspaceConfig.load(workspace, null, false, false));
        assertThat(index.freshness().status()).isEqualTo(WorkspaceIndex.Freshness.Status.UNKNOWN);
    }
}
