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
import org.teavm.jso.core.JSArray;
import org.teavm.jso.core.JSMapLike;
import org.teavm.jso.JSObject;

import java.util.List;

/**
 * Serializes {@code pickleflow-gherkin-syntax} trees and editor analyses into plain JS objects and arrays.
 */
final class SyntaxMapper {

    private SyntaxMapper() {}

    static JSArray<@Nullable JSObject> vocabularyProblems(List<VocabularyProblem> problems) {
        JSArray<@Nullable JSObject> array = JsData.array(problems.size());
        for (int i = 0; i < problems.size(); i++) {
            VocabularyProblem problem = problems.get(i);
            JSMapLike<@Nullable JSObject> entry = JsData.object();
            JsData.put(entry, "code", problem.code().name());
            JsData.put(entry, "path", problem.path());
            JsData.put(entry, "message", problem.message());
            array.set(i, entry);
        }
        return array;
    }

    static JSArray<@Nullable JSObject> diagnostics(SyntaxTree tree, List<Diagnostic> diagnostics) {
        int textLength = tree.text().length();
        JSArray<@Nullable JSObject> array = JsData.array(diagnostics.size());
        for (int i = 0; i < diagnostics.size(); i++) {
            array.set(i, diagnostic(tree, textLength, diagnostics.get(i)));
        }
        return array;
    }

    private static JSObject diagnostic(SyntaxTree tree, int textLength, Diagnostic diagnostic) {
        JSMapLike<@Nullable JSObject> item = JsData.object();
        JsData.put(item, "code", diagnostic.problem().name());
        JsData.put(item, "group", diagnostic.problem().group().name());
        JsData.put(item, "severity", diagnostic.severity().name());
        JsData.put(item, "message", diagnostic.message());
        putSpan(tree, textLength, item, diagnostic.offset(), diagnostic.end());
        JsData.put(item, "arguments", JsData.toJs(diagnostic.arguments()));
        List<Diagnostic.Range> relatedList = diagnostic.related();
        JSArray<@Nullable JSObject> related = JsData.array(relatedList.size());
        for (int j = 0; j < relatedList.size(); j++) {
            Diagnostic.Range range = relatedList.get(j);
            JSMapLike<@Nullable JSObject> rel = JsData.object();
            putSpan(tree, textLength, rel, range.offset(), range.end());
            related.set(j, rel);
        }
        JsData.put(item, "related", related);
        return item;
    }

    static JSArray<@Nullable JSObject> highlights(List<Highlights.Highlight> highlights) {
        JSArray<@Nullable JSObject> array = JsData.array(highlights.size());
        for (int i = 0; i < highlights.size(); i++) {
            Highlights.Highlight highlight = highlights.get(i);
            JSMapLike<@Nullable JSObject> item = JsData.object();
            JsData.put(item, "kind", highlight.kind().name());
            JsData.put(item, "offset", highlight.offset());
            JsData.put(item, "end", highlight.end());
            array.set(i, item);
        }
        return array;
    }

    static JSObject outline(SyntaxTree tree) {
        int textLength = tree.text().length();
        JSMapLike<@Nullable JSObject> result = JsData.object();

        List<DocumentOutline.Symbol> symbols = DocumentOutline.symbols(tree);
        JsData.put(result, "symbols", mapSymbols(tree, textLength, symbols));

        List<DocumentOutline.Fold> folds = DocumentOutline.folds(tree);
        JSArray<@Nullable JSObject> jsFolds = JsData.array(folds.size());
        for (int i = 0; i < folds.size(); i++) {
            DocumentOutline.Fold fold = folds.get(i);
            JSMapLike<@Nullable JSObject> item = JsData.object();
            JsData.put(item, "kind", fold.kind().name());
            JsData.put(item, "offset", fold.offset());
            JsData.put(item, "end", fold.end());
            JsData.put(item, "startLine", tree.line(clamp(fold.offset(), textLength)));
            JsData.put(item, "endLine", tree.line(clamp(fold.end(), textLength)));
            jsFolds.set(i, item);
        }
        JsData.put(result, "folds", jsFolds);

        JsData.put(result, "runTargets", runTargets(DocumentOutline.runTargets(tree)));
        return result;
    }

    static JSArray<@Nullable JSObject> runTargets(List<DocumentOutline.RunTarget> targets) {
        JSArray<@Nullable JSObject> jsTargets = JsData.array(targets.size());
        for (int i = 0; i < targets.size(); i++) {
            DocumentOutline.RunTarget target = targets.get(i);
            JSMapLike<@Nullable JSObject> item = JsData.object();
            JsData.put(item, "kind", target.kind().name());
            JsData.put(item, "name", target.name());
            JsData.put(item, "line", target.line());
            JsData.put(item, "offset", target.offset());
            JsData.put(item, "end", target.end());
            jsTargets.set(i, item);
        }
        return jsTargets;
    }

    private static JSArray<@Nullable JSObject> mapSymbols(SyntaxTree tree, int textLength,
                                                          List<DocumentOutline.Symbol> symbols) {
        JSArray<@Nullable JSObject> array = JsData.array(symbols.size());
        for (int i = 0; i < symbols.size(); i++) {
            DocumentOutline.Symbol symbol = symbols.get(i);
            JSMapLike<@Nullable JSObject> item = JsData.object();
            JsData.put(item, "kind", symbol.kind().name());
            JsData.put(item, "keyword", symbol.keyword());
            JsData.put(item, "name", symbol.name());
            putSpan(tree, textLength, item, symbol.offset(), symbol.end());
            JsData.put(item, "nameOffset", symbol.nameOffset());
            JsData.put(item, "nameEnd", symbol.nameEnd());
            JsData.put(item, "children", mapSymbols(tree, textLength, symbol.children()));
            array.set(i, item);
        }
        return array;
    }

    static JSArray<@Nullable JSObject> docStrings(List<DocStringInjection> injections) {
        JSArray<@Nullable JSObject> array = JsData.array(injections.size());
        for (int i = 0; i < injections.size(); i++) {
            DocStringInjection injection = injections.get(i);
            JSMapLike<@Nullable JSObject> item = JsData.object();
            JsData.put(item, "fence", injection.fence());
            JsData.put(item, "contentType", injection.contentType());
            JsData.put(item, "content", injection.content());
            JsData.put(item, "offset", injection.node().offset());
            JsData.put(item, "end", injection.node().end());
            List<DocStringInjection.Range> ranges = injection.ranges();
            JSArray<@Nullable JSObject> jsRanges = JsData.array(ranges.size());
            for (int j = 0; j < ranges.size(); j++) {
                DocStringInjection.Range range = ranges.get(j);
                JSMapLike<@Nullable JSObject> r = JsData.object();
                JsData.put(r, "offset", range.offset());
                JsData.put(r, "end", range.end());
                JsData.put(r, "contentOffset", range.contentOffset());
                jsRanges.set(j, r);
            }
            JsData.put(item, "ranges", jsRanges);
            array.set(i, item);
        }
        return array;
    }

    static JSArray<@Nullable JSObject> values(List<ValueSpan> spans, ValueSyntax syntax) {
        JSArray<@Nullable JSObject> array = JsData.array(spans.size());
        for (int i = 0; i < spans.size(); i++) {
            ValueSpan span = spans.get(i);
            JSMapLike<@Nullable JSObject> item = JsData.object();
            JsData.put(item, "kind", span.kind().name());
            JsData.put(item, "key", span.key(syntax));
            JsData.put(item, "body", span.body());
            JsData.put(item, "offset", span.start());
            JsData.put(item, "end", span.end());
            JsData.put(item, "closed", span.closed());
            array.set(i, item);
        }
        return array;
    }

    static JSArray<@Nullable JSObject> parameters(List<OutlineParameter> parameters) {
        JSArray<@Nullable JSObject> array = JsData.array(parameters.size());
        for (int i = 0; i < parameters.size(); i++) {
            OutlineParameter param = parameters.get(i);
            JSMapLike<@Nullable JSObject> item = JsData.object();
            JsData.put(item, "name", param.name());
            JsData.put(item, "offset", param.offset());
            JsData.put(item, "end", param.end());
            array.set(i, item);
        }
        return array;
    }

    static JSObject tagContext(TagContext context) {
        JSMapLike<@Nullable JSObject> item = JsData.object();
        JsData.put(item, "name", context.name());
        JsData.put(item, "place", context.place().name());
        JsData.put(item, "attribute", context.attribute());
        JsData.put(item, "prefix", context.prefix());
        JsData.put(item, "given", JsData.toStringArray(List.copyOf(context.given())));
        JsData.put(item, "offset", context.tag().offset());
        JsData.put(item, "end", context.tag().end());
        return item;
    }

    static JSObject outlineContext(SyntaxTree tree, SyntaxNode outline) {
        JSMapLike<@Nullable JSObject> item = JsData.object();
        JsData.put(item, "offset", outline.offset());
        JsData.put(item, "end", outline.end());
        JsData.put(item, "parameters", parameters(ScenarioOutlines.parameters(tree, outline)));
        List<ScenarioOutlines.Column> columns = ScenarioOutlines.columns(tree, outline);
        JSArray<@Nullable JSObject> jsColumns = JsData.array(columns.size());
        for (int i = 0; i < columns.size(); i++) {
            ScenarioOutlines.Column column = columns.get(i);
            JSMapLike<@Nullable JSObject> entry = JsData.object();
            JsData.put(entry, "name", column.name());
            JsData.put(entry, "offset", column.offset());
            JsData.put(entry, "end", column.end());
            jsColumns.set(i, entry);
        }
        JsData.put(item, "columns", jsColumns);
        return item;
    }

    static JSArray<@Nullable JSObject> completions(List<Completions.Item> items) {
        JSArray<@Nullable JSObject> array = JsData.array(items.size());
        for (int i = 0; i < items.size(); i++) {
            Completions.Item entry = items.get(i);
            JSMapLike<@Nullable JSObject> obj = JsData.object();
            JsData.put(obj, "kind", entry.kind().name());
            JsData.put(obj, "label", entry.label());
            JsData.put(obj, "insertText", entry.insertText());
            JsData.put(obj, "detail", entry.detail());
            JsData.put(obj, "documentation", entry.documentation());
            JsData.put(obj, "deprecated", entry.deprecated());
            JsData.put(obj, "offset", entry.offset());
            JsData.put(obj, "end", entry.end());
            JSArray<@Nullable JSObject> stops = JsData.array(entry.tabStops().size());
            for (int s = 0; s < entry.tabStops().size(); s++) {
                Completions.TabStop stop = entry.tabStops().get(s);
                JSMapLike<@Nullable JSObject> jsStop = JsData.object();
                JsData.put(jsStop, "offset", stop.offset());
                JsData.put(jsStop, "end", stop.end());
                JsData.put(jsStop, "name", stop.name());
                JsData.put(jsStop, "choices", JsData.toStringArray(stop.choices()));
                stops.set(s, jsStop);
            }
            JsData.put(obj, "tabStops", stops);
            JsData.put(obj, "tail", entry.tail());
            array.set(i, obj);
        }
        return array;
    }

    static JSObject hover(SyntaxTree tree, Hovers.Hover hover) {
        JSMapLike<@Nullable JSObject> obj = JsData.object();
        JsData.put(obj, "kind", hover.kind().name());
        JsData.put(obj, "title", hover.title());
        JsData.put(obj, "signature", hover.signature());
        JsData.put(obj, "description", hover.description());
        JsData.put(obj, "deprecatedReason", hover.deprecatedReason());
        JsData.put(obj, "deprecated", hover.deprecated());
        JsData.put(obj, "markdown", hover.markdown());
        putSpan(tree, tree.text().length(), obj, hover.offset(), hover.end());
        return obj;
    }

    static JSArray<@Nullable JSObject> quickFixes(SyntaxTree tree, List<QuickFixes.Fix> fixes) {
        int textLength = tree.text().length();
        JSArray<@Nullable JSObject> array = JsData.array(fixes.size());
        for (int i = 0; i < fixes.size(); i++) {
            QuickFixes.Fix fix = fixes.get(i);
            JSMapLike<@Nullable JSObject> obj = JsData.object();
            JsData.put(obj, "kind", fix.kind().name());
            JsData.put(obj, "title", fix.title());
            JsData.put(obj, "arguments", JsData.toJs(fix.arguments()));
            JsData.put(obj, "preferred", fix.preferred());
            JsData.put(obj, "diagnostic", diagnostic(tree, textLength, fix.diagnostic()));
            JsData.put(obj, "edits", ModelMapper.textEdits(fix.edits()));
            array.set(i, obj);
        }
        return array;
    }

    static JSArray<@Nullable JSObject> inlayHints(SyntaxTree tree, List<InlayHints.Hint> hints) {
        int textLength = tree.text().length();
        JSArray<@Nullable JSObject> array = JsData.array(hints.size());
        for (int i = 0; i < hints.size(); i++) {
            InlayHints.Hint hint = hints.get(i);
            JSMapLike<@Nullable JSObject> obj = JsData.object();
            JsData.put(obj, "kind", hint.kind().name());
            int pos = clamp(hint.offset(), textLength);
            JsData.put(obj, "offset", hint.offset());
            JsData.put(obj, "line", tree.line(pos));
            JsData.put(obj, "column", tree.column(pos));
            JsData.put(obj, "label", hint.label());
            JsData.put(obj, "tooltip", hint.tooltip());
            array.set(i, obj);
        }
        return array;
    }

    static JSArray<@Nullable JSObject> proseRanges(SyntaxTree tree, List<ProseRanges.Range> ranges) {
        int textLength = tree.text().length();
        JSArray<@Nullable JSObject> array = JsData.array(ranges.size());
        for (int i = 0; i < ranges.size(); i++) {
            ProseRanges.Range range = ranges.get(i);
            JSMapLike<@Nullable JSObject> obj = JsData.object();
            putSpan(tree, textLength, obj, range.offset(), range.end());
            array.set(i, obj);
        }
        return array;
    }

    static JSObject placeholderReferences(SyntaxTree tree, ScenarioOutlines.PlaceholderReferences refs) {
        int textLength = tree.text().length();
        JSMapLike<@Nullable JSObject> obj = JsData.object();
        JsData.put(obj, "name", refs.name());

        List<ScenarioOutlines.Column> decls = refs.declarations();
        JSArray<@Nullable JSObject> jsDecls = JsData.array(decls.size());
        for (int i = 0; i < decls.size(); i++) {
            ScenarioOutlines.Column col = decls.get(i);
            JSMapLike<@Nullable JSObject> entry = JsData.object();
            JsData.put(entry, "name", col.name());
            putSpan(tree, textLength, entry, col.offset(), col.end());
            jsDecls.set(i, entry);
        }
        JsData.put(obj, "declarations", jsDecls);

        List<OutlineParameter> usages = refs.usages();
        JSArray<@Nullable JSObject> jsUsages = JsData.array(usages.size());
        for (int i = 0; i < usages.size(); i++) {
            OutlineParameter param = usages.get(i);
            JSMapLike<@Nullable JSObject> entry = JsData.object();
            JsData.put(entry, "name", param.name());
            putSpan(tree, textLength, entry, param.offset(), param.end());
            jsUsages.set(i, entry);
        }
        JsData.put(obj, "usages", jsUsages);
        return obj;
    }

    static JSObject stepSkeleton(StepSnippets.Skeleton skeleton) {
        JSMapLike<@Nullable JSObject> obj = JsData.object();
        JsData.put(obj, "kind", skeleton.kind().name());
        JsData.put(obj, "pattern", skeleton.pattern());
        JsData.put(obj, "methodName", skeleton.methodName());
        List<StepSnippets.Parameter> params = skeleton.parameters();
        JSArray<@Nullable JSObject> jsParams = JsData.array(params.size());
        for (int i = 0; i < params.size(); i++) {
            StepSnippets.Parameter param = params.get(i);
            JSMapLike<@Nullable JSObject> entry = JsData.object();
            JsData.put(entry, "name", param.name());
            JsData.put(entry, "kind", param.kind().name());
            jsParams.set(i, entry);
        }
        JsData.put(obj, "parameters", jsParams);
        return obj;
    }

    static JSObject cellPosition(SyntaxTree tree, TableEdits.CellPosition cell) {
        int textLength = tree.text().length();
        JSMapLike<@Nullable JSObject> obj = JsData.object();
        JsData.put(obj, "row", cell.row());
        JsData.put(obj, "column", cell.column());
        JsData.put(obj, "offset", cell.offset());
        JsData.put(obj, "end", cell.end());
        JsData.put(obj, "line", tree.line(clamp(cell.offset(), textLength)));
        return obj;
    }

    static JSObject textEdit(TextEdit edit) {
        JSMapLike<@Nullable JSObject> obj = JsData.object();
        JsData.put(obj, "offset", edit.offset());
        JsData.put(obj, "end", edit.end());
        JsData.put(obj, "replacement", edit.replacement());
        return obj;
    }

    static JSObject stepExpressionAnalysis(List<StepExpressionAnalysis.Highlight> highlights,
                                           List<StepExpressionAnalysis.Issue> issues) {
        JSMapLike<@Nullable JSObject> out = JsData.object();
        JSArray<@Nullable JSObject> jsHighlights = JsData.array(highlights.size());
        for (int i = 0; i < highlights.size(); i++) {
            StepExpressionAnalysis.Highlight h = highlights.get(i);
            JSMapLike<@Nullable JSObject> obj = JsData.object();
            JsData.put(obj, "kind", h.kind().name());
            JsData.put(obj, "offset", h.offset());
            JsData.put(obj, "end", h.end());
            jsHighlights.set(i, obj);
        }
        JsData.put(out, "highlights", jsHighlights);

        JSArray<@Nullable JSObject> jsIssues = JsData.array(issues.size());
        for (int i = 0; i < issues.size(); i++) {
            StepExpressionAnalysis.Issue issue = issues.get(i);
            JSMapLike<@Nullable JSObject> obj = JsData.object();
            JsData.put(obj, "severity", issue.severity().name());
            JsData.put(obj, "code", issue.code());
            JsData.put(obj, "message", issue.message());
            JsData.put(obj, "offset", issue.offset());
            JsData.put(obj, "end", issue.end());
            jsIssues.set(i, obj);
        }
        JsData.put(out, "issues", jsIssues);
        return out;
    }

    static JSArray<@Nullable JSObject> stepExpressionCompletions(List<StepExpressionAnalysis.Completion> items) {
        JSArray<@Nullable JSObject> array = JsData.array(items.size());
        for (int i = 0; i < items.size(); i++) {
            StepExpressionAnalysis.Completion c = items.get(i);
            JSMapLike<@Nullable JSObject> obj = JsData.object();
            JsData.put(obj, "label", c.label());
            JsData.put(obj, "insertText", c.insertText());
            JsData.put(obj, "detail", c.detail());
            JsData.put(obj, "documentation", c.documentation());
            JsData.put(obj, "offset", c.offset());
            JsData.put(obj, "end", c.end());
            array.set(i, obj);
        }
        return array;
    }

    static JSObject queryAnalysis(List<QueryAnalysis.Highlight> highlights, List<QueryAnalysis.Issue> issues) {
        JSMapLike<@Nullable JSObject> out = JsData.object();
        JSArray<@Nullable JSObject> jsHighlights = JsData.array(highlights.size());
        for (int i = 0; i < highlights.size(); i++) {
            QueryAnalysis.Highlight h = highlights.get(i);
            JSMapLike<@Nullable JSObject> obj = JsData.object();
            JsData.put(obj, "kind", h.kind().name());
            JsData.put(obj, "offset", h.offset());
            JsData.put(obj, "end", h.end());
            jsHighlights.set(i, obj);
        }
        JsData.put(out, "highlights", jsHighlights);

        JSArray<@Nullable JSObject> jsIssues = JsData.array(issues.size());
        for (int i = 0; i < issues.size(); i++) {
            QueryAnalysis.Issue issue = issues.get(i);
            JSMapLike<@Nullable JSObject> obj = JsData.object();
            JsData.put(obj, "severity", issue.severity().name());
            JsData.put(obj, "code", issue.code());
            JsData.put(obj, "message", issue.message());
            JsData.put(obj, "offset", issue.offset());
            JsData.put(obj, "end", issue.end());
            jsIssues.set(i, obj);
        }
        JsData.put(out, "issues", jsIssues);
        return out;
    }

    static JSArray<@Nullable JSObject> queryCompletions(List<QueryAnalysis.Completion> items) {
        JSArray<@Nullable JSObject> array = JsData.array(items.size());
        for (int i = 0; i < items.size(); i++) {
            QueryAnalysis.Completion c = items.get(i);
            JSMapLike<@Nullable JSObject> obj = JsData.object();
            JsData.put(obj, "label", c.label());
            JsData.put(obj, "insertText", c.insertText());
            JsData.put(obj, "detail", c.detail());
            JsData.put(obj, "documentation", c.documentation());
            JsData.put(obj, "offset", c.offset());
            JsData.put(obj, "end", c.end());
            array.set(i, obj);
        }
        return array;
    }

    private static void putSpan(SyntaxTree tree, int textLength, JSMapLike<@Nullable JSObject> target, int offset,
                                int end) {
        int startPos = clamp(offset, textLength);
        int endPos = clamp(end, textLength);
        JsData.put(target, "offset", offset);
        JsData.put(target, "end", end);
        JsData.put(target, "line", tree.line(startPos));
        JsData.put(target, "column", tree.column(startPos));
        JsData.put(target, "endLine", tree.line(endPos));
        JsData.put(target, "endColumn", tree.column(endPos));
    }

    private static int clamp(int offset, int textLength) {
        if (offset < 0) {
            return 0;
        }
        return Math.min(offset, textLength);
    }
}
