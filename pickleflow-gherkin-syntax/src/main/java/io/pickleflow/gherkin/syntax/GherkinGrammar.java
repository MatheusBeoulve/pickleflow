package io.pickleflow.gherkin.syntax;

import io.pickleflow.gherkin.model.dialect.GherkinDialect;
import io.pickleflow.gherkin.model.dialect.GherkinDialects;
import org.jspecify.annotations.Nullable;

/**
 * The Gherkin grammar of features, rules, backgrounds, scenarios, Examples, steps and their tables and DocStrings, over
 * the {@link TagGrammar}: what {@link GherkinSyntaxParser#parse} reads. What is out of place is kept in an error node,
 * read as what it starts, so the rest of the text keeps its structure.
 */
final class GherkinGrammar extends TagGrammar {

    GherkinGrammar(String text, GherkinDialects dialects, GherkinDialect defaultDialect,
                   @Nullable KeywordTable[] tables, boolean tagText, TreeSink sink) {
        super(text, dialects, defaultDialect, tables, tagText, sink);
    }

    void file() {
        startFile();
        directives();
        while (peek() >= 0) {
            int mark = mark();
            int tagged = tags();
            int next = peek();
            if (next < 0) {
                drop(mark);
                break;
            }
            if (kind(next) == TokenKind.FEATURE_KEYWORD) {
                feature(mark);
            } else {
                drop(mark);
                stray(tagged != TAGS_REPORTED);
            }
        }
        finish();
    }

    private void feature(int mark) {
        int keywordIndex = peek();
        openAt(mark, NodeKind.FEATURE);
        sink.featureHeader(featureDialect(keywordIndex), extended(keywordIndex));
        header();
        description();
        Diagnostic.@Nullable Range background = null;
        boolean children = false;
        if (peekKind() == TokenKind.BACKGROUND_KEYWORD) {
            background = line(peek());
            background(mark());
        }
        while (true) {
            int next = peek();
            if (next < 0 || kind(next) == TokenKind.FEATURE_KEYWORD) {
                break;
            }
            if (kind(next).isTagSyntax()) {
                int after = following(next);
                if (after >= 0 && kind(after) == TokenKind.FEATURE_KEYWORD) {
                    break;
                }
            }
            int childMark = mark();
            int tagged = tags();
            next = peek();
            if (next < 0) {
                drop(childMark);
                break;
            }
            switch (kind(next)) {
                case SCENARIO_KEYWORD, SCENARIO_OUTLINE_KEYWORD -> {
                    scenario(childMark);
                    children = true;
                }
                case RULE_KEYWORD -> {
                    rule(childMark);
                    children = true;
                }
                case BACKGROUND_KEYWORD -> {
                    if (background != null || children) {
                        report(Problem.BACKGROUND_MISPLACED, line(next), background, "scope", "feature");
                    }
                    background = background != null ? background : line(next);
                    background(childMark);
                }
                default -> {
                    drop(childMark);
                    stray(tagged != TAGS_REPORTED);
                }
            }
        }
        close();
    }

    private void rule(int mark) {
        openAt(mark, NodeKind.RULE);
        header();
        description();
        Diagnostic.@Nullable Range background = null;
        if (peekKind() == TokenKind.BACKGROUND_KEYWORD) {
            background = line(peek());
            background(mark());
        }
        while (true) {
            int next = peek();
            if (next < 0) {
                break;
            }
            if (kind(next).isTagSyntax()) {
                int tagged = following(next);
                if (tagged < 0 || !isScenario(kind(tagged))) {
                    break;
                }
            } else if (!isScenario(kind(next)) && kind(next) != TokenKind.BACKGROUND_KEYWORD) {
                break;
            }
            int childMark = mark();
            tags();
            next = peek();
            if (isScenario(kind(next))) {
                scenario(childMark);
            } else {
                report(Problem.BACKGROUND_MISPLACED, line(next), background, "scope", "rule");
                background = background != null ? background : line(next);
                background(childMark);
            }
        }
        close();
    }

    private void background(int mark) {
        openAt(mark, NodeKind.BACKGROUND);
        header();
        description();
        steps();
        close();
    }

    private void scenario(int mark) {
        openAt(mark, NodeKind.SCENARIO);
        header();
        description();
        steps();
        Diagnostic.@Nullable Range examples = null;
        while (true) {
            int next = peek();
            if (next < 0) {
                break;
            }
            TokenKind kind = kind(next);
            if (kind.isTagSyntax()) {
                int tagged = following(next);
                if (tagged < 0 || kind(tagged) != TokenKind.EXAMPLES_KEYWORD) {
                    break;
                }
                examples = examples != null ? examples : line(tagged);
                int examplesMark = mark();
                tags();
                examples(examplesMark);
            } else if (kind == TokenKind.EXAMPLES_KEYWORD) {
                examples = examples != null ? examples : line(next);
                examples(mark());
            } else if (kind.isStepKeyword()) {
                report(Problem.STEP_AFTER_EXAMPLES, line(next), examples);
                open(NodeKind.ERROR, peek());
                steps();
                close();
            } else {
                break;
            }
        }
        close();
    }

    private void examples(int mark) {
        openAt(mark, NodeKind.EXAMPLES);
        header();
        description();
        if (peekKind() == TokenKind.PIPE) {
            table();
        }
        close();
    }

    private void header() {
        bump();
        bumpIf(TokenKind.COLON);
        bumpIf(TokenKind.NAME);
    }

    /** Free text after a header: its lines, and the blank lines and comments between them. */
    private void description() {
        if (peekKind() != TokenKind.TEXT) {
            return;
        }
        open(NodeKind.DESCRIPTION, peek());
        while (peekKind() == TokenKind.TEXT) {
            bump();
        }
        close();
    }

    private void steps() {
        while (atStep()) {
            open(NodeKind.STEP, peek());
            bump();
            bumpIf(TokenKind.STEP_TEXT);
            Diagnostic.@Nullable Range first = null;
            if (isArgument(peekKind())) {
                int start = peek();
                argument();
                first = consumed(start);
            }
            while (isArgument(peekKind())) {
                int start = peek();
                open(NodeKind.ERROR, start);
                argument();
                close();
                report(Problem.ARGUMENT_REPEATED, consumed(start), first);
            }
            close();
        }
        while (isArgument(peekKind())) {
            int start = peek();
            open(NodeKind.ERROR, start);
            argument();
            close();
            report(Problem.ARGUMENT_WITHOUT_STEP, consumed(start), null);
        }
    }

    private void argument() {
        if (peekKind() == TokenKind.PIPE) {
            table();
        } else {
            docString();
        }
    }

    private void table() {
        open(NodeKind.DATA_TABLE, peek());
        int width = -1;
        Diagnostic.@Nullable Range header = null;
        while (peekKind() == TokenKind.PIPE) {
            int start = peek();
            width = row(width, header);
            header = header != null ? header : consumed(start);
        }
        close();
    }

    /**
     * Reads a row of a table {@code width} cells wide ({@code -1} for the first row) whose first row is at
     * {@code header}; returns the table's width.
     */
    private int row(int width, Diagnostic.@Nullable Range header) {
        int first = peek();
        open(NodeKind.ROW, first);
        bumpTo(first);
        int pipes = 1;
        boolean closed = true;
        for (int next = peek(); next >= 0 && !breakBetween(pos, next)
                && (kind(next) == TokenKind.PIPE || kind(next) == TokenKind.CELL); next = peek()) {
            bumpTo(next);
            closed = kind(next) == TokenKind.PIPE;
            pipes += closed ? 1 : 0;
        }
        close();
        if (pipes < 2 || !closed) {
            report(Problem.ROW_NOT_CLOSED, consumed(first), null);
            return width;
        }
        int cells = pipes - 1;
        if (width >= 0 && cells != width) {
            report(Problem.ROW_WIDTH, consumed(first), header, "cells", String.valueOf(cells), "width",
                    String.valueOf(width));
        }
        return width >= 0 ? width : cells;
    }

    private void docString() {
        int open = peek();
        open(NodeKind.DOC_STRING, open);
        bump();
        bumpIf(TokenKind.DOCSTRING_CONTENT_TYPE);
        while (peekKind() == TokenKind.DOCSTRING_TEXT) {
            bump();
        }
        if (peekKind() == TokenKind.DOCSTRING_FENCE) {
            bump();
        } else {
            report(Problem.DOCSTRING_NOT_CLOSED, line(open), null, "fence", text(open));
        }
        close();
    }

    /** Keeps what is out of place in an error node, read as what it starts. */
    private void stray(boolean report) {
        int next = peek();
        open(NodeKind.ERROR, next);
        TokenKind kind = kind(next);
        switch (kind) {
            case RULE_KEYWORD -> rule(mark());
            case BACKGROUND_KEYWORD -> background(mark());
            case SCENARIO_KEYWORD, SCENARIO_OUTLINE_KEYWORD -> scenario(mark());
            case EXAMPLES_KEYWORD -> examples(mark());
            case PIPE, DOCSTRING_FENCE -> argument();
            case TEXT -> {
                while (peekKind() == TokenKind.TEXT) {
                    bump();
                }
            }
            default -> {
                if (kind.isStepKeyword()) {
                    steps();
                } else if (kind.isTagSyntax()) {
                    tagGroup();
                } else {
                    bump();
                }
            }
        }
        close();
        if (report) {
            unexpected(next);
        }
    }

    /** Reports what starts at {@code index} as out of place: a header or step at its line, the rest whole. */
    private void unexpected(int index) {
        TokenKind kind = kind(index);
        if (kind.isHeaderKeyword()) {
            String part = switch (kind) {
                case FEATURE_KEYWORD -> "feature";
                case RULE_KEYWORD -> "rule";
                case BACKGROUND_KEYWORD -> "background";
                case SCENARIO_KEYWORD -> "scenario";
                case SCENARIO_OUTLINE_KEYWORD -> "outline";
                default -> "examples";
            };
            report(Problem.UNEXPECTED_HEADER, line(index), null, "keyword", part);
        } else if (kind.isStepKeyword()) {
            int next = significantAfter(index);
            String stepText = next >= 0 && kind(next) == TokenKind.STEP_TEXT ? text(next) : "";
            report(Problem.UNEXPECTED_STEP, line(index), null, "text", stepText);
        } else if (kind == TokenKind.PIPE) {
            report(Problem.UNEXPECTED_TABLE, consumed(index), null);
        } else if (kind == TokenKind.DOCSTRING_FENCE) {
            report(Problem.UNEXPECTED_DOCSTRING, consumed(index), null);
        } else {
            report(Problem.UNEXPECTED_TEXT, consumed(index), null, "text", text(index));
        }
    }

    private void directives() {
        for (int d = 0; d < directiveCount(); d++) {
            int i = directiveAt(d);
            SyntaxToken tok = tokenAtIndex(i);
            String language = Directives.language(tok.source(), tok.offset(), tok.end());
            if (language != null && dialects.find(language).isEmpty()) {
                String known = String.join(",", dialects.dialects().stream().map(GherkinDialect::languageCode)
                        .sorted().toList());
                report(Problem.UNKNOWN_LANGUAGE, token(i), null, "language", language, "known", known);
            }
            String extended = Directives.extended(tok.source(), tok.offset(), tok.end());
            if (extended != null && !extended.equalsIgnoreCase("true") && !extended.equalsIgnoreCase("false")) {
                report(Problem.EXTENDED_FLAG_INVALID, token(i), null, "value", extended);
            }
        }
    }
}
