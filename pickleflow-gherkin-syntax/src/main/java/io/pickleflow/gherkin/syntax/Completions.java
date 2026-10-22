package io.pickleflow.gherkin.syntax;

import io.pickleflow.gherkin.model.ValueSyntax;
import io.pickleflow.gherkin.model.StepKeyword;
import io.pickleflow.gherkin.model.dialect.GherkinDialect;
import io.pickleflow.gherkin.model.step.StepType;
import io.pickleflow.gherkin.model.tag.AttributeType;
import io.pickleflow.gherkin.model.tag.MetaTarget;
import io.pickleflow.gherkin.model.tag.TagAttribute;
import io.pickleflow.gherkin.model.tag.TagType;
import io.pickleflow.gherkin.syntax.tag.TagContext;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * Shared editor completions for Extended Gherkin: {@code @Meta} tag names (filtered by target element and
 * repeatability), tag attributes (including {@code @AliasFor}), enum/boolean/nested-tag values, Scenario Outline
 * {@code <column>} parameters, {@code ${...}}/{@code #{...}} variables, DocString content types, file directives, and
 * active dialect keywords at line start.
 *
 * @since 1.0.0
 */
public final class Completions {

    /** What kind of construct a completion item inserts. */
    public enum Kind {
        TAG,
        ATTRIBUTE,
        VALUE,
        PARAMETER,
        VARIABLE,
        DIRECTIVE,
        KEYWORD,
        DOCSTRING_TYPE,
        STEP
    }

    /**
     * One completion candidate with its replacement range {@code [offset, end)}.
     *
     * @param kind          item kind
     * @param label         short text displayed in the completion menu
     * @param insertText    text spliced into {@code [offset, end)}
     * @param detail        compact type or context summary
     * @param documentation longer explanation, if any
     * @param deprecated    whether the suggested item is deprecated
     * @param offset        start UTF-16 offset of the text replaced by {@code insertText}, inclusive
     * @param end           end UTF-16 offset of the text replaced by {@code insertText}, exclusive
     */
    public record Item(Kind kind, String label, String insertText, String detail, String documentation,
                       boolean deprecated, int offset, int end) {

        /**
         * @throws NullPointerException     if any object component is {@code null}
         * @throws IllegalArgumentException if {@code [offset, end)} is not a valid range
         */
        public Item {
            Objects.requireNonNull(kind, "kind");
            Objects.requireNonNull(label, "label");
            Objects.requireNonNull(insertText, "insertText");
            Objects.requireNonNull(detail, "detail");
            Objects.requireNonNull(documentation, "documentation");
            if (offset < 0 || end < offset) {
                throw new IllegalArgumentException("Not a range: " + offset + ".." + end);
            }
        }

        /**
         * @return the {@link TextEdit} applying this completion
         */
        public TextEdit textEdit() {
            return TextEdit.replace(offset, end, insertText);
        }
    }

    private Completions() {}

    /**
     * Computes completion candidates at {@code offset} in {@code tree}.
     *
     * @param language configured language rules, tags, dialects, DocString types, value syntax and variables
     * @param tree     parsed syntax tree
     * @param offset   0-based UTF-16 cursor offset
     * @return completion candidates in display order
     */
    public static List<Item> at(GherkinLanguage language, SyntaxTree tree, int offset) {
        Objects.requireNonNull(language, "language");
        Objects.requireNonNull(tree, "tree");
        String text = tree.text();
        int cursor = Math.max(0, Math.min(offset, text.length()));
        int line = tree.line(cursor);
        int lineStart = tree.lineStart(line);
        int lineEnd = lineEndOffset(text, lineStart);

        // 1. Placeholders and expressions (${...} / #{...}) can sit inside steps, names, tables, DocStrings, and tags
        List<Item> valueItems = completeValueExpression(language, tree, text, lineStart, lineEnd, cursor);
        if (!valueItems.isEmpty()) {
            return List.copyOf(valueItems);
        }

        // 2. Inside a tag (@Name, attributes, values, nested tags)
        Optional<TagContext> tagContext = TagContext.at(tree, cursor);
        if (tagContext.isPresent()) {
            return List.copyOf(completeTag(language, tree, tagContext.get(), cursor));
        }

        // 3. Scenario Outline <parameter>
        List<Item> parameterItems = completeOutlineParameter(tree, text, lineStart, lineEnd, cursor);
        if (!parameterItems.isEmpty()) {
            return List.copyOf(parameterItems);
        }

        // 4. DocString opening fence content type ("""json / ```sql)
        List<Item> docStringItems = completeDocStringType(language, tree, text, lineStart, lineEnd, cursor);
        if (!docStringItems.isEmpty()) {
            return List.copyOf(docStringItems);
        }

        // 5. File header directives (# extended: true / # language: xx)
        List<Item> directiveItems = completeDirectives(language, tree, text, lineStart, lineEnd, cursor);
        if (!directiveItems.isEmpty()) {
            return List.copyOf(directiveItems);
        }

        // 6. Step definitions on a step line after its step keyword
        List<Item> stepItems = completeSteps(language, tree, text, line, lineStart, cursor);
        if (!stepItems.isEmpty()) {
            return List.copyOf(stepItems);
        }

        // 7. Active dialect keywords at line start
        return List.copyOf(completeKeywords(language, tree, text, lineStart, cursor));
    }

    // ------------------------------------------------------------------------------------------------
    // Tags
    // ------------------------------------------------------------------------------------------------

    private static List<Item> completeTag(GherkinLanguage language, SyntaxTree tree, TagContext context, int cursor) {
        return switch (context.place()) {
            case NAME -> completeTagNames(language, tree, context, cursor);
            case ATTRIBUTE_NAME -> completeTagAttributes(language, tree, context, cursor);
            case VALUE -> completeTagValues(language, tree, context, cursor);
        };
    }

    private static List<Item> completeTagNames(GherkinLanguage language, SyntaxTree tree, TagContext context,
                                               int cursor) {
        SyntaxNode tagNode = context.tag();
        SyntaxToken nameToken = tagNode.token(TokenKind.TAG);
        if (nameToken == null) {
            return List.of();
        }
        int replaceStart = Math.min(nameToken.offset(), cursor);
        String prefix = context.prefix();
        String lowerPrefix = prefix.toLowerCase(Locale.ROOT);
        boolean parenFollows = hasParenAfter(tree.text(), nameToken.end());

        @Nullable MetaTarget target = targetForTag(tree, tagNode);
        Set<String> existingNonRepeatable = existingTagNamesOnTarget(language, tree, tagNode);

        List<Item> items = new ArrayList<>();
        for (TagType type : language.tagTypes()) {
            if (target != null && !type.targets().isEmpty() && !type.targets().contains(target)) {
                continue;
            }
            if (!type.repeatable() && existingNonRepeatable.contains(type.name().toLowerCase(Locale.ROOT))) {
                continue;
            }
            addMatchingTagTypeItems(type, lowerPrefix, replaceStart, cursor, parenFollows, items);
        }
        return items;
    }

    private static void addMatchingTagTypeItems(TagType type, String lowerPrefix, int replaceStart, int cursor,
                                                boolean parenFollows, List<Item> items) {
        String signature = tagSignature(type);
        String doc = tagDocumentation(type);
        if (lowerPrefix.isEmpty() || type.name().toLowerCase(Locale.ROOT).startsWith(lowerPrefix)) {
            String insert = tagInsertText(type, type.name(), parenFollows);
            items.add(new Item(Kind.TAG, "@" + type.name(), insert, signature, doc, type.deprecated(),
                    replaceStart, cursor));
            return;
        }
        for (String alias : type.aliases()) {
            if (alias.toLowerCase(Locale.ROOT).startsWith(lowerPrefix)) {
                String insert = tagInsertText(type, alias, parenFollows);
                items.add(new Item(Kind.TAG, "@" + alias, insert,
                        signature + " (alias for @" + type.name() + ")", doc, type.deprecated(), replaceStart, cursor));
            }
        }
    }

    private static List<Item> completeTagAttributes(GherkinLanguage language, SyntaxTree tree, TagContext context,
                                                    int cursor) {
        Optional<TagType> typeOpt = resolveContextTagType(language, tree, context);
        if (typeOpt.isEmpty()) {
            return List.of();
        }
        TagType type = typeOpt.get();
        String prefix = context.prefix();
        String lowerPrefix = prefix.toLowerCase(Locale.ROOT);
        int replaceStart = Math.max(0, cursor - prefix.length());

        Set<String> satisfied = new HashSet<>(context.given());
        for (TagAttribute attr : type.attributes()) {
            if (satisfied.contains(attr.name()) || attr.aliases().stream().anyMatch(satisfied::contains)) {
                satisfied.add(attr.name());
                satisfied.addAll(attr.aliases());
            }
        }

        List<Item> items = new ArrayList<>();
        for (TagAttribute attr : type.attributes()) {
            if (satisfied.contains(attr.name())) {
                continue;
            }
            if (lowerPrefix.isEmpty() || attr.name().toLowerCase(Locale.ROOT).startsWith(lowerPrefix)) {
                items.add(new Item(
                        Kind.ATTRIBUTE,
                        attr.name(),
                        attr.name() + " = ",
                        attributeSignature(attr),
                        attributeDocumentation(type, attr),
                        type.deprecated(),
                        replaceStart,
                        cursor));
            }
        }

        // Single-argument shorthand: @Severity(|) can directly accept enum/boolean/nested object values of "value"
        if (context.given().isEmpty()) {
            findAttribute(type, "value").ifPresent(valueAttr ->
                    addAttributeValueItems(type, valueAttr, prefix, replaceStart, cursor, items));
        }
        return items;
    }

    private static List<Item> completeTagValues(GherkinLanguage language, SyntaxTree tree, TagContext context,
                                                int cursor) {
        String attrName = context.attribute();
        if (attrName == null) {
            return List.of();
        }
        Optional<TagType> typeOpt = resolveContextTagType(language, tree, context);
        if (typeOpt.isEmpty()) {
            return List.of();
        }
        TagType type = typeOpt.get();
        Optional<TagAttribute> attrOpt = findAttribute(type, attrName);
        if (attrOpt.isEmpty()) {
            return List.of();
        }
        String prefix = context.prefix();
        int replaceStart = Math.max(0, cursor - prefix.length());
        List<Item> items = new ArrayList<>();
        addAttributeValueItems(type, attrOpt.get(), prefix, replaceStart, cursor, items);
        return items;
    }

    private static void addAttributeValueItems(TagType tagType, TagAttribute attr, String prefix, int replaceStart,
                                               int cursor, List<Item> items) {
        AttributeType type = attr.type();
        String lowerPrefix = prefix.toLowerCase(Locale.ROOT);
        switch (type.kind()) {
            case ENUM -> {
                for (String constant : type.constants()) {
                    if (lowerPrefix.isEmpty() || constant.toLowerCase(Locale.ROOT).startsWith(lowerPrefix)) {
                        items.add(new Item(
                                Kind.VALUE,
                                constant,
                                constant,
                                type.name() + " (enum constant for @" + tagType.name() + "." + attr.name() + ")",
                                "Allowed enum constants: " + String.join(", ", type.constants()),
                                tagType.deprecated(),
                                replaceStart,
                                cursor));
                    }
                }
            }
            case BOOLEAN -> {
                for (String bool : List.of("true", "false")) {
                    if (lowerPrefix.isEmpty() || bool.startsWith(lowerPrefix)) {
                        items.add(new Item(
                                Kind.VALUE,
                                bool,
                                bool,
                                "boolean for @" + tagType.name() + "." + attr.name(),
                                attributeDocumentation(tagType, attr),
                                tagType.deprecated(),
                                replaceStart,
                                cursor));
                    }
                }
            }
            case TAG -> {
                TagType nested = type.nested();
                if (nested != null && (lowerPrefix.isEmpty() || "{".startsWith(lowerPrefix))) {
                    String label = nested.attributes().isEmpty() ? "{}" : "{ ... }";
                    items.add(new Item(
                            Kind.VALUE,
                            label,
                            objectInsertText(nested),
                            objectSignature(nested),
                            tagDocumentation(nested),
                            nested.deprecated(),
                            replaceStart,
                            cursor));
                }
            }
            default -> {
                // no static fixed candidates for free-form strings, numbers or classes
            }
        }
    }

    private static Optional<TagType> resolveContextTagType(GherkinLanguage language, SyntaxTree tree,
                                                           TagContext context) {
        return context.tag().kind() == NodeKind.OBJECT
                ? resolveObjectTagType(language, tree, context.tag())
                : language.tagType(context.name());
    }

    static Optional<TagType> resolveObjectTagType(GherkinLanguage language, SyntaxTree tree, SyntaxNode objectNode) {
        if (tree.text().isEmpty()) {
            return Optional.empty();
        }
        List<SyntaxNode> path = tree.nodesAt(Math.min(objectNode.offset(), tree.text().length() - 1));
        int selfIdx = -1;
        for (int i = path.size() - 1; i >= 0; i--) {
            if (path.get(i) == objectNode) {
                selfIdx = i;
                break;
            }
        }
        int searchFrom = selfIdx > 0 ? selfIdx - 1 : path.size() - 1;
        SyntaxNode outerContainer = null;
        SyntaxNode attrNode = null;
        for (int i = searchFrom; i >= 0; i--) {
            SyntaxNode node = path.get(i);
            if (node.kind() == NodeKind.ATTRIBUTE && attrNode == null) {
                attrNode = node;
            } else if ((node.kind() == NodeKind.TAG || node.kind() == NodeKind.OBJECT) && node != objectNode) {
                outerContainer = node;
                break;
            }
        }
        if (outerContainer == null) {
            return Optional.empty();
        }
        Optional<TagType> outerType;
        if (outerContainer.kind() == NodeKind.OBJECT) {
            outerType = resolveObjectTagType(language, tree, outerContainer);
        } else {
            SyntaxToken outerToken = outerContainer.token(TokenKind.TAG);
            outerType = outerToken != null ? language.tagType(outerToken.text()) : Optional.empty();
        }
        if (outerType.isEmpty()) {
            return Optional.empty();
        }
        String attrName = "value";
        if (attrNode != null) {
            SyntaxToken key = attrNode.token(TokenKind.WORD);
            if (key != null) {
                attrName = key.text();
            }
        }
        Optional<TagAttribute> attr = findAttribute(outerType.get(), attrName);
        if (attr.isEmpty() || attr.get().type().kind() != AttributeType.Kind.TAG) {
            return Optional.empty();
        }
        return Optional.ofNullable(attr.get().type().nested());
    }

    static Optional<TagAttribute> findAttribute(TagType type, String name) {
        Optional<TagAttribute> direct = type.attribute(name);
        if (direct.isPresent()) {
            return direct;
        }
        for (TagAttribute candidate : type.attributes()) {
            if (candidate.aliases().contains(name)) {
                return Optional.of(candidate);
            }
        }
        return Optional.empty();
    }

    static @Nullable MetaTarget targetForTag(SyntaxTree tree, SyntaxNode tagNode) {
        List<SyntaxNode> path = tree.nodesAt(Math.min(tagNode.offset(), Math.max(0, tree.text().length() - 1)));
        for (int i = path.size() - 1; i >= 0; i--) {
            MetaTarget fromNode = metaTargetOf(path.get(i).kind());
            if (fromNode != null) {
                return fromNode;
            }
        }
        // In broken files, a tag before a header keyword can sit inside ERROR or FILE; peek forward in tokens.
        SyntaxNode root = tree.root();
        return nextHeaderTargetAfter(root, tagNode.end());
    }

    private static @Nullable MetaTarget metaTargetOf(NodeKind kind) {
        return switch (kind) {
            case FEATURE -> MetaTarget.FEATURE;
            case RULE -> MetaTarget.RULE;
            case SCENARIO -> MetaTarget.SCENARIO;
            case EXAMPLES -> MetaTarget.EXAMPLES;
            default -> null;
        };
    }

    private static @Nullable MetaTarget nextHeaderTargetAfter(SyntaxNode node, int afterOffset) {
        for (SyntaxElement child : node.rawChildren()) {
            if (child.end() <= afterOffset) {
                continue;
            }
            if (child instanceof SyntaxToken token) {
                TokenKind kind = token.kind();
                if (kind == TokenKind.FEATURE_KEYWORD) {
                    return MetaTarget.FEATURE;
                }
                if (kind == TokenKind.RULE_KEYWORD) {
                    return MetaTarget.RULE;
                }
                if (kind == TokenKind.SCENARIO_KEYWORD || kind == TokenKind.SCENARIO_OUTLINE_KEYWORD) {
                    return MetaTarget.SCENARIO;
                }
                if (kind == TokenKind.EXAMPLES_KEYWORD) {
                    return MetaTarget.EXAMPLES;
                }
                if (!kind.isTrivia() && !kind.isTagSyntax()) {
                    return null;
                }
            } else if (child instanceof SyntaxNode inner) {
                MetaTarget fromKind = metaTargetOf(inner.kind());
                if (fromKind != null && inner.offset() >= afterOffset) {
                    return fromKind;
                }
                MetaTarget nested = nextHeaderTargetAfter(inner, afterOffset);
                if (nested != null) {
                    return nested;
                }
            }
        }
        return null;
    }

    static Set<String> existingTagNamesOnTarget(GherkinLanguage language, SyntaxTree tree, SyntaxNode self) {
        List<SyntaxNode> path = tree.nodesAt(Math.min(self.offset(), Math.max(0, tree.text().length() - 1)));
        SyntaxNode holder = null;
        for (int i = path.size() - 1; i >= 0; i--) {
            NodeKind kind = path.get(i).kind();
            if (kind == NodeKind.FEATURE || kind == NodeKind.RULE || kind == NodeKind.SCENARIO
                    || kind == NodeKind.EXAMPLES) {
                holder = path.get(i);
                break;
            }
        }
        if (holder == null) {
            return Set.of();
        }
        Set<String> names = new HashSet<>();
        for (SyntaxNode block : holder.nodes(NodeKind.TAGS)) {
            for (SyntaxNode tagNode : block.nodes(NodeKind.TAG)) {
                if (tagNode == self) {
                    continue;
                }
                SyntaxToken tok = tagNode.token(TokenKind.TAG);
                if (tok == null) {
                    continue;
                }
                String raw = tok.text().startsWith("@") ? tok.text().substring(1) : tok.text();
                language.tagType(raw).ifPresentOrElse(
                        found -> names.add(found.name().toLowerCase(Locale.ROOT)),
                        () -> names.add(raw.toLowerCase(Locale.ROOT)));
            }
        }
        return names;
    }

    private static boolean hasParenAfter(String text, int offset) {
        int i = offset;
        while (i < text.length() && (text.charAt(i) == ' ' || text.charAt(i) == '\t')) {
            i++;
        }
        return i < text.length() && text.charAt(i) == '(';
    }

    private static String tagInsertText(TagType type, String writtenName, boolean parenFollows) {
        if (parenFollows) {
            return "@" + writtenName;
        }
        List<TagAttribute> required = requiredAttributes(type);
        if (required.isEmpty()) {
            return "@" + writtenName;
        }
        if (required.size() == 1 && !"value".equals(required.get(0).name())) {
            return "@" + writtenName + "(" + required.get(0).name() + " = ";
        }
        return "@" + writtenName + "(";
    }

    private static String objectInsertText(TagType type) {
        if (type.attributes().isEmpty()) {
            return "{}";
        }
        List<TagAttribute> required = requiredAttributes(type);
        if (required.size() == 1 && !"value".equals(required.get(0).name())) {
            return "{ " + required.get(0).name() + " = ";
        }
        return "{ ";
    }

    private static List<TagAttribute> requiredAttributes(TagType type) {
        List<TagAttribute> required = new ArrayList<>();
        for (TagAttribute attr : type.attributes()) {
            if (attr.required()) {
                required.add(attr);
            }
        }
        return required;
    }

    static String tagSignature(TagType type) {
        StringBuilder out = new StringBuilder("@").append(type.name());
        List<TagAttribute> attrs = type.attributes();
        if (!attrs.isEmpty()) {
            out.append('(');
            appendAttributesSignature(out, attrs);
            out.append(')');
        }
        if (!type.targets().isEmpty()) {
            out.append(" [");
            for (int i = 0; i < type.targets().size(); i++) {
                if (i > 0) {
                    out.append(", ");
                }
                out.append(type.targets().get(i).name());
            }
            out.append(']');
        }
        return out.toString();
    }

    static String objectSignature(TagType type) {
        List<TagAttribute> attrs = type.attributes();
        if (attrs.isEmpty()) {
            return type.name() + " {}";
        }
        StringBuilder out = new StringBuilder(type.name()).append(" { ");
        appendAttributesSignature(out, attrs);
        return out.append(" }").toString();
    }

    private static void appendAttributesSignature(StringBuilder out, List<TagAttribute> attrs) {
        for (int i = 0; i < attrs.size(); i++) {
            if (i > 0) {
                out.append(", ");
            }
            TagAttribute attr = attrs.get(i);
            out.append(attr.name()).append(": ").append(attr.type().written());
            if (!attr.required()) {
                out.append(" = ").append(formatDefault(attr.defaultValue()));
            }
        }
    }

    static String tagDocumentation(TagType type) {
        if (!type.deprecated()) {
            return type.description();
        }
        if (type.description().isEmpty()) {
            return "Deprecated: " + type.deprecatedReason();
        }
        return type.description() + "\n\nDeprecated: " + type.deprecatedReason();
    }

    static String attributeSignature(TagAttribute attr) {
        return attr.type().written() + (attr.required() ? " (required)" : " = " + formatDefault(attr.defaultValue()));
    }

    static String attributeDocumentation(TagType type, TagAttribute attr) {
        StringBuilder doc = new StringBuilder();
        doc.append(attr.required()
                ? "Required attribute"
                : "Optional attribute (default: `" + formatDefault(attr.defaultValue()) + "`)");
        doc.append(" of `@").append(type.name()).append("` (`").append(attr.type().written()).append("`).");
        if (!attr.aliases().isEmpty()) {
            doc.append("\nAliases: ").append(String.join(", ", attr.aliases()));
        }
        return doc.toString();
    }

    static String formatDefault(@Nullable Object value) {
        if (value == null) {
            return "";
        }
        if (value instanceof String str) {
            return "\"" + str + "\"";
        }
        if (value instanceof Character ch) {
            return "'" + ch + "'";
        }
        if (value instanceof List<?> list) {
            StringBuilder out = new StringBuilder("[");
            for (int i = 0; i < list.size(); i++) {
                if (i > 0) {
                    out.append(", ");
                }
                out.append(formatDefault(list.get(i)));
            }
            return out.append(']').toString();
        }
        return String.valueOf(value);
    }

    // ------------------------------------------------------------------------------------------------
    // Placeholders (${...}) and Expressions (#{...})
    // ------------------------------------------------------------------------------------------------

    private static List<Item> completeValueExpression(GherkinLanguage language, SyntaxTree tree, String text,
                                                      int lineStart, int lineEnd, int cursor) {
        if (cursor > lineStart) {
            SyntaxToken token = tree.tokenAt(cursor - 1);
            if (token != null && (token.kind() == TokenKind.COMMENT || token.kind() == TokenKind.DIRECTIVE)) {
                return List.of();
            }
        }
        ValueSyntax syntax = language.valueSyntax();
        ValueSyntax.Delimiters p = syntax.placeholder();
        ValueSyntax.Delimiters e = syntax.expression();
        if (p == null && e == null) {
            return List.of();
        }
        String defSep = syntax.placeholderDefault();

        // Small explicit stack avoids heap churn on 3,000-round RobustnessTest runs
        int capacity = 8;
        boolean[] frameIsExpr = new boolean[capacity];
        int[] frameOpen = new int[capacity];
        boolean[] frameDefault = new boolean[capacity];
        int[] frameBraces = new int[capacity];
        char[] frameQuote = new char[capacity];
        int top = -1;

        int pos = lineStart;
        while (pos < cursor) {
            if (top >= 0 && frameIsExpr[top]) {
                char q = frameQuote[top];
                char c = text.charAt(pos);
                if (q != 0) {
                    if (c == '\\' && pos + 1 < cursor) {
                        pos += 2;
                        continue;
                    }
                    if (c == q) {
                        frameQuote[top] = 0;
                    }
                    pos++;
                    continue;
                }
                if (c == '\'' || c == '"') {
                    frameQuote[top] = c;
                    pos++;
                    continue;
                }
                if (e != null && frameBraces[top] == 0
                        && pos + e.close().length() <= cursor && text.regionMatches(pos, e.close(), 0, e.close().length())) {
                    pos += e.close().length();
                    top--;
                    continue;
                }
                if (c == '{') {
                    frameBraces[top]++;
                } else if (c == '}' && frameBraces[top] > 0) {
                    frameBraces[top]--;
                }
                pos++;
                continue;
            }

            if (top >= 0 && !frameIsExpr[top] && p != null
                    && pos + p.close().length() <= cursor && text.regionMatches(pos, p.close(), 0, p.close().length())) {
                pos += p.close().length();
                top--;
                continue;
            }
            if (p != null && pos + p.open().length() <= cursor
                    && text.regionMatches(pos, p.open(), 0, p.open().length())) {
                top++;
                if (top == frameIsExpr.length) {
                    frameIsExpr = grow(frameIsExpr);
                    frameOpen = grow(frameOpen);
                    frameDefault = grow(frameDefault);
                    frameBraces = grow(frameBraces);
                    frameQuote = grow(frameQuote);
                }
                frameIsExpr[top] = false;
                frameOpen[top] = pos;
                frameDefault[top] = false;
                frameBraces[top] = 0;
                frameQuote[top] = 0;
                pos += p.open().length();
                continue;
            }
            if (e != null && pos + e.open().length() <= cursor
                    && text.regionMatches(pos, e.open(), 0, e.open().length())) {
                top++;
                if (top == frameIsExpr.length) {
                    frameIsExpr = grow(frameIsExpr);
                    frameOpen = grow(frameOpen);
                    frameDefault = grow(frameDefault);
                    frameBraces = grow(frameBraces);
                    frameQuote = grow(frameQuote);
                }
                frameIsExpr[top] = true;
                frameOpen[top] = pos;
                frameDefault[top] = false;
                frameBraces[top] = 0;
                frameQuote[top] = 0;
                pos += e.open().length();
                continue;
            }
            if (top >= 0 && !frameIsExpr[top] && !frameDefault[top] && p != null
                    && pos + defSep.length() <= cursor && text.regionMatches(pos, defSep, 0, defSep.length())) {
                frameDefault[top] = true;
                pos += defSep.length();
                continue;
            }
            pos++;
        }

        if (top < 0) {
            return List.of();
        }
        if (!frameIsExpr[top] && !frameDefault[top] && p != null) {
            int openPos = frameOpen[top];
            String typed = text.substring(openPos + p.open().length(), cursor);
            String lower = typed.toLowerCase(Locale.ROOT);
            int replaceEnd = cursor;
            while (replaceEnd < lineEnd && isVarChar(text.charAt(replaceEnd))) {
                replaceEnd++;
            }
            if (replaceEnd + p.close().length() <= lineEnd
                    && text.regionMatches(replaceEnd, p.close(), 0, p.close().length())) {
                replaceEnd += p.close().length();
            } else {
                replaceEnd = cursor;
            }
            List<Item> items = new ArrayList<>();
            for (GherkinLanguage.KnownVariable var : language.variables()) {
                if (lower.isEmpty() || var.name().toLowerCase(Locale.ROOT).startsWith(lower)) {
                    String full = p.open() + var.name() + p.close();
                    items.add(new Item(
                            Kind.VARIABLE,
                            full,
                            full,
                            var.builtIn() ? "Built-in variable" : "Project variable",
                            var.description(),
                            false,
                            openPos,
                            replaceEnd));
                }
            }
            return items;
        }
        if (frameIsExpr[top] && frameQuote[top] == 0 && e != null) {
            int bodyStart = frameOpen[top] + e.open().length();
            int wordStart = cursor;
            while (wordStart > bodyStart && isVarChar(text.charAt(wordStart - 1))) {
                wordStart--;
            }
            boolean hasHash = wordStart > bodyStart && text.charAt(wordStart - 1) == '#';
            int replaceStart = hasHash ? wordStart - 1 : wordStart;
            if (replaceStart > bodyStart && !isExpressionVarBoundary(text.charAt(replaceStart - 1))) {
                return List.of();
            }
            String prefix = text.substring(wordStart, cursor).toLowerCase(Locale.ROOT);
            List<Item> items = new ArrayList<>();
            for (GherkinLanguage.KnownVariable var : language.variables()) {
                if (prefix.isEmpty() || var.name().toLowerCase(Locale.ROOT).startsWith(prefix)) {
                    String label = "#" + var.name();
                    items.add(new Item(
                            Kind.VARIABLE,
                            label,
                            label,
                            var.builtIn() ? "Built-in expression variable" : "Project expression variable",
                            var.description(),
                            false,
                            replaceStart,
                            cursor));
                }
            }
            return items;
        }
        return List.of();
    }

    private static boolean isVarChar(char c) {
        return Character.isLetterOrDigit(c) || c == '_' || c == '.' || c == '-';
    }

    private static boolean isExpressionVarBoundary(char c) {
        return Character.isWhitespace(c) || c == '(' || c == '!' || c == '=' || c == '<' || c == '>'
                || c == '&' || c == '|' || c == '+' || c == '-' || c == '*' || c == '/' || c == ',' || c == ':';
    }

    private static boolean[] grow(boolean[] arr) {
        boolean[] next = new boolean[arr.length * 2];
        System.arraycopy(arr, 0, next, 0, arr.length);
        return next;
    }

    private static int[] grow(int[] arr) {
        int[] next = new int[arr.length * 2];
        System.arraycopy(arr, 0, next, 0, arr.length);
        return next;
    }

    private static char[] grow(char[] arr) {
        char[] next = new char[arr.length * 2];
        System.arraycopy(arr, 0, next, 0, arr.length);
        return next;
    }

    // ------------------------------------------------------------------------------------------------
    // Scenario Outline <parameter>
    // ------------------------------------------------------------------------------------------------

    private static List<Item> completeOutlineParameter(SyntaxTree tree, String text, int lineStart, int lineEnd,
                                                         int cursor) {
        Optional<SyntaxNode> outlineOpt = ScenarioOutlines.at(tree, cursor);
        if (outlineOpt.isEmpty() || cursor <= lineStart) {
            return List.of();
        }
        SyntaxNode outline = outlineOpt.get();
        List<SyntaxNode> path = tree.nodesAt(Math.max(0, cursor - 1));
        for (SyntaxNode node : path) {
            if (node.kind() == NodeKind.EXAMPLES || node.kind() == NodeKind.TAGS) {
                return List.of();
            }
        }
        int ltOffset = -1;
        for (int i = cursor - 1; i >= lineStart; i--) {
            char c = text.charAt(i);
            if (c == '<') {
                ltOffset = i;
                break;
            }
            if (c == '>') {
                return List.of();
            }
        }
        if (ltOffset < 0) {
            return List.of();
        }
        String prefix = text.substring(ltOffset + 1, cursor);
        String lowerPrefix = prefix.toLowerCase(Locale.ROOT);
        int replaceEnd = cursor;
        for (int i = cursor; i < lineEnd; i++) {
            char c = text.charAt(i);
            if (c == '>') {
                replaceEnd = i + 1;
                break;
            }
            if (c == '<' || c == '\n' || c == '\r') {
                break;
            }
        }
        List<ScenarioOutlines.Column> columns = ScenarioOutlines.columns(tree, outline);
        if (columns.isEmpty()) {
            return List.of();
        }
        Set<String> seen = new LinkedHashSet<>();
        List<Item> items = new ArrayList<>();
        for (ScenarioOutlines.Column column : columns) {
            String name = column.name();
            if (name.isEmpty() || !seen.add(name)) {
                continue;
            }
            if (lowerPrefix.isEmpty() || name.toLowerCase(Locale.ROOT).startsWith(lowerPrefix)) {
                items.add(new Item(
                        Kind.PARAMETER,
                        "<" + name + ">",
                        "<" + name + ">",
                        "Outline parameter",
                        previewColumnValues(tree, outline, name),
                        false,
                        ltOffset,
                        replaceEnd));
            }
        }
        return items;
    }

    static String previewColumnValues(SyntaxTree tree, SyntaxNode outline, String columnName) {
        boolean foundColumn = false;
        List<String> values = new ArrayList<>();
        for (SyntaxElement child : outline.rawChildren()) {
            if (!(child instanceof SyntaxNode examples) || examples.kind() != NodeKind.EXAMPLES) {
                continue;
            }
            SyntaxNode table = examples.node(NodeKind.DATA_TABLE);
            if (table == null) {
                continue;
            }
            List<SyntaxNode> rows = table.nodes(NodeKind.ROW);
            if (rows.isEmpty()) {
                continue;
            }
            List<String> headers = TableCells.of(tree, rows.get(0));
            int colIdx = headers.indexOf(columnName);
            if (colIdx < 0) {
                continue;
            }
            foundColumn = true;
            for (int r = 1; r < rows.size(); r++) {
                List<String> cells = TableCells.of(tree, rows.get(r));
                if (colIdx < cells.size()) {
                    values.add(cells.get(colIdx));
                }
            }
        }
        if (!foundColumn) {
            return "No Examples column `" + columnName + "` found.";
        }
        if (values.isEmpty()) {
            return "Examples column `" + columnName + "` (no data rows).";
        }
        int limit = Math.min(values.size(), 8);
        String preview = String.join(", ", values.subList(0, limit));
        if (values.size() > limit) {
            preview += ", ... (" + values.size() + " rows)";
        }
        return "Values from Examples: " + preview;
    }

    // ------------------------------------------------------------------------------------------------
    // DocString content types
    // ------------------------------------------------------------------------------------------------

    private static final List<String> DEFAULT_DOCSTRING_TYPES = List.of("json", "xml", "sql");

    private static List<Item> completeDocStringType(GherkinLanguage language, SyntaxTree tree, String text,
                                                      int lineStart, int lineEnd, int cursor) {
        int start = skipHorizontalSpace(text, lineStart, cursor);
        if (start + 3 > lineEnd) {
            return List.of();
        }
        String fence = text.startsWith("\"\"\"", start) ? "\"\"\"" : text.startsWith("```", start) ? "```" : null;
        if (fence == null || cursor < start + 3) {
            return List.of();
        }
        SyntaxNode docNode = null;
        List<SyntaxNode> path = tree.nodesAt(start);
        for (int i = path.size() - 1; i >= 0; i--) {
            if (path.get(i).kind() == NodeKind.DOC_STRING) {
                docNode = path.get(i);
                break;
            }
        }
        if (docNode != null) {
            SyntaxToken opening = docNode.token(TokenKind.DOCSTRING_FENCE);
            if (opening != null && opening.offset() != start) {
                return List.of();
            }
        }
        int afterFence = start + 3;
        int replaceStart = skipHorizontalSpace(text, afterFence, cursor);
        String prefix = text.substring(replaceStart, cursor).toLowerCase(Locale.ROOT);
        List<String> candidates = language.docStringTypes().isEmpty()
                ? DEFAULT_DOCSTRING_TYPES
                : language.docStringTypes();

        List<Item> items = new ArrayList<>();
        for (String contentType : candidates) {
            if (prefix.isEmpty() || contentType.toLowerCase(Locale.ROOT).startsWith(prefix)) {
                items.add(new Item(
                        Kind.DOCSTRING_TYPE,
                        contentType,
                        contentType,
                        "DocString content type",
                        "DocString language injection (" + contentType + ")",
                        false,
                        replaceStart,
                        lineEnd));
            }
        }
        return items;
    }

    // ------------------------------------------------------------------------------------------------
    // Directives (# extended: true / # language: ...)
    // ------------------------------------------------------------------------------------------------

    private static List<Item> completeDirectives(GherkinLanguage language, SyntaxTree tree, String text,
                                                   int lineStart, int lineEnd, int cursor) {
        int hashOffset = skipHorizontalSpace(text, lineStart, cursor);
        if (hashOffset >= cursor || text.charAt(hashOffset) != '#') {
            return List.of();
        }
        List<SyntaxNode> path = tree.nodesAt(hashOffset);
        for (int i = path.size() - 1; i >= 0; i--) {
            NodeKind kind = path.get(i).kind();
            if (kind == NodeKind.DOC_STRING || kind == NodeKind.RULE || kind == NodeKind.BACKGROUND
                    || kind == NodeKind.SCENARIO || kind == NodeKind.EXAMPLES || kind == NodeKind.DESCRIPTION) {
                return List.of();
            }
            if (kind == NodeKind.FEATURE) {
                SyntaxToken kw = path.get(i).keyword();
                if (kw != null && kw.offset() <= hashOffset) {
                    return List.of();
                }
            }
        }
        String typed = text.substring(hashOffset + 1, cursor).stripLeading().toLowerCase(Locale.ROOT);
        List<Item> items = new ArrayList<>();
        if (typed.isEmpty() || "extended: true".startsWith(typed)) {
            items.add(new Item(
                    Kind.DIRECTIVE,
                    "# extended: true",
                    "# extended: true",
                    "Extended Gherkin directive",
                    "Enables Extended Gherkin annotation tags, nested tags, and multiple features per file.",
                    false,
                    hashOffset,
                    lineEnd));
        }
        for (GherkinDialect dialect : language.dialects().dialects()) {
            String directive = "language: " + dialect.languageCode();
            if (typed.isEmpty() || directive.toLowerCase(Locale.ROOT).startsWith(typed)) {
                items.add(new Item(
                        Kind.DIRECTIVE,
                        "# " + directive,
                        "# " + directive,
                        dialect.name() + " (" + dialect.nativeName() + ")",
                        "Sets the Gherkin dialect to " + dialect.name() + ".",
                        false,
                        hashOffset,
                        lineEnd));
            }
        }
        return items;
    }

    // ------------------------------------------------------------------------------------------------
    // Step definitions
    // ------------------------------------------------------------------------------------------------

    private static List<Item> completeSteps(GherkinLanguage language, SyntaxTree tree, String text,
                                            int line, int lineStart, int cursor) {
        List<StepType> stepTypes = language.stepTypes();
        if (stepTypes.isEmpty() || text.isEmpty()) {
            return List.of();
        }
        int probe = Math.max(lineStart, Math.min(cursor > 0 ? cursor - 1 : 0, text.length() - 1));
        SyntaxNode stepNode = null;
        for (SyntaxNode node : tree.nodesAt(probe)) {
            if (node.kind() == NodeKind.STEP) {
                stepNode = node;
            }
        }
        if (stepNode == null) {
            return List.of();
        }
        SyntaxToken kw = stepNode.keyword();
        if (kw == null || tree.line(kw.offset()) != line || cursor <= kw.end()) {
            return List.of();
        }
        StepKeyword rawKw = kw.kind().stepKeyword();
        @Nullable StepKeyword effective;
        if (rawKw == StepKeyword.GIVEN || rawKw == StepKeyword.WHEN || rawKw == StepKeyword.THEN) {
            effective = rawKw;
        } else if (rawKw == StepKeyword.AND || rawKw == StepKeyword.BUT) {
            effective = previousStepKeyword(tree, lineStart);
        } else {
            effective = null;
        }

        int replaceStart = skipHorizontalSpace(text, kw.end(), cursor);
        String typed = text.substring(replaceStart, cursor);
        String lowerTyped = typed.toLowerCase(Locale.ROOT);

        List<Item> prefixMatches = new ArrayList<>();
        List<Item> substringMatches = new ArrayList<>();
        for (StepType stepType : stepTypes) {
            if (!stepType.kind().matches(effective)) {
                continue;
            }
            String insertText = cleanStepInsertText(stepType);
            String lowerPattern = stepType.pattern().toLowerCase(Locale.ROOT);
            String lowerInsert = insertText.toLowerCase(Locale.ROOT);
            boolean starts = lowerTyped.isEmpty() || lowerInsert.startsWith(lowerTyped)
                    || lowerPattern.startsWith(lowerTyped);
            boolean contains = !starts && (lowerInsert.contains(lowerTyped) || lowerPattern.contains(lowerTyped));
            if (!starts && !contains) {
                continue;
            }
            Item item = new Item(
                    Kind.STEP,
                    stepType.pattern(),
                    insertText,
                    stepDetail(stepType),
                    stepType.description(),
                    stepType.deprecated(),
                    replaceStart,
                    cursor);
            if (starts) {
                prefixMatches.add(item);
            } else {
                substringMatches.add(item);
            }
        }
        prefixMatches.addAll(substringMatches);
        return prefixMatches;
    }

    private static String cleanStepInsertText(StepType stepType) {
        String pattern = stepType.pattern();
        if (stepType.patternKind() != StepType.PatternKind.REGEX) {
            return pattern;
        }
        int start = pattern.startsWith("^") ? 1 : 0;
        int end = pattern.endsWith("$") && endSafeUnescaped(pattern) ? pattern.length() - 1 : pattern.length();
        return start < end ? pattern.substring(start, end) : pattern;
    }

    private static boolean endSafeUnescaped(String pattern) {
        if (pattern.length() < 2) {
            return false;
        }
        int backslashes = 0;
        for (int i = pattern.length() - 2; i >= 0 && pattern.charAt(i) == '\\'; i--) {
            backslashes++;
        }
        return (backslashes % 2) == 0;
    }

    private static String stepDetail(StepType stepType) {
        StringBuilder out = new StringBuilder();
        out.append(stepType.kind().name());
        switch (stepType.argument()) {
            case DATA_TABLE -> out.append(" [DataTable]");
            case DOC_STRING -> out.append(" [DocString]");
            case NONE, ANY -> {
                // no extra marker
            }
        }
        return out.toString();
    }

    // ------------------------------------------------------------------------------------------------
    // Active dialect keywords
    // ------------------------------------------------------------------------------------------------

    private enum Scope { BEFORE_FEATURE, IN_CONTAINER, IN_STEPS }

    private static List<Item> completeKeywords(GherkinLanguage language, SyntaxTree tree, String text,
                                                 int lineStart, int cursor) {
        int prefixStart = skipHorizontalSpace(text, lineStart, cursor);
        String typed = text.substring(prefixStart, cursor);
        if (containsDisallowedKeywordChar(typed)) {
            return List.of();
        }
        if (insideNonKeywordBlock(tree, prefixStart, cursor)) {
            return List.of();
        }

        GherkinDialect dialect = activeDialectAt(language, tree, cursor);
        Scope scope = detectScope(tree, cursor);
        @Nullable StepKeyword previousStep = scope == Scope.IN_STEPS ? previousStepKeyword(tree, lineStart) : null;
        boolean inOutline = scope == Scope.IN_STEPS && isInOutlineBefore(tree, lineStart);

        String lowerTyped = typed.toLowerCase(Locale.ROOT);
        List<KeywordCandidate> candidates = collectCandidates(dialect);
        candidates.sort((a, b) -> {
            int rankCmp = Integer.compare(rankKeyword(a.role, scope, previousStep, inOutline),
                    rankKeyword(b.role, scope, previousStep, inOutline));
            return rankCmp != 0 ? rankCmp : Integer.compare(a.order, b.order);
        });

        Set<String> seenLabels = new HashSet<>();
        List<Item> items = new ArrayList<>();
        for (KeywordCandidate candidate : candidates) {
            if (!seenLabels.add(candidate.label)) {
                continue;
            }
            if (lowerTyped.isEmpty() || candidate.label.toLowerCase(Locale.ROOT).startsWith(lowerTyped)) {
                items.add(new Item(
                        Kind.KEYWORD,
                        candidate.label,
                        candidate.insertText,
                        dialect.name() + " " + candidate.detail,
                        candidate.documentation,
                        false,
                        prefixStart,
                        cursor));
            }
        }
        return items;
    }

    private static boolean containsDisallowedKeywordChar(String typed) {
        for (int i = 0; i < typed.length(); i++) {
            char c = typed.charAt(i);
            if (c == ':' || c == '|' || c == '@' || c == '#' || c == '"' || c == '`' || c == '(' || c == '<') {
                return true;
            }
        }
        return false;
    }

    private static boolean insideNonKeywordBlock(SyntaxTree tree, int prefixStart, int cursor) {
        if (tree.text().isEmpty()) {
            return false;
        }
        int probe = Math.min(prefixStart, tree.text().length() - 1);
        for (SyntaxNode node : tree.nodesAt(probe)) {
            NodeKind kind = node.kind();
            if (kind == NodeKind.DOC_STRING || kind == NodeKind.DATA_TABLE || kind == NodeKind.TAGS) {
                return true;
            }
            if (kind == NodeKind.STEP) {
                SyntaxToken kw = node.keyword();
                if (kw != null && kw.end() < cursor) {
                    return true;
                }
            }
        }
        if (cursor > prefixStart) {
            SyntaxToken before = tree.tokenAt(cursor - 1);
            if (before != null && before.kind() == TokenKind.STEP_TEXT) {
                return true;
            }
        }
        return false;
    }

    private static GherkinDialect activeDialectAt(GherkinLanguage language, SyntaxTree tree, int cursor) {
        SyntaxNode activeFeature = null;
        for (SyntaxNode feature : tree.root().nodes(NodeKind.FEATURE)) {
            if (feature.offset() <= cursor) {
                activeFeature = feature;
            } else {
                break;
            }
        }
        int directiveAfter = activeFeature != null && cursor > activeFeature.end() ? activeFeature.end() : 0;
        if (activeFeature != null && cursor <= activeFeature.end()) {
            return tree.dialect(activeFeature);
        }
        GherkinDialect fromDirective = null;
        for (SyntaxElement child : tree.root().rawChildren()) {
            if (child.offset() >= cursor) {
                break;
            }
            if (child instanceof SyntaxToken token && token.kind() == TokenKind.DIRECTIVE
                    && token.offset() >= directiveAfter) {
                String lang = Directives.language(token.text());
                if (lang != null) {
                    Optional<GherkinDialect> found = language.dialects().find(lang);
                    if (found.isPresent()) {
                        fromDirective = found.get();
                    }
                }
            }
        }
        if (fromDirective != null) {
            return fromDirective;
        }
        if (activeFeature != null) {
            return tree.dialect(activeFeature);
        }
        return language.dialects().find("en").orElse(GherkinDialect.ENGLISH);
    }

    private static Scope detectScope(SyntaxTree tree, int cursor) {
        SyntaxNode feature = lastNodeStartingBefore(tree.root(), NodeKind.FEATURE, cursor);
        if (feature == null) {
            return Scope.BEFORE_FEATURE;
        }
        SyntaxToken featureKw = feature.keyword();
        if (featureKw != null && cursor <= featureKw.end()) {
            return Scope.BEFORE_FEATURE;
        }
        if (cursor > feature.end() && hasDirectiveBetween(tree.root(), feature.end(), cursor)) {
            return Scope.BEFORE_FEATURE;
        }
        SyntaxNode rule = lastNodeStartingBefore(feature, NodeKind.RULE, cursor);
        SyntaxNode container = rule != null ? rule : feature;
        SyntaxNode background = lastNodeStartingBefore(container, NodeKind.BACKGROUND, cursor);
        SyntaxNode scenario = lastNodeStartingBefore(container, NodeKind.SCENARIO, cursor);
        SyntaxNode stepHolder = latestOf(background, scenario);
        if (stepHolder == null) {
            return Scope.IN_CONTAINER;
        }
        SyntaxToken holderKw = stepHolder.keyword();
        if (holderKw != null && cursor <= holderKw.end()) {
            return Scope.IN_CONTAINER;
        }
        return Scope.IN_STEPS;
    }

    private static @Nullable StepKeyword previousStepKeyword(SyntaxTree tree, int beforeOffset) {
        SyntaxNode feature = lastNodeStartingBefore(tree.root(), NodeKind.FEATURE, beforeOffset);
        if (feature == null) {
            return null;
        }
        SyntaxNode rule = lastNodeStartingBefore(feature, NodeKind.RULE, beforeOffset);
        SyntaxNode container = rule != null ? rule : feature;
        SyntaxNode stepHolder = latestOf(
                lastNodeStartingBefore(container, NodeKind.BACKGROUND, beforeOffset),
                lastNodeStartingBefore(container, NodeKind.SCENARIO, beforeOffset));
        if (stepHolder == null) {
            return null;
        }
        List<SyntaxNode> steps = stepHolder.nodes(NodeKind.STEP);
        for (int i = steps.size() - 1; i >= 0; i--) {
            SyntaxNode step = steps.get(i);
            if (step.offset() < beforeOffset) {
                SyntaxToken kw = step.keyword();
                StepKeyword parsed = kw != null ? kw.kind().stepKeyword() : null;
                if (parsed == StepKeyword.GIVEN || parsed == StepKeyword.WHEN || parsed == StepKeyword.THEN) {
                    return parsed;
                }
            }
        }
        for (int i = steps.size() - 1; i >= 0; i--) {
            SyntaxNode step = steps.get(i);
            if (step.offset() < beforeOffset) {
                SyntaxToken kw = step.keyword();
                return kw != null ? kw.kind().stepKeyword() : null;
            }
        }
        return null;
    }

    private static boolean isInOutlineBefore(SyntaxTree tree, int beforeOffset) {
        SyntaxNode feature = lastNodeStartingBefore(tree.root(), NodeKind.FEATURE, beforeOffset);
        if (feature == null) {
            return false;
        }
        SyntaxNode rule = lastNodeStartingBefore(feature, NodeKind.RULE, beforeOffset);
        SyntaxNode scenario = lastNodeStartingBefore(rule != null ? rule : feature, NodeKind.SCENARIO, beforeOffset);
        return scenario != null && ScenarioOutlines.isOutline(scenario);
    }

    private static boolean hasDirectiveBetween(SyntaxNode root, int from, int to) {
        for (SyntaxElement child : root.rawChildren()) {
            if (child.offset() >= to) {
                break;
            }
            if (child instanceof SyntaxToken token && token.kind() == TokenKind.DIRECTIVE && token.offset() >= from) {
                return true;
            }
        }
        return false;
    }

    private static @Nullable SyntaxNode lastNodeStartingBefore(SyntaxNode parent, NodeKind kind, int cursor) {
        SyntaxNode found = null;
        for (SyntaxNode child : parent.nodes(kind)) {
            if (child.offset() < cursor) {
                found = child;
            } else {
                break;
            }
        }
        return found;
    }

    private static @Nullable SyntaxNode latestOf(@Nullable SyntaxNode a, @Nullable SyntaxNode b) {
        if (a == null) {
            return b;
        }
        if (b == null) {
            return a;
        }
        return a.offset() >= b.offset() ? a : b;
    }

    private enum KeywordRole {
        FEATURE, RULE, BACKGROUND, SCENARIO, SCENARIO_OUTLINE, EXAMPLES,
        GIVEN, WHEN, THEN, AND, BUT
    }

    private record KeywordCandidate(KeywordRole role, int order, String label, String insertText,
                                    String detail, String documentation) {}

    private static List<KeywordCandidate> collectCandidates(GherkinDialect dialect) {
        List<KeywordCandidate> list = new ArrayList<>();
        int[] order = {0};
        addHeaderKeywords(list, order, KeywordRole.FEATURE, dialect.featureKeywords(),
                "Feature", "High-level description of a software feature.");
        addHeaderKeywords(list, order, KeywordRole.RULE, dialect.ruleKeywords(),
                "Rule", "Groups scenarios belonging to a business rule.");
        addHeaderKeywords(list, order, KeywordRole.BACKGROUND, dialect.backgroundKeywords(),
                "Background", "Shared prerequisite steps run before each scenario.");
        addHeaderKeywords(list, order, KeywordRole.SCENARIO, dialect.scenarioKeywords(),
                "Scenario", "Concrete behavior example.");
        addHeaderKeywords(list, order, KeywordRole.SCENARIO_OUTLINE, dialect.scenarioOutlineKeywords(),
                "Scenario Outline", "Parameterized scenario template with Examples.");
        addHeaderKeywords(list, order, KeywordRole.EXAMPLES, dialect.examplesKeywords(),
                "Examples", "Parameter table rows for a Scenario Outline.");
        addStepKeywords(list, order, KeywordRole.GIVEN, dialect.givenKeywords(),
                "Given step", "Describes initial precondition context.");
        addStepKeywords(list, order, KeywordRole.WHEN, dialect.whenKeywords(),
                "When step", "Describes an event or action.");
        addStepKeywords(list, order, KeywordRole.THEN, dialect.thenKeywords(),
                "Then step", "Describes an expected outcome.");
        addStepKeywords(list, order, KeywordRole.AND, dialect.andKeywords(),
                "And step", "Continues the preceding step keyword.");
        addStepKeywords(list, order, KeywordRole.BUT, dialect.butKeywords(),
                "But step", "Continues the preceding step keyword with contrast.");
        return list;
    }

    private static void addHeaderKeywords(List<KeywordCandidate> list, int[] order, KeywordRole role,
                                          List<String> keywords, String detail, String doc) {
        for (String kw : keywords) {
            list.add(new KeywordCandidate(role, order[0]++, kw + ":", kw + ": ", detail, doc));
        }
    }

    private static void addStepKeywords(List<KeywordCandidate> list, int[] order, KeywordRole role,
                                        List<String> keywords, String detail, String doc) {
        for (String kw : keywords) {
            String trimmed = kw.strip();
            if (!trimmed.isEmpty() && !"*".equals(trimmed)) {
                list.add(new KeywordCandidate(role, order[0]++, trimmed, trimmed + " ", detail, doc));
            }
        }
    }

    private static int rankKeyword(KeywordRole role, Scope scope, @Nullable StepKeyword previousStep,
                                   boolean inOutline) {
        if (scope == Scope.BEFORE_FEATURE) {
            return switch (role) {
                case FEATURE -> 1;
                case SCENARIO -> 2;
                case RULE -> 3;
                case BACKGROUND -> 4;
                case SCENARIO_OUTLINE -> 5;
                default -> fallbackRank(role);
            };
        }
        if (scope == Scope.IN_CONTAINER) {
            return switch (role) {
                case BACKGROUND -> 1;
                case SCENARIO -> 2;
                case SCENARIO_OUTLINE -> 3;
                case RULE -> 4;
                case EXAMPLES -> 5;
                case GIVEN -> 6;
                case WHEN -> 7;
                case THEN -> 8;
                case AND -> 9;
                case BUT -> 10;
                case FEATURE -> 11;
            };
        }
        if (previousStep == StepKeyword.GIVEN) {
            return switch (role) {
                case WHEN -> 1;
                case AND -> 2;
                case THEN -> 3;
                case BUT -> 4;
                case GIVEN -> 5;
                case EXAMPLES -> inOutline ? 6 : 9;
                case SCENARIO -> 7;
                case SCENARIO_OUTLINE -> 8;
                default -> fallbackRank(role);
            };
        }
        if (previousStep == StepKeyword.WHEN) {
            return switch (role) {
                case THEN -> 1;
                case AND -> 2;
                case BUT -> 3;
                case WHEN -> 4;
                case GIVEN -> 5;
                case EXAMPLES -> inOutline ? 6 : 9;
                case SCENARIO -> 7;
                case SCENARIO_OUTLINE -> 8;
                default -> fallbackRank(role);
            };
        }
        if (previousStep == StepKeyword.THEN) {
            return switch (role) {
                case AND -> 1;
                case BUT -> 2;
                case THEN -> 3;
                case EXAMPLES -> inOutline ? 4 : 9;
                case SCENARIO -> 5;
                case SCENARIO_OUTLINE -> 6;
                case WHEN -> 7;
                case GIVEN -> 8;
                default -> fallbackRank(role);
            };
        }
        return switch (role) {
            case GIVEN -> 1;
            case WHEN -> 2;
            case THEN -> 3;
            case AND -> 4;
            case BUT -> 5;
            case EXAMPLES -> inOutline ? 6 : 10;
            case SCENARIO -> 7;
            case SCENARIO_OUTLINE -> 8;
            case RULE -> 9;
            case BACKGROUND -> 11;
            case FEATURE -> 12;
        };
    }

    private static int fallbackRank(KeywordRole role) {
        return switch (role) {
            case FEATURE -> 10;
            case RULE -> 11;
            case BACKGROUND -> 12;
            case SCENARIO -> 13;
            case SCENARIO_OUTLINE -> 14;
            case EXAMPLES -> 15;
            case GIVEN -> 16;
            case WHEN -> 17;
            case THEN -> 18;
            case AND -> 19;
            case BUT -> 20;
        };
    }

    // ------------------------------------------------------------------------------------------------
    // Helpers
    // ------------------------------------------------------------------------------------------------

    private static int lineEndOffset(String text, int lineStart) {
        int i = lineStart;
        while (i < text.length() && text.charAt(i) != '\n' && text.charAt(i) != '\r') {
            i++;
        }
        return i;
    }

    private static int skipHorizontalSpace(String text, int from, int limit) {
        int i = from;
        while (i < limit && (text.charAt(i) == ' ' || text.charAt(i) == '\t')) {
            i++;
        }
        return i;
    }
}
