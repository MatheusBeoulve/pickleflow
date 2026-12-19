package io.pickleflow.gherkin.wasm;

import io.pickleflow.gherkin.model.ValueSpan;
import io.pickleflow.gherkin.model.ValueSyntax;
import io.pickleflow.gherkin.model.vocabulary.VocabularyProblem;
import io.pickleflow.gherkin.syntax.Completions;
import io.pickleflow.gherkin.syntax.Diagnostic;
import io.pickleflow.gherkin.syntax.DocStringInjection;
import io.pickleflow.gherkin.syntax.DocumentOutline;
import io.pickleflow.gherkin.syntax.Highlights;
import io.pickleflow.gherkin.syntax.Hovers;
import io.pickleflow.gherkin.syntax.InlayHints;
import io.pickleflow.gherkin.syntax.OutlineParameter;
import io.pickleflow.gherkin.syntax.ProseRanges;
import io.pickleflow.gherkin.syntax.QueryAnalysis;
import io.pickleflow.gherkin.syntax.QuickFixes;
import io.pickleflow.gherkin.syntax.ScenarioOutlines;
import io.pickleflow.gherkin.syntax.StepExpressionAnalysis;
import io.pickleflow.gherkin.syntax.StepSnippets;
import io.pickleflow.gherkin.syntax.SyntaxNode;
import io.pickleflow.gherkin.syntax.SyntaxTree;
import io.pickleflow.gherkin.syntax.TableEdits;
import io.pickleflow.gherkin.syntax.TextEdit;
import io.pickleflow.gherkin.syntax.tag.TagContext;
import org.jspecify.annotations.Nullable;

import java.util.List;
import java.util.Map;

/**
 * Turns {@code pickleflow-gherkin-syntax} trees and editor analyses into the {@link Plain} values the JavaScript API
 * returns, in the shapes {@code pickleflow-gherkin.d.ts} declares.
 */
final class SyntaxMapper {

    private SyntaxMapper() {}

    static List<@Nullable Object> vocabularyProblems(List<VocabularyProblem> problems) {
        return Plain.array(problems, problem -> {
            Map<String, @Nullable Object> entry = Plain.object();
            entry.put("code", problem.code().name());
            entry.put("path", problem.path());
            entry.put("message", problem.message());
            return entry;
        });
    }

    static List<@Nullable Object> diagnostics(SyntaxTree tree, List<Diagnostic> diagnostics) {
        return Plain.array(diagnostics, diagnostic -> diagnostic(tree, diagnostic));
    }

    private static Map<String, @Nullable Object> diagnostic(SyntaxTree tree, Diagnostic diagnostic) {
        Map<String, @Nullable Object> item = Plain.object();
        item.put("code", diagnostic.problem().name());
        item.put("group", diagnostic.problem().group().name());
        item.put("severity", diagnostic.severity().name());
        item.put("message", diagnostic.message());
        putSpan(tree, item, diagnostic.offset(), diagnostic.end());
        // a list argument is an array, as in the interchange format, never a packed text
        Map<String, @Nullable Object> arguments = Plain.object();
        arguments.putAll(diagnostic.arguments());
        diagnostic.lists().forEach((name, items) -> arguments.put(name, Plain.array(items, text -> text)));
        item.put("arguments", arguments);
        item.put("related", Plain.array(diagnostic.related(), range -> {
            Map<String, @Nullable Object> related = Plain.object();
            putSpan(tree, related, range.offset(), range.end());
            return related;
        }));
        return item;
    }

    static List<@Nullable Object> highlights(List<Highlights.Highlight> highlights) {
        return Plain.array(highlights, highlight -> range(highlight.kind().name(), highlight.offset(),
                highlight.end()));
    }

    static Map<String, @Nullable Object> outline(SyntaxTree tree) {
        Map<String, @Nullable Object> result = Plain.object();
        result.put("symbols", symbols(tree, DocumentOutline.symbols(tree)));
        result.put("folds", Plain.array(DocumentOutline.folds(tree), fold -> {
            Map<String, @Nullable Object> item = range(fold.kind().name(), fold.offset(), fold.end());
            item.put("startLine", tree.line(clamp(fold.offset(), tree)));
            item.put("endLine", tree.line(clamp(fold.end(), tree)));
            return item;
        }));
        result.put("runTargets", runTargets(DocumentOutline.runTargets(tree)));
        return result;
    }

    static List<@Nullable Object> runTargets(List<DocumentOutline.RunTarget> targets) {
        return Plain.array(targets, target -> {
            Map<String, @Nullable Object> item = Plain.object();
            item.put("kind", target.kind().name());
            item.put("name", target.name());
            item.put("line", target.line());
            item.put("offset", target.offset());
            item.put("end", target.end());
            return item;
        });
    }

    private static List<@Nullable Object> symbols(SyntaxTree tree, List<DocumentOutline.Symbol> symbols) {
        return Plain.array(symbols, symbol -> {
            Map<String, @Nullable Object> item = Plain.object();
            item.put("kind", symbol.kind().name());
            item.put("keyword", symbol.keyword());
            item.put("name", symbol.name());
            putSpan(tree, item, symbol.offset(), symbol.end());
            item.put("nameOffset", symbol.nameOffset());
            item.put("nameEnd", symbol.nameEnd());
            item.put("children", symbols(tree, symbol.children()));
            return item;
        });
    }

    static List<@Nullable Object> docStrings(List<DocStringInjection> injections) {
        return Plain.array(injections, injection -> {
            Map<String, @Nullable Object> item = Plain.object();
            item.put("fence", injection.fence());
            item.put("contentType", injection.contentType());
            item.put("content", injection.content());
            item.put("offset", injection.node().offset());
            item.put("end", injection.node().end());
            item.put("ranges", Plain.array(injection.ranges(), range -> {
                Map<String, @Nullable Object> entry = Plain.object();
                entry.put("offset", range.offset());
                entry.put("end", range.end());
                entry.put("contentOffset", range.contentOffset());
                return entry;
            }));
            return item;
        });
    }

    static List<@Nullable Object> values(List<ValueSpan> spans, ValueSyntax syntax) {
        return Plain.array(spans, span -> {
            Map<String, @Nullable Object> item = Plain.object();
            item.put("kind", span.kind().name());
            item.put("key", span.key(syntax));
            item.put("body", span.body());
            item.put("offset", span.start());
            item.put("end", span.end());
            item.put("closed", span.closed());
            return item;
        });
    }

    static List<@Nullable Object> parameters(List<OutlineParameter> parameters) {
        return Plain.array(parameters, parameter -> named(parameter.name(), parameter.offset(), parameter.end()));
    }

    static Map<String, @Nullable Object> tagContext(TagContext context) {
        Map<String, @Nullable Object> item = Plain.object();
        item.put("name", context.name());
        item.put("place", context.place().name());
        item.put("attribute", context.attribute());
        item.put("prefix", context.prefix());
        item.put("given", List.copyOf(context.given()));
        item.put("offset", context.tag().offset());
        item.put("end", context.tag().end());
        return item;
    }

    static Map<String, @Nullable Object> outlineContext(SyntaxTree tree, SyntaxNode outline) {
        Map<String, @Nullable Object> item = Plain.object();
        item.put("offset", outline.offset());
        item.put("end", outline.end());
        item.put("parameters", parameters(ScenarioOutlines.parameters(tree, outline)));
        item.put("columns", Plain.array(ScenarioOutlines.columns(tree, outline),
                column -> named(column.name(), column.offset(), column.end())));
        return item;
    }

    static List<@Nullable Object> completions(List<Completions.Item> items) {
        return Plain.array(items, entry -> {
            Map<String, @Nullable Object> item = Plain.object();
            item.put("kind", entry.kind().name());
            item.put("label", entry.label());
            item.put("insertText", entry.insertText());
            item.put("detail", entry.detail());
            item.put("documentation", entry.documentation());
            item.put("deprecated", entry.deprecated());
            item.put("offset", entry.offset());
            item.put("end", entry.end());
            item.put("tabStops", Plain.array(entry.tabStops(), stop -> {
                Map<String, @Nullable Object> tabStop = Plain.object();
                tabStop.put("offset", stop.offset());
                tabStop.put("end", stop.end());
                tabStop.put("name", stop.name());
                tabStop.put("choices", stop.choices());
                return tabStop;
            }));
            item.put("tail", entry.tail());
            return item;
        });
    }

    static Map<String, @Nullable Object> hover(SyntaxTree tree, Hovers.Hover hover) {
        Map<String, @Nullable Object> item = Plain.object();
        item.put("kind", hover.kind().name());
        item.put("title", hover.title());
        item.put("signature", hover.signature());
        item.put("description", hover.description());
        item.put("deprecatedReason", hover.deprecatedReason());
        item.put("deprecated", hover.deprecated());
        item.put("markdown", hover.markdown());
        putSpan(tree, item, hover.offset(), hover.end());
        return item;
    }

    static List<@Nullable Object> quickFixes(SyntaxTree tree, List<QuickFixes.Fix> fixes) {
        return Plain.array(fixes, fix -> {
            Map<String, @Nullable Object> item = Plain.object();
            item.put("kind", fix.kind().name());
            item.put("title", fix.title());
            item.put("arguments", fix.arguments());
            item.put("preferred", fix.preferred());
            item.put("diagnostic", diagnostic(tree, fix.diagnostic()));
            item.put("edits", textEdits(fix.edits()));
            return item;
        });
    }

    static List<@Nullable Object> inlayHints(SyntaxTree tree, List<InlayHints.Hint> hints) {
        return Plain.array(hints, hint -> {
            Map<String, @Nullable Object> item = Plain.object();
            int position = clamp(hint.offset(), tree);
            item.put("kind", hint.kind().name());
            item.put("offset", hint.offset());
            item.put("line", tree.line(position));
            item.put("column", tree.column(position));
            item.put("label", hint.label());
            item.put("tooltip", hint.tooltip());
            return item;
        });
    }

    static List<@Nullable Object> proseRanges(SyntaxTree tree, List<ProseRanges.Range> ranges) {
        return Plain.array(ranges, range -> {
            Map<String, @Nullable Object> item = Plain.object();
            putSpan(tree, item, range.offset(), range.end());
            return item;
        });
    }

    static Map<String, @Nullable Object> placeholderReferences(SyntaxTree tree,
                                                               ScenarioOutlines.PlaceholderReferences references) {
        Map<String, @Nullable Object> item = Plain.object();
        item.put("name", references.name());
        item.put("declarations", Plain.array(references.declarations(), column -> {
            Map<String, @Nullable Object> entry = Plain.object();
            entry.put("name", column.name());
            putSpan(tree, entry, column.offset(), column.end());
            return entry;
        }));
        item.put("usages", Plain.array(references.usages(), parameter -> {
            Map<String, @Nullable Object> entry = Plain.object();
            entry.put("name", parameter.name());
            putSpan(tree, entry, parameter.offset(), parameter.end());
            return entry;
        }));
        return item;
    }

    static Map<String, @Nullable Object> stepSkeleton(StepSnippets.Skeleton skeleton) {
        Map<String, @Nullable Object> item = Plain.object();
        item.put("kind", skeleton.kind().name());
        item.put("pattern", skeleton.pattern());
        item.put("words", Plain.array(skeleton.words(), word -> word));
        item.put("parameters", Plain.array(skeleton.parameters(), parameter -> {
            Map<String, @Nullable Object> entry = Plain.object();
            entry.put("name", parameter.name());
            entry.put("kind", parameter.kind().name());
            return entry;
        }));
        return item;
    }

    static Map<String, @Nullable Object> cellPosition(SyntaxTree tree, TableEdits.CellPosition cell) {
        Map<String, @Nullable Object> item = Plain.object();
        item.put("row", cell.row());
        item.put("column", cell.column());
        item.put("offset", cell.offset());
        item.put("end", cell.end());
        item.put("line", tree.line(clamp(cell.offset(), tree)));
        return item;
    }

    static Map<String, @Nullable Object> textEdit(TextEdit edit) {
        Map<String, @Nullable Object> item = Plain.object();
        item.put("offset", edit.offset());
        item.put("end", edit.end());
        item.put("replacement", edit.replacement());
        return item;
    }

    static List<@Nullable Object> textEdits(List<TextEdit> edits) {
        return Plain.array(edits, SyntaxMapper::textEdit);
    }

    static Map<String, @Nullable Object> stepExpressionAnalysis(List<StepExpressionAnalysis.Highlight> highlights,
                                                                List<StepExpressionAnalysis.Issue> issues) {
        Map<String, @Nullable Object> out = Plain.object();
        out.put("highlights", Plain.array(highlights, highlight -> range(highlight.kind().name(),
                highlight.offset(), highlight.end())));
        out.put("issues", Plain.array(issues, issue -> issue(issue.severity().name(), issue.code(),
                issue.message(), issue.offset(), issue.end())));
        return out;
    }

    static List<@Nullable Object> stepExpressionCompletions(List<StepExpressionAnalysis.Completion> items) {
        return Plain.array(items, item -> completion(item.label(), item.insertText(), item.detail(),
                item.documentation(), item.offset(), item.end()));
    }

    static Map<String, @Nullable Object> queryAnalysis(List<QueryAnalysis.Highlight> highlights,
                                                       List<QueryAnalysis.Issue> issues) {
        Map<String, @Nullable Object> out = Plain.object();
        out.put("highlights", Plain.array(highlights, highlight -> range(highlight.kind().name(),
                highlight.offset(), highlight.end())));
        out.put("issues", Plain.array(issues, issue -> issue(issue.severity().name(), issue.code(),
                issue.message(), issue.offset(), issue.end())));
        return out;
    }

    static List<@Nullable Object> queryCompletions(List<QueryAnalysis.Completion> items) {
        return Plain.array(items, item -> completion(item.label(), item.insertText(), item.detail(),
                item.documentation(), item.offset(), item.end()));
    }

    private static Map<String, @Nullable Object> range(String kind, int offset, int end) {
        Map<String, @Nullable Object> item = Plain.object();
        item.put("kind", kind);
        item.put("offset", offset);
        item.put("end", end);
        return item;
    }

    private static Map<String, @Nullable Object> named(String name, int offset, int end) {
        Map<String, @Nullable Object> item = Plain.object();
        item.put("name", name);
        item.put("offset", offset);
        item.put("end", end);
        return item;
    }

    private static Map<String, @Nullable Object> issue(String severity, String code, String message, int offset,
                                                       int end) {
        Map<String, @Nullable Object> item = Plain.object();
        item.put("severity", severity);
        item.put("code", code);
        item.put("message", message);
        item.put("offset", offset);
        item.put("end", end);
        return item;
    }

    private static Map<String, @Nullable Object> completion(String label, String insertText, String detail,
                                                            String documentation, int offset, int end) {
        Map<String, @Nullable Object> item = Plain.object();
        item.put("label", label);
        item.put("insertText", insertText);
        item.put("detail", detail);
        item.put("documentation", documentation);
        item.put("offset", offset);
        item.put("end", end);
        return item;
    }

    /** Puts {@code offset}, {@code end}, and the line and column of each, clamped into the text. */
    private static void putSpan(SyntaxTree tree, Map<String, @Nullable Object> target, int offset, int end) {
        int startPosition = clamp(offset, tree);
        int endPosition = clamp(end, tree);
        target.put("offset", offset);
        target.put("end", end);
        target.put("line", tree.line(startPosition));
        target.put("column", tree.column(startPosition));
        target.put("endLine", tree.line(endPosition));
        target.put("endColumn", tree.column(endPosition));
    }

    private static int clamp(int offset, SyntaxTree tree) {
        return Math.max(0, Math.min(offset, tree.text().length()));
    }
}
