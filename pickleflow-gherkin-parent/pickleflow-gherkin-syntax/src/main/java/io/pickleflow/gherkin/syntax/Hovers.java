package io.pickleflow.gherkin.syntax;

import io.pickleflow.gherkin.model.ValueSpan;
import io.pickleflow.gherkin.model.ValueSyntax;
import io.pickleflow.gherkin.model.step.ParameterTypeSchema;
import io.pickleflow.gherkin.model.step.StepMatcher;
import io.pickleflow.gherkin.model.step.StepType;
import io.pickleflow.gherkin.model.tag.AttributeType;
import io.pickleflow.gherkin.model.tag.TagAttribute;
import io.pickleflow.gherkin.model.tag.TagType;
import org.jspecify.annotations.Nullable;

import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;

/**
 * Shared hover documentation for Extended Gherkin: {@code @Meta} tags, tag attributes (and enum constants),
 * Scenario Outline {@code <parameter>}s and {@code Examples} columns (previewing row values), and
 * {@code ${...}}/{@code #{...}} variables.
 *
 * @since 0.1.0
 */
public final class Hovers {

    /** What construct is hovered. */
    public enum Kind {
        /** A tag, documented by its {@code @Meta} type. */
        TAG,
        /** A tag attribute or its value. */
        ATTRIBUTE,
        /** An outline parameter, {@code <column>}. */
        PARAMETER,
        /** A variable inside {@code ${...}} or {@code #{...}}. */
        VARIABLE,
        /** A step, with the definition it matches and its arguments. */
        STEP
    }

    /**
     * Hover documentation spanning {@code [offset, end)}.
     *
     * @param kind             hovered construct kind
     * @param title            primary symbol title (e.g. {@code @Retry}, {@code @Retry.maxAttempts}, {@code <kind>})
     * @param signature        compact type, targets, or default signature
     * @param description      human-readable explanation or value preview
     * @param deprecatedReason non-empty deprecation notice when deprecated; empty otherwise
     * @param offset           start UTF-16 offset in the document text, inclusive
     * @param end              end UTF-16 offset in the document text, exclusive
     */
    public record Hover(Kind kind, String title, String signature, String description, String deprecatedReason,
                        int offset, int end) {

        /**
         * @throws NullPointerException     if any object component is {@code null}
         * @throws IllegalArgumentException if {@code [offset, end)} is not a valid range
         */
        public Hover {
            Objects.requireNonNull(kind, "kind");
            Objects.requireNonNull(title, "title");
            Objects.requireNonNull(signature, "signature");
            Objects.requireNonNull(description, "description");
            Objects.requireNonNull(deprecatedReason, "deprecatedReason");
            if (offset < 0 || end < offset) {
                throw new IllegalArgumentException("Not a range: " + offset + ".." + end);
            }
        }

        /**
         * @return whether this element is deprecated
         */
        public boolean deprecated() {
            return !deprecatedReason.isEmpty();
        }

        /**
         * @return formatted Markdown summary suitable for LSP and editor popups
         */
        public String markdown() {
            StringBuilder out = new StringBuilder();
            out.append("```gherkin\n").append(signature.isEmpty() ? title : signature).append("\n```");
            if (deprecated()) {
                out.append("\n\n**Deprecated:** ").append(deprecatedReason);
            }
            if (!description.isEmpty()) {
                out.append("\n\n").append(description);
            }
            return out.toString();
        }
    }

    private Hovers() {}

    /**
     * Resolves hover documentation at {@code offset} in {@code tree}.
     *
     * @param language configured language rules, tag types, value syntax and variables
     * @param tree     parsed syntax tree
     * @param offset   0-based UTF-16 offset
     * @return hover information, or empty when nothing at {@code offset} has documentation or it is outside the text
     */
    public static Optional<Hover> at(GherkinLanguage language, SyntaxTree tree, int offset) {
        Objects.requireNonNull(language, "language");
        Objects.requireNonNull(tree, "tree");
        String text = tree.text();
        if (text.isEmpty() || offset < 0 || offset > text.length()) {
            return Optional.empty();
        }

        // 1. Tags, tag attribute names, and enum constant values
        if (offset < text.length()) {
            Optional<Hover> direct = tagHoverAt(language, tree, offset, offset);
            if (direct.isPresent()) {
                return direct;
            }
        }
        if (offset > 0) {
            Optional<Hover> boundary = tagHoverAt(language, tree, offset, offset - 1);
            if (boundary.isPresent()) {
                return boundary;
            }
        }

        // 2. Placeholders (${...}) and expressions (#{...})
        Optional<Hover> valueHover = valueHoverAt(language, tree, offset);
        if (valueHover.isPresent()) {
            return valueHover;
        }

        // 3. Scenario Outline <parameter> or Examples column header
        Optional<Hover> outlineHover = outlineHoverAt(tree, offset);
        if (outlineHover.isPresent()) {
            return outlineHover;
        }

        // 4. Matched step definition
        return stepHoverAt(language, tree, offset);
    }

    private static Optional<Hover> tagHoverAt(GherkinLanguage language, SyntaxTree tree, int cursor, int probe) {
        SyntaxToken token = tree.tokenAt(probe);
        if (token == null || cursor < token.offset() || cursor > token.end()) {
            return Optional.empty();
        }
        if (token.kind() != TokenKind.TAG && token.kind() != TokenKind.WORD) {
            return Optional.empty();
        }
        List<SyntaxNode> path = tree.nodesAt(probe);
        SyntaxNode container = null;
        SyntaxNode attrNode = null;
        for (int i = path.size() - 1; i >= 0; i--) {
            SyntaxNode node = path.get(i);
            if (node.kind() == NodeKind.ATTRIBUTE && attrNode == null) {
                attrNode = node;
            } else if (node.kind() == NodeKind.TAG || node.kind() == NodeKind.OBJECT) {
                container = node;
                break;
            }
        }
        if (container == null) {
            return Optional.empty();
        }
        if (token.kind() == TokenKind.TAG) {
            SyntaxToken nameToken = container.kind() == NodeKind.TAG ? container.token(TokenKind.TAG) : null;
            if (nameToken == null || nameToken.offset() != token.offset()) {
                return Optional.empty();
            }
            Optional<TagType> typeOpt = language.tagType(token.text());
            if (typeOpt.isEmpty()) {
                return Optional.empty();
            }
            TagType type = typeOpt.get();
            return Optional.of(new Hover(
                    Kind.TAG,
                    "@" + type.name(),
                    TagCompletions.tagSignature(type),
                    type.description(),
                    type.deprecatedReason(),
                    token.offset(),
                    token.end()));
        }

        // TokenKind.WORD inside tag/object container: attribute key or enum constant value
        Optional<TagType> typeOpt;
        if (container.kind() == NodeKind.OBJECT) {
            typeOpt = TagCompletions.resolveObjectTagType(language, tree, container);
        } else {
            SyntaxToken tagNameToken = container.token(TokenKind.TAG);
            typeOpt = tagNameToken != null ? language.tagType(tagNameToken.text()) : Optional.empty();
        }
        if (typeOpt.isEmpty()) {
            return Optional.empty();
        }
        TagType type = typeOpt.get();
        if (attrNode != null) {
            SyntaxToken keyToken = attrNode.token(TokenKind.WORD);
            if (keyToken != null && keyToken.offset() == token.offset() && keyToken.end() == token.end()) {
                Optional<TagAttribute> attrOpt = TagCompletions.findAttribute(type, keyToken.text());
                if (attrOpt.isEmpty()) {
                    return Optional.empty();
                }
                TagAttribute attr = attrOpt.get();
                return Optional.of(new Hover(
                        Kind.ATTRIBUTE,
                        "@" + type.name() + "." + attr.name(),
                        TagCompletions.attributeSignature(attr),
                        TagCompletions.attributeDocumentation(type, attr),
                        type.deprecatedReason(),
                        token.offset(),
                        token.end()));
            }
        }
        String attrName = "value";
        if (attrNode != null) {
            SyntaxToken keyToken = attrNode.token(TokenKind.WORD);
            if (keyToken != null) {
                attrName = keyToken.text();
            }
        }
        Optional<TagAttribute> attrOpt = TagCompletions.findAttribute(type, attrName);
        if (attrOpt.isPresent() && attrOpt.get().type().kind() == AttributeType.Kind.ENUM
                && attrOpt.get().type().constants().contains(token.text())) {
            TagAttribute attr = attrOpt.get();
            return Optional.of(new Hover(
                    Kind.ATTRIBUTE,
                    attr.type().name() + "." + token.text(),
                    "Enum constant for @" + type.name() + "." + attr.name(),
                    "Allowed values: " + String.join(", ", attr.type().constants()),
                    type.deprecatedReason(),
                    token.offset(),
                    token.end()));
        }
        return Optional.empty();
    }

    private static Optional<Hover> valueHoverAt(GherkinLanguage language, SyntaxTree tree, int cursor) {
        ValueSpan matched = null;
        for (ValueSpan span : language.values(tree)) {
            if (span.start() <= cursor && cursor <= span.end()) {
                if (matched == null || (span.end() - span.start()) < (matched.end() - matched.start())) {
                    matched = span;
                }
            }
        }
        if (matched == null) {
            return Optional.empty();
        }
        ValueSyntax syntax = language.valueSyntax();
        String source = tree.text();
        if (matched.kind() == ValueSpan.Kind.PLACEHOLDER) {
            String key = matched.key(syntax);
            GherkinLanguage.KnownVariable var = findVariable(language, key);
            if (var == null) {
                return Optional.empty();
            }
            return Optional.of(new Hover(
                    Kind.VARIABLE,
                    source.substring(matched.start(), matched.end()),
                    (var.builtIn() ? "Built-in variable `" : "Project variable `") + var.name() + "`",
                    var.description(),
                    "",
                    matched.start(),
                    matched.end()));
        }

        GherkinLanguage.KnownVariable var = findExpressionVariable(language, matched, syntax, cursor);
        if (var == null) {
            return Optional.empty();
        }
        return Optional.of(new Hover(
                Kind.VARIABLE,
                "#" + var.name(),
                var.builtIn() ? "Built-in expression variable" : "Project expression variable",
                var.description(),
                "",
                matched.start(),
                matched.end()));
    }

    private static GherkinLanguage.@Nullable KnownVariable findVariable(GherkinLanguage language, String name) {
        for (GherkinLanguage.KnownVariable var : language.variables()) {
            if (var.name().equals(name)) {
                return var;
            }
        }
        String lower = name.toLowerCase(Locale.ROOT);
        for (GherkinLanguage.KnownVariable var : language.variables()) {
            if (var.name().toLowerCase(Locale.ROOT).equals(lower)) {
                return var;
            }
        }
        int dot = name.indexOf('.');
        if (dot > 0) {
            String root = name.substring(0, dot);
            for (GherkinLanguage.KnownVariable var : language.variables()) {
                if (var.name().equals(root)) {
                    return var;
                }
            }
        }
        return null;
    }

    private static GherkinLanguage.@Nullable KnownVariable findExpressionVariable(
            GherkinLanguage language, ValueSpan span, ValueSyntax syntax, int cursor) {
        ValueSyntax.Delimiters exprDelims = syntax.expression();
        int openLen = exprDelims != null ? exprDelims.open().length() : 0;
        String body = span.body();
        GherkinLanguage.KnownVariable firstFound = null;
        int i = 0;
        while (i < body.length()) {
            if (body.charAt(i) == '#') {
                int start = i + 1;
                int end = start;
                while (end < body.length() && isExprVarChar(body.charAt(end))) {
                    end++;
                }
                if (end > start) {
                    String name = body.substring(start, end);
                    GherkinLanguage.KnownVariable found = findVariable(language, name);
                    if (found != null) {
                        int docStart = span.start() + openLen + i;
                        int docEnd = span.start() + openLen + end;
                        if (docStart <= cursor && cursor <= docEnd) {
                            return found;
                        }
                        if (firstFound == null) {
                            firstFound = found;
                        }
                    }
                }
                i = end;
            } else {
                i++;
            }
        }
        return firstFound;
    }

    private static boolean isExprVarChar(char c) {
        return Character.isLetterOrDigit(c) || c == '_' || c == '.' || c == '-';
    }

    private static Optional<Hover> outlineHoverAt(SyntaxTree tree, int cursor) {
        Optional<SyntaxNode> outlineOpt = ScenarioOutlines.at(tree, cursor);
        if (outlineOpt.isEmpty()) {
            return Optional.empty();
        }
        SyntaxNode outline = outlineOpt.get();
        for (OutlineParameter parameter : ScenarioOutlines.parameters(tree, outline)) {
            if (parameter.offset() <= cursor && cursor <= parameter.end()) {
                return Optional.of(new Hover(
                        Kind.PARAMETER,
                        "<" + parameter.name() + ">",
                        "Scenario Outline parameter",
                        Completions.previewColumnValues(tree, outline, parameter.name()),
                        "",
                        parameter.offset(),
                        parameter.end()));
            }
        }
        for (ScenarioOutlines.Column column : ScenarioOutlines.columns(tree, outline)) {
            if (column.offset() <= cursor && cursor <= column.end()) {
                return Optional.of(new Hover(
                        Kind.PARAMETER,
                        column.name(),
                        "Examples column",
                        Completions.previewColumnValues(tree, outline, column.name()),
                        "",
                        column.offset(),
                        column.end()));
            }
        }
        return Optional.empty();
    }

    private static Optional<Hover> stepHoverAt(GherkinLanguage language, SyntaxTree tree, int cursor) {
        if (language.stepTypes().isEmpty() || tree.text().isEmpty()) {
            return Optional.empty();
        }
        int probe = Math.min(cursor, tree.text().length() - 1);
        Optional<Hover> direct = stepHoverAtProbe(language, tree, cursor, probe);
        if (direct.isPresent()) {
            return direct;
        }
        if (cursor > 0 && cursor - 1 != probe) {
            return stepHoverAtProbe(language, tree, cursor, cursor - 1);
        }
        return Optional.empty();
    }

    private static Optional<Hover> stepHoverAtProbe(GherkinLanguage language, SyntaxTree tree, int cursor, int probe) {
        SyntaxNode stepNode = null;
        for (SyntaxNode node : tree.nodesAt(probe)) {
            if (node.kind() == NodeKind.STEP) {
                stepNode = node;
            }
        }
        if (stepNode == null) {
            return Optional.empty();
        }
        SyntaxToken stepText = stepNode.token(TokenKind.STEP_TEXT);
        if (stepText == null) {
            return Optional.empty();
        }
        SyntaxToken kw = stepNode.keyword();
        int rangeStart = kw != null ? kw.offset() : stepText.offset();
        if (cursor < rangeStart || cursor > stepText.end()) {
            return Optional.empty();
        }
        Optional<StepMatcher.Match> matchOpt = language.matchStep(tree, stepNode);
        if (matchOpt.isEmpty()) {
            return Optional.empty();
        }
        StepMatcher.Match match = matchOpt.get();
        StepType stepType = match.stepType();
        String signature = stepSignature(stepType);
        String description = stepDescription(stepType, match, tree.text());
        Optional<Hover> value = valueOfStepAt(language, match, cursor, signature, description);
        if (value.isPresent()) {
            return value;
        }
        return Optional.of(new Hover(
                Kind.STEP,
                stepType.pattern(),
                signature,
                description,
                stepType.deprecatedReason(),
                stepText.offset(),
                stepText.end()));
    }

    /**
     * The hover on a step's value under {@code cursor}: its parameter type, the regular expressions that type accepts,
     * its description, and a sample, so the value's format is known before it is wrong; then the step's own
     * {@code stepSignature} and {@code stepDescription}, which hovering the value does not hide.
     */
    private static Optional<Hover> valueOfStepAt(GherkinLanguage language, StepMatcher.Match match, int cursor,
                                                 String stepSignature, String stepDescription) {
        if (match.stepType().patternKind() != StepType.PatternKind.EXPRESSION) {
            return Optional.empty();
        }
        List<StepMatcher.Argument> arguments = match.arguments();
        for (int i = 0; i < arguments.size(); i++) {
            StepMatcher.Span text = arguments.get(i).text();
            if (text == null || cursor < text.offset() || cursor >= text.end()) {
                continue;
            }
            List<String> placeholders;
            try {
                placeholders = StepMatcher.captures(match.stepType(), language.parameterTypes());
            } catch (IllegalArgumentException e) {
                return Optional.empty();
            }
            if (i >= placeholders.size()) {
                return Optional.empty();
            }
            for (ParameterTypeSchema parameterType : language.parameterTypes()) {
                if (!parameterType.placeholder().equals(placeholders.get(i))) {
                    continue;
                }
                StringBuilder description = new StringBuilder(parameterType.description());
                if (!description.isEmpty()) {
                    description.append("\n\n");
                }
                description.append("Matches ").append(String.join(" or ", parameterType.regexps()));
                String sample = StepTemplates.sample(parameterType);
                if (sample != null) {
                    description.append(", such as ").append(sample);
                }
                description.append("\n\nIn step ").append(stepSignature);
                if (!stepDescription.isEmpty()) {
                    description.append("\n\n").append(stepDescription);
                }
                return Optional.of(new Hover(Kind.PARAMETER, parameterType.placeholder(),
                        arguments.get(i).name() + ": " + parameterType.placeholder(), description.toString(), "",
                        text.offset(), text.end()));
            }
            return Optional.empty();
        }
        return Optional.empty();
    }

    private static String stepSignature(StepType stepType) {
        StringBuilder out = new StringBuilder();
        out.append(stepType.kind().name()).append(": ").append(stepType.pattern());
        switch (stepType.argument()) {
            case DATA_TABLE -> out.append(" [DataTable]");
            case DOC_STRING -> out.append(" [DocString]");
            case NONE, ANY -> {
                // no extra marker
            }
        }
        return out.toString();
    }

    private static String stepDescription(StepType stepType, StepMatcher.Match match, String text) {
        StringBuilder out = new StringBuilder();
        if (!stepType.description().isEmpty()) {
            out.append(stepType.description());
        }
        List<StepMatcher.Argument> args = match.arguments();
        if (!args.isEmpty()) {
            if (!out.isEmpty()) {
                out.append("\n\n");
            }
            out.append("Parameters: ");
            for (int i = 0; i < args.size(); i++) {
                if (i > 0) {
                    out.append(", ");
                }
                StepMatcher.Argument arg = args.get(i);
                out.append(arg.name());
                if (!arg.type().isEmpty()) {
                    out.append(": ").append(arg.type());
                }
                StepMatcher.Span value = arg.value();
                if (value == null) {
                    out.append(" (not given)");
                } else {
                    out.append(" = ").append(text, value.offset(), value.end());
                }
            }
        }
        return out.toString();
    }
}
