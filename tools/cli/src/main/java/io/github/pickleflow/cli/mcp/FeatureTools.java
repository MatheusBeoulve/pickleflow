package io.github.pickleflow.cli.mcp;

import io.github.pickleflow.cli.workspace.WorkspaceIndex;
import io.github.pickleflow.gherkin.syntax.Diagnostic;
import io.github.pickleflow.gherkin.syntax.DocumentOutline;
import io.github.pickleflow.gherkin.syntax.GherkinLanguage;
import io.github.pickleflow.gherkin.syntax.Problem;
import io.github.pickleflow.gherkin.syntax.QuickFixes;
import io.github.pickleflow.gherkin.syntax.StepSnippets;
import io.github.pickleflow.gherkin.syntax.SyntaxTree;
import io.github.pickleflow.gherkin.syntax.TagRenames;
import io.github.pickleflow.gherkin.syntax.TextEdit;
import io.github.pickleflow.gherkin.interchange.InterchangeDiagnostics;
import io.github.pickleflow.interchange.diagnostic.DiagnosticReports;
import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

import static io.github.pickleflow.cli.mcp.ToolArguments.SourceInput;
import static io.github.pickleflow.cli.mcp.ToolArguments.language;
import static io.github.pickleflow.cli.mcp.ToolArguments.optionalBoolean;
import static io.github.pickleflow.cli.mcp.ToolArguments.optionalString;
import static io.github.pickleflow.cli.mcp.ToolArguments.readSourceInput;

/**
 * The tools that read or change a feature file, or each one in the workspace: validate, format, outline, and rename a
 * tag.
 */
final class FeatureTools {

    private FeatureTools() {}

    static Map<String, Object> validateFeature(WorkspaceIndex index, WorkspaceIndex.Snapshot snapshot,
                                                         Map<String, @Nullable Object> arguments) throws IOException {
        if (optionalString(arguments, "path") == null && arguments.get("content") == null) {
            return validateWorkspaceFeatures(index, snapshot);
        }
        SourceInput input = readSourceInput(index, arguments);
        return validateSingle(index, snapshot, input.path(), input.text(), true);
    }

    private static Map<String, Object> validateWorkspaceFeatures(WorkspaceIndex index,
                                                                   WorkspaceIndex.Snapshot snapshot)
            throws IOException {
        List<Path> files = index.discoverFeatureFiles((List<String>) null);
        int totalErrors = 0;
        int totalWarnings = 0;
        List<Map<String, Object>> validatedFiles = new ArrayList<>(files.size());
        for (Path file : files) {
            String text = Files.readString(file, StandardCharsets.UTF_8);
            Map<String, Object> report = validateSingle(index, snapshot, file, text, false);
            totalErrors += ((Number) Objects.requireNonNull(report.get("errorCount"))).intValue();
            totalWarnings += ((Number) Objects.requireNonNull(report.get("warningCount"))).intValue();
            validatedFiles.add(report);
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("valid", totalErrors == 0);
        result.put("fileCount", files.size());
        result.put("errorCount", totalErrors);
        result.put("warningCount", totalWarnings);
        result.put("files", validatedFiles);
        return result;
    }

    private static Map<String, Object> validateSingle(WorkspaceIndex index,
                                                      WorkspaceIndex.Snapshot snapshot,
                                                      @Nullable Path path,
                                                      String text,
                                                      boolean includeSuggestions) {
        GherkinLanguage language = language(index, snapshot, path);
        SyntaxTree tree = language.parse(text);
        List<Diagnostic> diagnostics = language.diagnostics(tree);

        int errorCount = 0;
        int warningCount = 0;
        List<Map<String, Object>> items = new ArrayList<>(diagnostics.size());
        List<Map<String, Object>> snippets = new ArrayList<>();
        Set<Integer> snippetLines = new LinkedHashSet<>();

        for (Diagnostic diagnostic : diagnostics) {
            if (diagnostic.severity() == Diagnostic.Severity.ERROR) {
                errorCount++;
            } else {
                warningCount++;
            }
            int line = tree.line(diagnostic.offset());
            items.add(DiagnosticReports.write(InterchangeDiagnostics.of(diagnostic, tree,
                    path == null ? null : InterchangeDiagnostics.uri(index.relativize(path)),
                    snapshot.vocabulary())));

            // only a step no definition takes needs a new one: an ambiguous or filtered-out step has too many, or
            // ones narrowed away, and is fixed in them or in the tags
            if (includeSuggestions && (diagnostic.problem() == Problem.STEP_UNIMPLEMENTED
                    || diagnostic.problem() == Problem.STEP_ARGUMENT_INVALID)) {
                Optional<StepSnippets.Skeleton> skeleton = language.stepSnippetAt(tree, diagnostic.offset());
                if (skeleton.isPresent() && snippetLines.add(line)) {
                    snippets.add(serializeSkeleton(line, skeleton.get()));
                }
            }
        }

        Map<String, Object> result = new LinkedHashMap<>();
        if (path != null) {
            result.put("path", index.relativize(path));
        }
        result.put("valid", errorCount == 0);
        result.put("errorCount", errorCount);
        result.put("warningCount", warningCount);
        result.put("diagnostics", items);
        if (includeSuggestions) {
            result.put("quickFixes", serializeQuickFixes(tree, language.quickFixes(tree)));
            result.put("stepSnippets", snippets);
        }
        return result;
    }

    static List<Map<String, Object>> serializeQuickFixes(SyntaxTree tree, List<QuickFixes.Fix> fixes) {
        List<Map<String, Object>> serialized = new ArrayList<>(fixes.size());
        for (QuickFixes.Fix fix : fixes) {
            Map<String, Object> entry = new LinkedHashMap<>();
            entry.put("kind", fix.kind().name());
            entry.put("title", fix.title());
            entry.put("preferred", fix.preferred());
            entry.put("edits", serializeEdits(tree, fix.edits()));
            serialized.add(entry);
        }
        return serialized;
    }

    static Map<String, Object> serializeSkeleton(int line, StepSnippets.Skeleton skeleton) {
        List<Map<String, Object>> params = new ArrayList<>(skeleton.parameters().size());
        for (StepSnippets.Parameter parameter : skeleton.parameters()) {
            Map<String, Object> param = new LinkedHashMap<>();
            param.put("name", parameter.name());
            param.put("kind", parameter.kind().name());
            params.add(param);
        }
        Map<String, Object> entry = new LinkedHashMap<>();
        entry.put("line", line);
        entry.put("kind", skeleton.kind().name());
        entry.put("pattern", skeleton.pattern());
        entry.put("words", skeleton.words());
        entry.put("parameters", params);
        return entry;
    }

    static Map<String, Object> formatFeature(WorkspaceIndex index, WorkspaceIndex.Snapshot snapshot,
                                                       Map<String, @Nullable Object> arguments) throws IOException {
        SourceInput input = readSourceInput(index, arguments);
        boolean write = optionalBoolean(arguments, "write");
        Path target = null;
        if (write) {
            target = input.path();
            if (target == null) {
                throw new IllegalArgumentException("write=true requires 'path'");
            }
            if (!target.getFileName().toString().endsWith(".feature")) {
                throw new IllegalArgumentException("write=true only accepts a .feature file: " + target);
            }
        }
        GherkinLanguage language = language(index, snapshot, input.path());
        SyntaxTree tree = language.parse(input.text());
        String formatted = language.format(tree);
        boolean changed = !formatted.equals(input.text());
        boolean written = false;
        if (target != null) {
            if (changed) {
                Files.writeString(target, formatted, StandardCharsets.UTF_8);
            }
            written = true;
        }
        Map<String, Object> result = new LinkedHashMap<>();
        if (input.path() != null) {
            result.put("path", index.relativize(input.path()));
        }
        result.put("changed", changed);
        result.put("written", written);
        result.put("text", formatted);
        return result;
    }

    static Map<String, Object> featureOutline(WorkspaceIndex index,
                                                      WorkspaceIndex.Snapshot snapshot,
                                                      Map<String, @Nullable Object> arguments) throws IOException {
        SourceInput input = readSourceInput(index, arguments);
        SyntaxTree tree = language(index, snapshot, input.path()).parse(input.text());
        List<DocumentOutline.Symbol> symbols = DocumentOutline.symbols(tree);
        Map<String, Object> result = new LinkedHashMap<>();
        if (input.path() != null) {
            result.put("path", index.relativize(input.path()));
        }
        result.put("symbols", serializeSymbols(tree, symbols));
        return result;
    }

    private static List<Map<String, Object>> serializeSymbols(SyntaxTree tree, List<DocumentOutline.Symbol> symbols) {
        List<Map<String, Object>> serialized = new ArrayList<>(symbols.size());
        int maxOffset = tree.text().length();
        for (DocumentOutline.Symbol symbol : symbols) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("kind", symbol.kind().name());
            item.put("keyword", symbol.keyword());
            item.put("name", symbol.name());
            item.put("line", tree.line(Math.min(symbol.offset(), maxOffset)));
            item.put("endLine", tree.line(Math.min(symbol.end(), maxOffset)));
            item.put("children", serializeSymbols(tree, symbol.children()));
            serialized.add(item);
        }
        return serialized;
    }

    static Map<String, Object> renameTag(WorkspaceIndex index,
                                                 WorkspaceIndex.Snapshot snapshot,
                                                 Map<String, @Nullable Object> arguments) throws IOException {
        String oldName = optionalString(arguments, "oldName");
        if (oldName == null) {
            throw new IllegalArgumentException("Missing required argument: oldName");
        }
        String newName = optionalString(arguments, "newName");
        String oldAttribute = optionalString(arguments, "oldAttribute");
        String newAttribute = optionalString(arguments, "newAttribute");
        if ((oldAttribute == null) != (newAttribute == null)) {
            throw new IllegalArgumentException("Provide both 'oldAttribute' and 'newAttribute', or neither");
        }
        boolean renameAttr = oldAttribute != null;
        if (!renameAttr && newName == null) {
            throw new IllegalArgumentException("Missing required argument: newName");
        }
        String scopePath = optionalString(arguments, "path");
        boolean write = optionalBoolean(arguments, "write");

        List<Path> files = index.discoverFeatureFiles(scopePath);
        List<Map<String, Object>> changes = new ArrayList<>();
        int totalEdits = 0;

        for (Path file : files) {
            String text = Files.readString(file, StandardCharsets.UTF_8);
            SyntaxTree tree = language(index, snapshot, file).parse(text);
            List<TextEdit> edits = renameAttr
                    ? TagRenames.renameAttribute(tree, oldName, Objects.requireNonNull(oldAttribute),
                            Objects.requireNonNull(newAttribute))
                    : TagRenames.renameTag(tree, oldName, Objects.requireNonNull(newName));
            if (edits.isEmpty()) {
                continue;
            }
            totalEdits += edits.size();
            if (write) {
                String updated = TextEdit.apply(text, edits);
                Files.writeString(file, updated, StandardCharsets.UTF_8);
            }
            Map<String, Object> change = new LinkedHashMap<>();
            change.put("file", index.relativize(file));
            change.put("editCount", edits.size());
            change.put("edits", serializeEdits(tree, edits));
            changes.add(change);
        }

        if (write && !changes.isEmpty()) {
            index.markDirty();
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("filesChanged", changes.size());
        result.put("editCount", totalEdits);
        result.put("written", write && !changes.isEmpty());
        result.put("changes", changes);
        return result;
    }

    private static List<Map<String, Object>> serializeEdits(SyntaxTree tree, List<TextEdit> edits) {
        List<Map<String, Object>> items = new ArrayList<>(edits.size());
        int maxOffset = tree.text().length();
        for (TextEdit edit : edits) {
            int clamped = Math.min(edit.offset(), maxOffset);
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("line", tree.line(clamped));
            item.put("column", tree.column(clamped));
            item.put("offset", edit.offset());
            item.put("end", edit.end());
            item.put("replacement", edit.replacement());
            items.add(item);
        }
        return items;
    }
}
