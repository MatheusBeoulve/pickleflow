package io.pickleflow.editor.lsp;

import com.google.gson.GsonBuilder;
import io.pickleflow.editor.lsp.api.GlueSnapshot;
import io.pickleflow.editor.lsp.api.SourceLocation;
import io.pickleflow.editor.lsp.api.WorkspaceContext;
import io.pickleflow.gherkin.model.step.StepType;
import io.pickleflow.gherkin.model.tag.MetaTarget;
import io.pickleflow.gherkin.model.tag.TagType;
import io.pickleflow.gherkin.model.vocabulary.GherkinVocabulary;
import io.pickleflow.gherkin.model.vocabulary.Vocabularies;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class VocabularyJsonGlueProviderTest {

    @Test
    void loadsVocabularyJsonFromWorkspaceRoot(@TempDir Path root) throws IOException {
        GherkinVocabulary vocab = GherkinVocabulary.builder()
                .stepType(StepType.of("ts#login", StepType.Kind.WHEN, "the user signs in as {string}"))
                .docStringTypes(List.of("json"))
                .build();
        String json = new GsonBuilder().setPrettyPrinting().create().toJson(Vocabularies.write(vocab));
        Files.writeString(root.resolve("vocabulary.json"), json, StandardCharsets.UTF_8);

        VocabularyJsonGlueProvider provider = new VocabularyJsonGlueProvider();
        WorkspaceContext ctx = WorkspaceContext.of(List.of(root));
        assertThat(provider.supports(ctx)).isTrue();

        GlueSnapshot snapshot = provider.load(ctx);
        assertThat(snapshot.problems()).isEmpty();
        assertThat(snapshot.vocabulary().stepTypes())
                .extracting(StepType::id)
                .containsExactly("ts#login");
        assertThat(snapshot.vocabulary().docStringTypes()).containsExactly("json");
    }

    @Test
    void reportsInvalidJsonAsProblemWithoutThrowing(@TempDir Path root) throws IOException {
        Path hidden = Files.createDirectories(root.resolve(".pickleflow"));
        Files.writeString(hidden.resolve("vocabulary.json"), "{ not valid json", StandardCharsets.UTF_8);

        VocabularyJsonGlueProvider provider = new VocabularyJsonGlueProvider();
        WorkspaceContext ctx = WorkspaceContext.of(List.of(root));
        assertThat(provider.supports(ctx)).isTrue();

        GlueSnapshot snapshot = provider.load(ctx);
        assertThat(snapshot.problems()).isNotEmpty();
        assertThat(snapshot.vocabulary().stepTypes()).isEmpty();
    }

    @Test
    void supportsExplicitOptionPath(@TempDir Path root) throws IOException {
        Path custom = root.resolve("custom-vocab.json");
        GherkinVocabulary vocab = GherkinVocabulary.builder()
                .stepType(StepType.of("py#step", StepType.Kind.THEN, "it works"))
                .build();
        Files.writeString(custom, new GsonBuilder().create().toJson(Vocabularies.write(vocab)), StandardCharsets.UTF_8);

        VocabularyJsonGlueProvider provider = new VocabularyJsonGlueProvider();
        WorkspaceContext ctx = new WorkspaceContext(List.of(root), Map.of("vocabulary.json", "custom-vocab.json"));
        assertThat(provider.supports(ctx)).isTrue();
        assertThat(provider.load(ctx).vocabulary().stepTypes()).extracting(StepType::id).containsExactly("py#step");
    }

    @Test
    void readsOptionalStepAndTagLocationsFromVocabularyJson(@TempDir Path root) throws IOException {
        TagType tag = new TagType(
                "ts.Tag", "Smoke", List.of(), "", List.of(MetaTarget.SCENARIO), false, "", List.of());
        GherkinVocabulary vocab = GherkinVocabulary.builder()
                .tagType(tag)
                .stepType(StepType.of("ts#login", StepType.Kind.WHEN, "user logs in"))
                .build();
        Map<String, Object> raw = Vocabularies.write(vocab);
        raw.put("stepLocations", Map.of(
                "ts#login", Map.of("uri", root.resolve("steps.ts").toUri().toString(), "line", 12, "column", 3)));
        raw.put("tagLocations", Map.of(
                "ts.Tag", Map.of("uri", root.resolve("tags.ts").toUri().toString(), "line", 5)));
        Files.writeString(root.resolve("vocabulary.json"),
                new GsonBuilder().setPrettyPrinting().create().toJson(raw), StandardCharsets.UTF_8);

        VocabularyJsonGlueProvider provider = new VocabularyJsonGlueProvider();
        GlueSnapshot snapshot = provider.load(WorkspaceContext.of(List.of(root)));
        assertThat(snapshot.problems()).isEmpty();
        assertThat(snapshot.fingerprint()).isNotEmpty();
        assertThat(snapshot.stepLocations()).containsEntry(
                "ts#login", new SourceLocation(root.resolve("steps.ts").toUri(), 12, 3));
        assertThat(snapshot.tagLocations()).containsEntry(
                "ts.Tag", SourceLocation.of(root.resolve("tags.ts").toUri(), 5));
    }

    @Test
    void handlesMissingMultipleAndMalformedVocabularyJsonFiles(@TempDir Path root) throws IOException {
        VocabularyJsonGlueProvider provider = new VocabularyJsonGlueProvider();
        Path emptyDir = Files.createDirectories(root.resolve("empty"));
        assertThat(provider.supports(WorkspaceContext.of(List.of(emptyDir)))).isFalse();
        assertThat(provider.load(WorkspaceContext.of(List.of(emptyDir)))).isEqualTo(GlueSnapshot.EMPTY);
        assertThat(provider.supports(new WorkspaceContext(List.of(emptyDir), Map.of("vocabulary.json", "nope.json"))))
                .isFalse();

        // Multiple workspace roots merged together
        Path r1 = Files.createDirectories(root.resolve("r1"));
        Path r2 = Files.createDirectories(root.resolve("r2"));
        GherkinVocabulary v1 = GherkinVocabulary.builder()
                .stepType(StepType.of("s#1", StepType.Kind.GIVEN, "step one"))
                .build();
        GherkinVocabulary v2 = GherkinVocabulary.builder()
                .stepType(StepType.of("s#2", StepType.Kind.WHEN, "step two"))
                .build();
        Files.writeString(r1.resolve("vocabulary.json"),
                new GsonBuilder().create().toJson(Vocabularies.write(v1)), StandardCharsets.UTF_8);
        Files.writeString(r2.resolve("vocabulary.json"),
                new GsonBuilder().create().toJson(Vocabularies.write(v2)), StandardCharsets.UTF_8);

        GlueSnapshot merged = provider.load(WorkspaceContext.of(List.of(r1, r2)));
        assertThat(merged.vocabulary().stepTypes()).extracting(StepType::id).containsExactly("s#1", "s#2");
        assertThat(merged.fingerprint()).contains("|");

        // Malformed location entries report VocabularyProblems cleanly
        Path badDir = Files.createDirectories(root.resolve("bad"));
        Map<String, Object> badVocab = Vocabularies.write(v1);
        badVocab.put("stepLocations", "not-an-object");
        badVocab.put("tagLocations", Map.of(
                "badEntry", "str",
                "noUri", Map.of("line", 1),
                "noLine", Map.of("uri", "file:///A.ts"),
                "badCol", Map.of("uri", "file:///A.ts", "line", 1, "column", "two"),
                "badLine", Map.of("uri", "file:///A.ts", "line", 0)));
        Files.writeString(badDir.resolve("vocabulary.json"),
                new GsonBuilder().create().toJson(badVocab), StandardCharsets.UTF_8);

        GlueSnapshot badSnap = provider.load(WorkspaceContext.of(List.of(badDir)));
        assertThat(badSnap.problems()).hasSize(6);
        assertThat(badSnap.stepLocations()).isEmpty();
        assertThat(badSnap.tagLocations()).isEmpty();
    }

    @Test
    void dropsOrphanedLocationsForRejectedEntriesAndRejectsOversizedFiles(@TempDir Path root) throws IOException {
        Path orphanedDir = Files.createDirectories(root.resolve("orphaned"));
        TagType okTag = new TagType("ok.Tag", "OkTag", List.of(), "", List.of(MetaTarget.SCENARIO), false, "", List.of());
        GherkinVocabulary base = GherkinVocabulary.builder()
                .tagType(okTag)
                .stepType(StepType.of("ok#step", StepType.Kind.GIVEN, "valid step"))
                .stepType(StepType.of("bad#step", StepType.Kind.GIVEN, "uses {missingParam}"))
                .build();
        Map<String, Object> raw = Vocabularies.write(base);
        @SuppressWarnings("unchecked")
        List<Object> tags = new ArrayList<>((List<Object>) raw.get("tagTypes"));
        tags.add(Map.of("id", "", "name", "BadTag"));
        raw.put("tagTypes", tags);
        raw.put("stepLocations", Map.of(
                "bad#step", Map.of("uri", "file:///BadStep.ts", "line", 1),
                "unknown#step", Map.of("uri", "file:///Ghost.ts", "line", 2),
                "ok#step", Map.of("uri", "file:///OkStep.ts", "line", 3)));
        raw.put("tagLocations", Map.of(
                "", Map.of("uri", "file:///BadTag.ts", "line", 1),
                "unknown.Tag", Map.of("uri", "file:///GhostTag.ts", "line", 2),
                "ok.Tag", Map.of("uri", "file:///OkTag.ts", "line", 4)));
        Files.writeString(orphanedDir.resolve("vocabulary.json"),
                new GsonBuilder().create().toJson(raw), StandardCharsets.UTF_8);

        VocabularyJsonGlueProvider provider = new VocabularyJsonGlueProvider();
        GlueSnapshot snap = provider.load(WorkspaceContext.of(List.of(orphanedDir)));
        assertThat(snap.stepLocations()).containsOnlyKeys("ok#step");
        assertThat(snap.tagLocations()).containsOnlyKeys("ok.Tag");

        Path hugeDir = Files.createDirectories(root.resolve("huge"));
        Path hugeFile = hugeDir.resolve("vocabulary.json");
        try (RandomAccessFile raf = new RandomAccessFile(hugeFile.toFile(), "rw")) {
            raf.setLength(11L * 1024 * 1024);
        }
        GlueSnapshot hugeSnap = provider.load(WorkspaceContext.of(List.of(hugeDir)));
        assertThat(hugeSnap.problems()).anySatisfy(p -> assertThat(p.message()).contains("maximum size"));

        // Relative vocabulary.json option with empty workspace roots must not read relative to server CWD
        WorkspaceContext emptyRootsRel = new WorkspaceContext(List.of(), Map.of("vocabulary.json", "pom.xml"));
        assertThat(provider.supports(emptyRootsRel)).isFalse();
        assertThat(provider.load(emptyRootsRel)).isEqualTo(GlueSnapshot.EMPTY);
    }
}
