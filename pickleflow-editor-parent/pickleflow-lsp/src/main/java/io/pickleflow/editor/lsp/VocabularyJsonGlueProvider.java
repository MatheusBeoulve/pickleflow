package io.pickleflow.editor.lsp;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import com.google.gson.JsonSyntaxException;
import io.pickleflow.editor.lsp.api.GlueProvider;
import io.pickleflow.editor.lsp.api.GlueSnapshot;
import io.pickleflow.editor.lsp.api.SourceLocation;
import io.pickleflow.editor.lsp.api.WorkspaceContext;
import io.pickleflow.gherkin.model.step.StepType;
import io.pickleflow.gherkin.model.tag.TagType;
import io.pickleflow.gherkin.model.vocabulary.GherkinVocabulary;
import io.pickleflow.gherkin.model.vocabulary.Vocabularies;
import io.pickleflow.gherkin.model.vocabulary.VocabularyProblem;
import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Built-in {@link GlueProvider} reading exported {@code vocabulary.json} files via {@link Vocabularies}, so non-JVM
 * projects or build tools can feed steps, parameter types, tags, and optional source locations into the language
 * server with zero Java code.
 */
final class VocabularyJsonGlueProvider implements GlueProvider {

    static final String OPTION_PATH = "vocabulary.json";
    private static final long MAX_FILE_BYTES = 10L * 1024 * 1024;
    private static final List<String> CANDIDATES = List.of("vocabulary.json", ".pickleflow/vocabulary.json");

    @Override
    public String id() {
        return "vocabulary-json";
    }

    @Override
    public int priority() {
        return 200;
    }

    @Override
    public Set<String> watchPatterns() {
        return Set.of("**/vocabulary.json");
    }

    @Override
    public boolean supports(WorkspaceContext context) {
        return !findFiles(context).isEmpty();
    }

    @Override
    public GlueSnapshot load(WorkspaceContext context) {
        List<Path> files = findFiles(context);
        if (files.isEmpty()) {
            return GlueSnapshot.EMPTY;
        }
        List<GherkinVocabulary> vocabularies = new ArrayList<>();
        List<VocabularyProblem> problems = new ArrayList<>();
        Map<String, SourceLocation> stepLocations = new LinkedHashMap<>();
        Map<String, SourceLocation> tagLocations = new LinkedHashMap<>();
        StringBuilder fingerprint = new StringBuilder();

        for (Path file : files) {
            try {
                long size = Files.size(file);
                if (!fingerprint.isEmpty()) {
                    fingerprint.append('|');
                }
                fingerprint.append(file.toAbsolutePath().normalize())
                        .append(':')
                        .append(Files.getLastModifiedTime(file).toMillis())
                        .append(':')
                        .append(size);
                if (size > MAX_FILE_BYTES) {
                    problems.add(new VocabularyProblem(VocabularyProblem.Code.INVALID, file.toString(),
                            "Vocabulary file exceeds maximum size of " + MAX_FILE_BYTES + " bytes"));
                    continue;
                }
                String json = Files.readString(file, StandardCharsets.UTF_8);
                JsonElement root = JsonParser.parseString(json);
                Vocabularies.Reading reading = Vocabularies.read(toPlain(root));
                vocabularies.add(reading.vocabulary());
                problems.addAll(reading.problems());
                if (root.isJsonObject()) {
                    JsonObject obj = root.getAsJsonObject();
                    readLocations(obj.get("stepLocations"), "stepLocations", stepLocations, problems);
                    readLocations(obj.get("tagLocations"), "tagLocations", tagLocations, problems);
                }
            } catch (IOException | JsonSyntaxException e) {
                problems.add(new VocabularyProblem(VocabularyProblem.Code.INVALID, file.toString(),
                        String.valueOf(e.getMessage())));
            }
        }
        GherkinVocabulary resultVocab;
        List<VocabularyProblem> resultProblems;
        if (vocabularies.isEmpty()) {
            resultVocab = GherkinVocabulary.standard();
            resultProblems = problems;
        } else if (vocabularies.size() == 1) {
            resultVocab = vocabularies.get(0);
            resultProblems = problems;
        } else {
            WorkspaceVocabulary.Merged merged = WorkspaceVocabulary.mergeVocabularies(
                    vocabularies, problems, Map.of());
            resultVocab = merged.vocabulary();
            resultProblems = merged.problems();
        }
        retainKnownLocations(resultVocab, stepLocations, tagLocations);
        return new GlueSnapshot(resultVocab, stepLocations, tagLocations, resultProblems, fingerprint.toString());
    }

    private static void retainKnownLocations(GherkinVocabulary vocabulary,
                                             Map<String, SourceLocation> stepLocations,
                                             Map<String, SourceLocation> tagLocations) {
        if (!stepLocations.isEmpty()) {
            Set<String> stepIds = new HashSet<>();
            for (StepType step : vocabulary.stepTypes()) {
                stepIds.add(step.id());
            }
            stepLocations.keySet().retainAll(stepIds);
        }
        if (!tagLocations.isEmpty()) {
            Set<String> tagIds = new HashSet<>();
            for (TagType tag : vocabulary.tagTypes()) {
                tagIds.add(tag.id());
            }
            tagLocations.keySet().retainAll(tagIds);
        }
    }

    private static void readLocations(@Nullable JsonElement raw,
                                      String section,
                                      Map<String, SourceLocation> target,
                                      List<VocabularyProblem> problems) {
        if (raw == null || raw.isJsonNull()) {
            return;
        }
        if (!raw.isJsonObject()) {
            problems.add(new VocabularyProblem(VocabularyProblem.Code.WRONG_TYPE, section,
                    section + " must be a JSON object"));
            return;
        }
        for (Map.Entry<String, JsonElement> entry : raw.getAsJsonObject().entrySet()) {
            String id = entry.getKey();
            String path = section + "[" + id + "]";
            if (!entry.getValue().isJsonObject()) {
                problems.add(new VocabularyProblem(VocabularyProblem.Code.WRONG_TYPE, path,
                        "Location entry must be a JSON object"));
                continue;
            }
            JsonObject locObj = entry.getValue().getAsJsonObject();
            JsonElement uriEl = locObj.get("uri");
            JsonElement lineEl = locObj.get("line");
            if (uriEl == null || !uriEl.isJsonPrimitive() || !uriEl.getAsJsonPrimitive().isString()) {
                problems.add(new VocabularyProblem(VocabularyProblem.Code.MISSING, path + ".uri",
                        "Missing string uri"));
                continue;
            }
            if (lineEl == null || !lineEl.isJsonPrimitive() || !lineEl.getAsJsonPrimitive().isNumber()) {
                problems.add(new VocabularyProblem(VocabularyProblem.Code.MISSING, path + ".line",
                        "Missing numeric line"));
                continue;
            }
            try {
                URI uri = URI.create(uriEl.getAsString());
                int line = lineEl.getAsInt();
                int column = 1;
                JsonElement colEl = locObj.get("column");
                if (colEl != null && !colEl.isJsonNull()) {
                    if (!colEl.isJsonPrimitive() || !colEl.getAsJsonPrimitive().isNumber()) {
                        problems.add(new VocabularyProblem(VocabularyProblem.Code.WRONG_TYPE, path + ".column",
                                "Column must be a number"));
                        continue;
                    }
                    column = colEl.getAsInt();
                }
                target.putIfAbsent(id, new SourceLocation(uri, line, column));
            } catch (IllegalArgumentException e) {
                problems.add(new VocabularyProblem(VocabularyProblem.Code.INVALID, path,
                        Objects.requireNonNullElse(e.getMessage(), "Invalid location")));
            }
        }
    }

    private static List<Path> findFiles(WorkspaceContext context) {
        List<Path> found = new ArrayList<>();
        String configured = context.options().get(OPTION_PATH);
        if (configured != null && !configured.isBlank()) {
            Path path = Path.of(configured);
            if (!path.isAbsolute()) {
                if (context.roots().isEmpty()) {
                    return found;
                }
                path = context.roots().get(0).resolve(path);
            }
            if (Files.isRegularFile(path)) {
                found.add(path);
            }
            return found;
        }
        for (Path root : context.roots()) {
            for (String candidate : CANDIDATES) {
                Path file = root.resolve(candidate);
                if (Files.isRegularFile(file)) {
                    found.add(file);
                    break;
                }
            }
        }
        return found;
    }

    private static @Nullable Object toPlain(JsonElement element) {
        if (element.isJsonNull()) {
            return null;
        }
        if (element.isJsonObject()) {
            JsonObject obj = element.getAsJsonObject();
            Map<String, @Nullable Object> map = new LinkedHashMap<>();
            for (Map.Entry<String, JsonElement> entry : obj.entrySet()) {
                map.put(entry.getKey(), toPlain(entry.getValue()));
            }
            return map;
        }
        if (element.isJsonArray()) {
            JsonArray arr = element.getAsJsonArray();
            List<@Nullable Object> list = new ArrayList<>(arr.size());
            for (JsonElement item : arr) {
                list.add(toPlain(item));
            }
            return list;
        }
        if (element.isJsonPrimitive()) {
            JsonPrimitive prim = element.getAsJsonPrimitive();
            if (prim.isBoolean()) {
                return prim.getAsBoolean();
            }
            if (prim.isNumber()) {
                return prim.getAsNumber();
            }
            return prim.getAsString();
        }
        return null;
    }
}
