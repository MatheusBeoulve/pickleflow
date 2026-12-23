package io.github.pickleflow.gherkin.edit;

import io.github.pickleflow.gherkin.model.GherkinException;
import io.github.pickleflow.gherkin.model.Tag;
import io.github.pickleflow.gherkin.api.docstring.DocStringLanguages;
import io.github.pickleflow.gherkin.model.tag.TagType;
import io.github.pickleflow.gherkin.model.vocabulary.GherkinVocabulary;
import io.github.pickleflow.gherkin.syntax.GherkinSyntaxParser;
import io.github.pickleflow.gherkin.syntax.NodeKind;
import io.github.pickleflow.gherkin.syntax.SyntaxNode;
import io.github.pickleflow.gherkin.syntax.SyntaxToken;
import io.github.pickleflow.gherkin.syntax.SyntaxTree;
import io.github.pickleflow.gherkin.syntax.TextEdit;
import io.github.pickleflow.gherkin.syntax.TokenKind;
import io.github.pickleflow.gherkin.tag.TagSyntax;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

/**
 * Immutable internal state of a {@link GherkinDocument}, tracking the current syntax tree alongside the minimal
 * sorted, non-overlapping {@link TextEdit}s in original-document coordinates.
 */
final class DocumentState {

    private final String originalText;
    private final GherkinVocabulary vocabulary;
    private final DocStringLanguages docStringLanguages;
    private final GherkinSyntaxParser parser;
    private final SyntaxTree tree;
    private final String eol;
    private final String indentUnit;
    private final List<TextEdit> edits;

    private DocumentState(String originalText, GherkinVocabulary vocabulary, DocStringLanguages docStringLanguages,
                          GherkinSyntaxParser parser, SyntaxTree tree, String eol, String indentUnit,
                          List<TextEdit> edits) {
        this.originalText = originalText;
        this.vocabulary = vocabulary;
        this.docStringLanguages = docStringLanguages;
        this.parser = parser;
        this.tree = tree;
        this.eol = eol;
        this.indentUnit = indentUnit;
        this.edits = List.copyOf(edits);
    }

    static DocumentState parse(String text, GherkinVocabulary vocabulary, DocStringLanguages docStringLanguages) {
        GherkinSyntaxParser parser = new GherkinSyntaxParser(vocabulary.dialects());
        SyntaxTree tree = parser.parse(text);
        return new DocumentState(text, vocabulary, docStringLanguages, parser, tree, detectLineSeparator(text),
                detectIndentUnit(tree), List.of());
    }

    String text() {
        return tree.text();
    }

    String originalText() {
        return originalText;
    }

    GherkinVocabulary vocabulary() {
        return vocabulary;
    }

    DocStringLanguages docStringLanguages() {
        return docStringLanguages;
    }

    SyntaxTree tree() {
        return tree;
    }

    String eol() {
        return eol;
    }

    String indentUnit() {
        return indentUnit;
    }

    List<TextEdit> edits() {
        return edits;
    }

    DocumentState apply(TextEdit edit) {
        return apply(List.of(edit));
    }

    DocumentState apply(List<TextEdit> batch) {
        if (batch.isEmpty()) {
            return this;
        }
        String current = text();
        String updated = TextEdit.apply(current, batch);
        if (updated.equals(current)) {
            return this;
        }
        List<TextEdit> composed = composeBatch(current, batch);
        return new DocumentState(originalText, vocabulary, docStringLanguages, parser, parser.parse(updated),
                eol, indentUnit, composed);
    }

    private List<TextEdit> composeBatch(String current, List<TextEdit> batch) {
        List<TextEdit> descending = new ArrayList<>(batch);
        descending.sort(Comparator.comparingInt(TextEdit::offset).thenComparingInt(TextEdit::end).reversed());
        List<TextEdit> composed = edits;
        String working = current;
        for (TextEdit single : descending) {
            if (single.offset() == single.end() && single.replacement().isEmpty()) {
                continue;
            }
            composed = composeSingle(working, originalText, composed, single);
            working = working.substring(0, single.offset()) + single.replacement() + working.substring(single.end());
        }
        return composed;
    }

    private static List<TextEdit> composeSingle(String currentText, String originalText, List<TextEdit> existing,
                                                TextEdit next) {
        int s = next.offset();
        int e = next.end();
        String repl = next.replacement();

        int shift = 0;
        int shiftBefore = 0;
        boolean anyOverlap = false;
        int firstCurrStart = 0;
        int lastCurrEnd = 0;
        int shiftAfterOverlap = 0;

        List<TextEdit> before = new ArrayList<>();
        List<TextEdit> after = new ArrayList<>();

        for (TextEdit ed : existing) {
            int origStart = ed.offset();
            int origEnd = ed.end();
            int replLen = ed.replacement().length();
            int currStart = origStart + shift;
            int currEnd = currStart + replLen;
            int nextShift = shift + replLen - (origEnd - origStart);

            if (currEnd < s) {
                before.add(ed);
                shiftBefore = nextShift;
            } else if (currStart > e) {
                after.add(ed);
            } else {
                if (!anyOverlap) {
                    anyOverlap = true;
                    firstCurrStart = currStart;
                }
                lastCurrEnd = currEnd;
                shiftAfterOverlap = nextShift;
            }
            shift = nextShift;
        }

        int mergedOrigStart;
        int mergedOrigEnd;
        String mergedRepl;
        if (!anyOverlap) {
            mergedOrigStart = s - shiftBefore;
            mergedOrigEnd = e - shiftBefore;
            mergedRepl = repl;
        } else {
            int unionCurrStart = Math.min(s, firstCurrStart);
            int unionCurrEnd = Math.max(e, lastCurrEnd);
            mergedOrigStart = unionCurrStart - shiftBefore;
            mergedOrigEnd = unionCurrEnd - shiftAfterOverlap;
            mergedRepl = currentText.substring(unionCurrStart, s) + repl + currentText.substring(e, unionCurrEnd);
        }

        List<TextEdit> result = new ArrayList<>(before.size() + 1 + after.size());
        result.addAll(before);
        if (!originalText.substring(mergedOrigStart, mergedOrigEnd).equals(mergedRepl)) {
            result.add(new TextEdit(mergedOrigStart, mergedOrigEnd, mergedRepl));
        }
        result.addAll(after);
        return result;
    }

    // ------------------------------------------------------------------------------------------------
    // Node lookup & tag matching
    // ------------------------------------------------------------------------------------------------

    SyntaxNode featureAt(int index) {
        return childAt(tree.root(), NodeKind.FEATURE, index, "feature");
    }

    SyntaxNode backgroundAt(int featureIndex, int ruleIndex) {
        SyntaxNode container = ruleIndex < 0
                ? featureAt(featureIndex)
                : childAt(featureAt(featureIndex), NodeKind.RULE, ruleIndex, "rule");
        SyntaxNode background = container.node(NodeKind.BACKGROUND);
        if (background == null) {
            throw new GherkinException("No background found");
        }
        return background;
    }

    SyntaxNode scenarioAt(int featureIndex, int ruleIndex, int scenarioIndex) {
        SyntaxNode container = ruleIndex < 0
                ? featureAt(featureIndex)
                : childAt(featureAt(featureIndex), NodeKind.RULE, ruleIndex, "rule");
        return childAt(container, NodeKind.SCENARIO, scenarioIndex, "scenario");
    }

    SyntaxNode childAt(SyntaxNode parent, NodeKind kind, int index, String label) {
        List<SyntaxNode> nodes = parent.nodes(kind);
        if (index < 0 || index >= nodes.size()) {
            throw new GherkinException("No " + label + " at index " + index);
        }
        return nodes.get(index);
    }

    static int indexByName(List<SyntaxNode> nodes, String name, String label) {
        for (int i = 0; i < nodes.size(); i++) {
            SyntaxToken token = nodes.get(i).token(TokenKind.NAME);
            String nodeName = token != null ? token.text() : "";
            if (nodeName.equals(name)) {
                return i;
            }
        }
        throw new GherkinException("No " + label + " named '" + name + "'");
    }

    static Tag parseTag(String tagText) {
        String trimmed = tagText.trim();
        if (trimmed.isEmpty()) {
            throw new GherkinException("Tag text must not be blank");
        }
        String normalized = trimmed.startsWith("@") ? trimmed : "@" + trimmed;
        TagSyntax.Reading reading = TagSyntax.read(normalized);
        if (!reading.comments().isEmpty() || reading.tags().size() != 1) {
            throw new GherkinException("Expected one tag in '" + tagText + "'");
        }
        return reading.tags().get(0);
    }

    boolean sameTagName(String first, String second) {
        String left = bareTagName(first);
        String right = bareTagName(second);
        if (left.isEmpty() || right.isEmpty()) {
            return false;
        }
        if (left.equalsIgnoreCase(right)) {
            return true;
        }
        Optional<TagType> leftType = vocabulary.tagType(left);
        Optional<TagType> rightType = vocabulary.tagType(right);
        return leftType.isPresent() && rightType.isPresent()
                && leftType.get().name().equalsIgnoreCase(rightType.get().name());
    }

    private static String bareTagName(String name) {
        String trimmed = name.trim();
        return trimmed.startsWith("@") ? trimmed.substring(1).trim() : trimmed;
    }

    // ------------------------------------------------------------------------------------------------
    // Text & offset helpers
    // ------------------------------------------------------------------------------------------------

    String lineIndent(int offset) {
        int line = tree.line(offset);
        int start = tree.lineStart(line);
        int at = start;
        String text = text();
        while (at < offset && at < text.length()) {
            char c = text.charAt(at);
            if (c != ' ' && c != '\t') {
                break;
            }
            at++;
        }
        return text.substring(start, at);
    }

    int lineEndOffset(int line) {
        int start = tree.lineStart(line);
        return start + tree.lineText(line).length();
    }

    int afterLineBreak(int line) {
        int end = lineEndOffset(line);
        return advanceLineBreak(text(), end);
    }

    boolean endsWithBreak(int offset) {
        String text = text();
        return offset > 0 && (text.charAt(offset - 1) == '\n' || text.charAt(offset - 1) == '\r');
    }

    boolean hasTrailingBlankLine(int offset) {
        String text = text();
        int pos = offset;
        if (pos >= 2 && text.charAt(pos - 1) == '\n' && text.charAt(pos - 2) == '\r') {
            pos -= 2;
        } else if (pos >= 1 && (text.charAt(pos - 1) == '\n' || text.charAt(pos - 1) == '\r')) {
            pos--;
        } else {
            return false;
        }
        return pos >= 1 && (text.charAt(pos - 1) == '\n' || text.charAt(pos - 1) == '\r');
    }

    boolean isBlankLineAt(int lineStart) {
        String text = text();
        int at = lineStart;
        while (at < text.length()) {
            char c = text.charAt(at);
            if (c == '\n' || c == '\r') {
                return true;
            }
            if (!Character.isWhitespace(c)) {
                return false;
            }
            at++;
        }
        return true;
    }

    boolean hasBlankLineBefore(int lineStart) {
        if (lineStart <= 0) {
            return false;
        }
        int line = tree.line(lineStart);
        return line > 1 && tree.lineText(line - 1).isBlank();
    }

    boolean endsPreviousLineWithHeader(int lineStart) {
        int line = tree.line(lineStart);
        if (line <= 1) {
            return false;
        }
        int prevEnd = lineEndOffset(line - 1);
        int prevStart = tree.lineStart(line - 1);
        SyntaxToken tok = tree.tokenAt(prevEnd > prevStart ? prevEnd - 1 : prevStart);
        return tok != null && (tok.kind() == TokenKind.COLON || tok.kind() == TokenKind.NAME);
    }

    static boolean breaks(String value) {
        return value.indexOf('\n') >= 0 || value.indexOf('\r') >= 0;
    }

    static int nextLineBreak(String text, int from) {
        int len = text.length();
        for (int i = from; i < len; i++) {
            char c = text.charAt(i);
            if (c == '\n' || c == '\r') {
                return i;
            }
        }
        return len;
    }

    static int advanceLineBreak(String text, int lineEnd) {
        if (lineEnd < text.length() && text.charAt(lineEnd) == '\r'
                && lineEnd + 1 < text.length() && text.charAt(lineEnd + 1) == '\n') {
            return lineEnd + 2;
        }
        return lineEnd >= text.length() ? text.length() : lineEnd + 1;
    }

    static List<String> splitLines(String block) {
        List<String> lines = new ArrayList<>();
        int pos = 0;
        int len = block.length();
        while (pos < len) {
            int lineEnd = nextLineBreak(block, pos);
            lines.add(block.substring(pos, lineEnd));
            pos = advanceLineBreak(block, lineEnd);
        }
        return lines;
    }

    private static String detectLineSeparator(String text) {
        return text.indexOf("\r\n") >= 0 ? "\r\n" : "\n";
    }

    private static String detectIndentUnit(SyntaxTree tree) {
        for (SyntaxNode feature : tree.root().nodes(NodeKind.FEATURE)) {
            String featureIndent = rawLeadingIndent(tree, feature.offset());
            for (SyntaxNode child : feature.nodes()) {
                switch (child.kind()) {
                    case BACKGROUND, SCENARIO, RULE -> {
                        String childIndent = rawLeadingIndent(tree, child.offset());
                        if (childIndent.startsWith(featureIndent) && childIndent.length() > featureIndent.length()) {
                            return childIndent.substring(featureIndent.length());
                        }
                        for (SyntaxNode step : child.nodes(NodeKind.STEP)) {
                            String stepIndent = rawLeadingIndent(tree, step.offset());
                            if (stepIndent.startsWith(childIndent) && stepIndent.length() > childIndent.length()) {
                                return stepIndent.substring(childIndent.length());
                            }
                        }
                    }
                    default -> {
                        // check next child
                    }
                }
            }
        }
        return "  ";
    }

    private static String rawLeadingIndent(SyntaxTree tree, int offset) {
        String text = tree.text();
        int start = tree.lineStart(tree.line(offset));
        int at = start;
        while (at < offset && at < text.length()) {
            char c = text.charAt(at);
            if (c != ' ' && c != '\t') {
                break;
            }
            at++;
        }
        return text.substring(start, at);
    }
}
