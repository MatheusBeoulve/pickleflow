package io.github.pickleflow.cli.mcp;

import io.github.pickleflow.cli.workspace.WorkspaceIndex;
import io.github.pickleflow.gherkin.model.step.StepType;
import io.github.pickleflow.gherkin.syntax.GherkinLanguage;
import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Map;

/** Reads the arguments of an MCP tool call, and the feature text and language they name. */
final class ToolArguments {

    private ToolArguments() {}

    /** The language {@code file} is read with: the steps and parameter types that apply to its directory. */
    static GherkinLanguage language(WorkspaceIndex index, WorkspaceIndex.Snapshot snapshot,
                                            @Nullable Path file) {
        return snapshot.language(file == null ? null : index.relativize(file));
    }

    static SourceInput readSourceInput(WorkspaceIndex index, Map<String, @Nullable Object> arguments)
            throws IOException {
        String pathText = optionalString(arguments, "path");
        Object rawContent = arguments.get("content");
        String content = rawContent instanceof String str ? str : null;
        if (rawContent != null && content == null) {
            throw new IllegalArgumentException("Argument 'content' must be a string");
        }
        Path resolved = pathText != null ? index.resolveWorkspacePath(pathText) : null;
        if (content != null) {
            return new SourceInput(resolved, content);
        }
        if (resolved == null) {
            throw new IllegalArgumentException("Provide either 'path' or 'content'");
        }
        if (!resolved.getFileName().toString().endsWith(".feature")) {
            throw new IllegalArgumentException("Not a .feature file: " + pathText);
        }
        if (!Files.isRegularFile(resolved)) {
            throw new IllegalArgumentException("File does not exist: " + pathText);
        }
        return new SourceInput(resolved, Files.readString(resolved, StandardCharsets.UTF_8));
    }

    static StepType.Kind parseStepKind(String raw) {
        try {
            return StepType.Kind.valueOf(raw.strip().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("Unknown step kind '" + raw + "'; expected GIVEN, WHEN, THEN, or ANY", e);
        }
    }

    static @Nullable String optionalString(Map<String, @Nullable Object> arguments, String key) {
        Object value = arguments.get(key);
        if (value == null) {
            return null;
        }
        if (!(value instanceof String text)) {
            throw new IllegalArgumentException("Argument '" + key + "' must be a string");
        }
        String trimmed = text.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    static boolean optionalBoolean(Map<String, @Nullable Object> arguments, String key) {
        Object value = arguments.get(key);
        if (value == null) {
            return false;
        }
        if (!(value instanceof Boolean flag)) {
            throw new IllegalArgumentException("Argument '" + key + "' must be a boolean");
        }
        return flag;
    }

    static boolean matchesAny(String query, String... candidates) {
        for (String candidate : candidates) {
            if (containsIgnoreCase(candidate, query)) {
                return true;
            }
        }
        return false;
    }

    static boolean containsIgnoreCase(String text, String query) {
        return text.toLowerCase(Locale.ROOT).contains(query.toLowerCase(Locale.ROOT));
    }

    record SourceInput(@Nullable Path path, String text) {}
}
