package io.github.pickleflow.gherkin.syntax;

import io.github.pickleflow.gherkin.model.Examples;
import io.github.pickleflow.gherkin.model.Feature;
import io.github.pickleflow.gherkin.model.Rule;
import io.github.pickleflow.gherkin.model.Scenario;
import io.github.pickleflow.gherkin.model.StepKeyword;
import io.github.pickleflow.gherkin.model.StepNode;
import io.github.pickleflow.gherkin.model.Tag;
import io.github.pickleflow.gherkin.model.query.AndQueryExpression;
import io.github.pickleflow.gherkin.model.query.ModelQueryTarget;
import io.github.pickleflow.gherkin.model.query.NotQueryExpression;
import io.github.pickleflow.gherkin.model.query.OrQueryExpression;
import io.github.pickleflow.gherkin.model.query.Queries;
import io.github.pickleflow.gherkin.model.query.QueryExpression;
import io.github.pickleflow.gherkin.model.query.QueryExpressions;
import io.github.pickleflow.gherkin.model.query.QueryLanguageParser;
import io.github.pickleflow.gherkin.model.query.QuerySyntaxException;
import io.github.pickleflow.gherkin.model.query.QueryTarget;
import io.github.pickleflow.gherkin.model.query.TagQueryExpression;
import io.github.pickleflow.gherkin.model.tag.AttributeType;
import io.github.pickleflow.gherkin.model.tag.TagAttribute;
import io.github.pickleflow.gherkin.model.tag.TagType;
import io.github.pickleflow.gherkin.syntax.tag.TagNodes;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * Portable editor support (highlighting, validation, completions, and scenario matching) for the PickleFlow Tag
 * Query Language used in {@code @Where("...")} and interactive query search panels.
 *
 * @since 0.1.0
 */
public final class QueryAnalysis {

    private static final Set<String> SELECTORS = Set.of("feature", "scenario", "rule", "step", "file", "is");
    private static final List<String> KEYWORDS = List.of("and", "or", "not");

    /** Highlight role within a tag query expression. */
    public enum HighlightKind {
        /** Tag reference such as {@code @smoke}. */
        TAG,
        /** Attribute name inside a tag filter such as {@code maxAttempts}. */
        ATTRIBUTE,
        /** Comparison or boolean symbol such as {@code =}, {@code >=}, {@code !=}, {@code &&}, {@code ||}, {@code !}. */
        OPERATOR,
        /** Quoted or unquoted literal value. */
        VALUE,
        /** Logical keyword or target selector ({@code and}, {@code or}, {@code not}, {@code feature:}). */
        KEYWORD,
        /** Parentheses, braces, commas, or colons. */
        PUNCTUATION
    }

    /**
     * One non-overlapping highlight run within a query string.
     *
     * @param kind   highlight kind
     * @param offset 0-based UTF-16 start offset
     * @param end    0-based UTF-16 end offset
     */
    public record Highlight(HighlightKind kind, int offset, int end) {

        /**
         * @throws NullPointerException     if {@code kind} is {@code null}
         * @throws IllegalArgumentException if range is invalid
         */
        public Highlight {
            Objects.requireNonNull(kind, "kind");
            if (offset < 0 || end <= offset) {
                throw new IllegalArgumentException("Invalid highlight range: " + offset + ".." + end);
            }
        }
    }

    /**
     * A completion item inside a tag query expression.
     *
     * @param label         display text
     * @param insertText    replacement text
     * @param detail        short secondary description
     * @param documentation longer explanation
     * @param offset        0-based UTF-16 start offset to replace
     * @param end           0-based UTF-16 end offset to replace
     */
    public record Completion(String label, String insertText, String detail, String documentation,
                             int offset, int end) {

        /**
         * @throws NullPointerException     if any string component is {@code null}
         * @throws IllegalArgumentException if range is invalid
         */
        public Completion {
            Objects.requireNonNull(label, "label");
            Objects.requireNonNull(insertText, "insertText");
            Objects.requireNonNull(detail, "detail");
            Objects.requireNonNull(documentation, "documentation");
            if (offset < 0 || end < offset) {
                throw new IllegalArgumentException("Invalid completion range: " + offset + ".." + end);
            }
        }
    }

    /**
     * A syntax or schema validation issue in a tag query string.
     *
     * @param severity severity level
     * @param code     stable diagnostic code ({@code QUERY_SYNTAX_ERROR}, {@code QUERY_UNKNOWN_TAG},
     *                 {@code QUERY_UNKNOWN_ATTRIBUTE})
     * @param message  human-readable explanation
     * @param offset   0-based UTF-16 start offset
     * @param end      0-based UTF-16 end offset
     */
    public record Issue(Diagnostic.Severity severity, String code, String message, int offset, int end) {

        /**
         * @throws NullPointerException     if any object component is {@code null}
         * @throws IllegalArgumentException if range is invalid
         */
        public Issue {
            Objects.requireNonNull(severity, "severity");
            Objects.requireNonNull(code, "code");
            Objects.requireNonNull(message, "message");
            if (offset < 0 || end < offset) {
                throw new IllegalArgumentException("Invalid issue range: " + offset + ".." + end);
            }
        }
    }

    /**
     * Which tags a query names that no {@code @Meta} annotation declares are reported, as {@code QUERY_UNKNOWN_TAG}
     * warnings; strict tags decide the same of a feature file using them.
     */
    public enum UnknownTags {
        /** None, as without strict tags. */
        IGNORED,
        /** Those the query filters on by value or attribute, as strict tags that allow flags such as {@code @smoke}. */
        REPORTED_WHEN_FILTERED,
        /** All of them. */
        REPORTED
    }

    private enum QTokenKind { TAG, WORD, STRING, OPERATOR, COLON, COMMA, LPAREN, RPAREN, LBRACE, RBRACE, AND, OR, NOT }

    private record QToken(QTokenKind kind, String text, int offset, int end) {}

    private QueryAnalysis() {}

    /**
     * Tokenizes {@code query} into non-overlapping highlight spans.
     *
     * @param query tag query text
     * @return highlight runs in ascending order
     */
    public static List<Highlight> highlights(String query) {
        Objects.requireNonNull(query, "query");
        List<QToken> tokens = tokenize(query);
        List<Highlight> result = new ArrayList<>(tokens.size());
        int parenDepth = 0;
        boolean inTagFilter = false;
        int braceDepth = 0;

        for (int i = 0; i < tokens.size(); i++) {
            QToken token = tokens.get(i);
            QToken prev = i > 0 ? tokens.get(i - 1) : null;
            QToken next = i + 1 < tokens.size() ? tokens.get(i + 1) : null;

            HighlightKind kind = switch (token.kind()) {
                case TAG -> HighlightKind.TAG;
                case AND, OR, NOT -> HighlightKind.KEYWORD;
                case OPERATOR -> HighlightKind.OPERATOR;
                case COLON, COMMA, LPAREN, RPAREN, LBRACE, RBRACE -> HighlightKind.PUNCTUATION;
                case STRING -> HighlightKind.VALUE;
                case WORD -> {
                    if (next != null && next.kind() == QTokenKind.COLON
                            && SELECTORS.contains(token.text().toLowerCase(Locale.ROOT))) {
                        yield HighlightKind.KEYWORD;
                    }
                    if (prev != null && (inTagFilter || braceDepth > 0)
                            && prev.kind() != QTokenKind.OPERATOR && next != null
                            && (next.kind() == QTokenKind.OPERATOR || next.kind() == QTokenKind.LBRACE)) {
                        yield HighlightKind.ATTRIBUTE;
                    }
                    yield HighlightKind.VALUE;
                }
            };
            result.add(new Highlight(kind, token.offset(), token.end()));

            if (token.kind() == QTokenKind.LPAREN && prev != null && prev.kind() == QTokenKind.TAG) {
                inTagFilter = true;
                parenDepth = 1;
            } else if (inTagFilter && token.kind() == QTokenKind.LPAREN) {
                parenDepth++;
            } else if (inTagFilter && token.kind() == QTokenKind.RPAREN) {
                parenDepth--;
                if (parenDepth <= 0) {
                    inTagFilter = false;
                }
            } else if (token.kind() == QTokenKind.LBRACE) {
                braceDepth++;
            } else if (token.kind() == QTokenKind.RBRACE && braceDepth > 0) {
                braceDepth--;
            }
        }
        return List.copyOf(result);
    }

    /**
     * Validates query syntax and, when {@code tagTypes} is non-empty, warns on unknown tag names or attributes.
     *
     * @param query    tag query string
     * @param tagTypes known project {@code @Meta} tag types (pass empty list to check syntax only)
     * @return issues found
     */
    public static List<Issue> validate(String query, List<TagType> tagTypes) {
        return validate(query, tagTypes, tagTypes.isEmpty() ? UnknownTags.IGNORED : UnknownTags.REPORTED);
    }

    /**
     * Validates query syntax, and warns on unknown attributes of declared tags and on the unknown tags
     * {@code unknownTags} reports, as many as {@code tagTypes} leaves undeclared: every tag, when it is empty.
     *
     * @param query       tag query string
     * @param tagTypes    known project {@code @Meta} tag types
     * @param unknownTags which tags no {@code @Meta} declares are reported
     * @return issues found
     */
    public static List<Issue> validate(String query, List<TagType> tagTypes, UnknownTags unknownTags) {
        Objects.requireNonNull(query, "query");
        Objects.requireNonNull(tagTypes, "tagTypes");
        Objects.requireNonNull(unknownTags, "unknownTags");
        if (query.isBlank()) {
            return List.of();
        }
        QueryExpression parsed;
        try {
            parsed = QueryLanguageParser.parse(query);
        } catch (QuerySyntaxException e) {
            int pos = Math.max(0, Math.min(e.position(), query.length()));
            int end = Math.max(pos, Math.min(query.length(), pos == query.length() ? pos : pos + 1));
            return List.of(new Issue(Diagnostic.Severity.ERROR, "QUERY_SYNTAX_ERROR", e.getMessage(), pos, end));
        }
        if (tagTypes.isEmpty() && unknownTags == UnknownTags.IGNORED) {
            return List.of();
        }
        List<QToken> tokens = tokenize(query);
        List<Issue> issues = new ArrayList<>();
        validateExpression(parsed, tokens, tagTypes, unknownTags, issues);
        return List.copyOf(issues);
    }

    /**
     * Computes context-aware query completions at {@code offset}.
     *
     * @param query    tag query string
     * @param offset   0-based UTF-16 cursor offset in {@code query}
     * @param tagTypes known {@code @Meta} tag types
     * @return completion items
     */
    public static List<Completion> completions(String query, int offset, List<TagType> tagTypes) {
        Objects.requireNonNull(query, "query");
        Objects.requireNonNull(tagTypes, "tagTypes");
        if (offset < 0 || offset > query.length()) {
            return List.of();
        }
        String before = query.substring(0, offset);
        int wordStart = findPrefixStart(before);
        String prefix = before.substring(wordStart);

        if (prefix.startsWith("@")) {
            return tagNameCompletions(tagTypes, prefix.substring(1), wordStart, offset);
        }

        TagFilterContext filterContext = findEnclosingTagFilter(before);
        if (filterContext != null) {
            TagType tagType = findTagType(tagTypes, filterContext.tagName());
            if (tagType != null) {
                if (filterContext.attributeName() != null) {
                    Optional<TagAttribute> attr = tagType.attribute(filterContext.attributeName());
                    if (attr.isPresent()) {
                        return attributeValueCompletions(attr.get(), prefix, wordStart, offset);
                    }
                }
                return attributeNameCompletions(tagType, prefix, wordStart, offset);
            }
        }

        List<Completion> items = new ArrayList<>();
        String lower = prefix.toLowerCase(Locale.ROOT);
        for (TagType tagType : tagTypes) {
            if (lower.isEmpty() || tagType.name().toLowerCase(Locale.ROOT).startsWith(lower)) {
                items.add(new Completion("@" + tagType.name(), "@" + tagType.name(), "tag",
                        tagType.description(), wordStart, offset));
            }
        }
        for (String kw : KEYWORDS) {
            if (kw.startsWith(lower)) {
                items.add(new Completion(kw, kw, "keyword", "Boolean query operator", wordStart, offset));
            }
        }
        for (String selector : List.of("feature:", "rule:", "scenario:", "step:", "file:", "is:")) {
            if (selector.startsWith(lower)) {
                items.add(new Completion(selector, selector, "selector",
                        "Filter by " + selector.substring(0, selector.length() - 1), wordStart, offset));
            }
        }
        return List.copyOf(items);
    }

    /**
     * Evaluates {@code query} against every scenario in {@code tree} and returns matching scenario targets in
     * document order.
     *
     * @param tree  a parsed syntax tree
     * @param query PickleFlow query string (blank matches all scenarios)
     * @return matching scenario targets
     * @throws QuerySyntaxException if {@code query} is syntactically invalid
     */
    public static List<DocumentOutline.RunTarget> matchingScenarios(SyntaxTree tree, String query) {
        return matchingScenarios(tree, query, List.of());
    }

    /**
     * Evaluates a PickleFlow tag query against scenarios in {@code tree}, treating a tag type's aliases as the same
     * tag as its canonical name.
     *
     * @param tree     a parsed syntax tree
     * @param query    PickleFlow query string (blank matches all scenarios)
     * @param tagTypes known project {@code @Meta} tag types, or empty to match literal names only
     * @return matching scenario targets
     * @throws QuerySyntaxException if {@code query} is syntactically invalid
     */
    public static List<DocumentOutline.RunTarget> matchingScenarios(SyntaxTree tree, String query,
                                                                     List<TagType> tagTypes) {
        Objects.requireNonNull(tree, "tree");
        Objects.requireNonNull(query, "query");
        Objects.requireNonNull(tagTypes, "tagTypes");
        QueryExpression expression = QueryExpressions.withTagAliases(Queries.parse(query), tagTypes);
        List<DocumentOutline.RunTarget> matches = new ArrayList<>();
        collectMatchingScenarios(tree, tree.root(), null, null, expression, matches);
        return List.copyOf(matches);
    }

    private static void validateExpression(QueryExpression expr,
                                           List<QToken> tokens,
                                           List<TagType> tagTypes,
                                           UnknownTags unknownTags,
                                           List<Issue> issues) {
        switch (expr) {
            case AndQueryExpression(QueryExpression left, QueryExpression right) -> {
                validateExpression(left, tokens, tagTypes, unknownTags, issues);
                validateExpression(right, tokens, tagTypes, unknownTags, issues);
            }
            case OrQueryExpression(QueryExpression left, QueryExpression right) -> {
                validateExpression(left, tokens, tagTypes, unknownTags, issues);
                validateExpression(right, tokens, tagTypes, unknownTags, issues);
            }
            case NotQueryExpression(QueryExpression operand) ->
                    validateExpression(operand, tokens, tagTypes, unknownTags, issues);
            case TagQueryExpression tagExpr -> {
                TagType matched = findTagType(tagTypes, tagExpr.name());
                QToken tagToken = findTagToken(tokens, tagExpr.name());
                int start = tagToken != null ? tagToken.offset() : 0;
                int end = tagToken != null ? tagToken.end() : 0;
                if (matched == null) {
                    if (reports(unknownTags, tagExpr)) {
                        issues.add(new Issue(Diagnostic.Severity.WARNING, "QUERY_UNKNOWN_TAG",
                                "No @Meta annotation declares @" + tagExpr.name(), start, end));
                    }
                    return;
                }
                String attrPath = tagExpr.attribute().orElse(null);
                if (attrPath != null) {
                    int dot = attrPath.indexOf('.');
                    String topAttr = dot > 0 ? attrPath.substring(0, dot) : attrPath;
                    if (matched.attribute(topAttr).isEmpty()) {
                        QToken attrToken = findAttributeToken(tokens, start, topAttr);
                        int aStart = attrToken != null ? attrToken.offset() : start;
                        int aEnd = attrToken != null ? attrToken.end() : end;
                        issues.add(new Issue(Diagnostic.Severity.WARNING, "QUERY_UNKNOWN_ATTRIBUTE",
                                "Tag @" + matched.name() + " does not declare attribute '" + topAttr + "'",
                                aStart, aEnd));
                    }
                }
            }
            default -> {
                // structural selectors / match-all
            }
        }
    }

    private static boolean reports(UnknownTags unknownTags, TagQueryExpression tagExpr) {
        return switch (unknownTags) {
            case IGNORED -> false;
            case REPORTED -> true;
            case REPORTED_WHEN_FILTERED -> tagExpr.attribute().isPresent() || tagExpr.operator().isPresent()
                    || tagExpr.objectFilter().isPresent();
        };
    }

    private static @Nullable TagType findTagType(List<TagType> tagTypes, String name) {
        String wanted = name.startsWith("@") ? name.substring(1) : name;
        for (TagType type : tagTypes) {
            for (String candidate : type.names()) {
                if (candidate.equalsIgnoreCase(wanted)) {
                    return type;
                }
            }
        }
        return null;
    }

    private static @Nullable QToken findTagToken(List<QToken> tokens, String name) {
        for (QToken token : tokens) {
            if (token.kind() == QTokenKind.TAG && token.text().length() > 1
                    && token.text().substring(1).equalsIgnoreCase(name)) {
                return token;
            }
        }
        return null;
    }

    private static @Nullable QToken findAttributeToken(List<QToken> tokens, int afterOffset, String attrName) {
        for (QToken token : tokens) {
            if (token.offset() >= afterOffset && token.kind() == QTokenKind.WORD
                    && (token.text().equals(attrName) || token.text().startsWith(attrName + "."))) {
                return token;
            }
        }
        return null;
    }

    private record TagFilterContext(String tagName, @Nullable String attributeName) {}

    private static @Nullable TagFilterContext findEnclosingTagFilter(String before) {
        int depth = 0;
        for (int i = before.length() - 1; i >= 0; i--) {
            char c = before.charAt(i);
            if (c == ')') {
                depth++;
            } else if (c == '(') {
                if (depth > 0) {
                    depth--;
                    continue;
                }
                int tagEnd = i;
                while (tagEnd > 0 && Character.isWhitespace(before.charAt(tagEnd - 1))) {
                    tagEnd--;
                }
                int tagStart = tagEnd;
                while (tagStart > 0 && isTagChar(before.charAt(tagStart - 1))) {
                    tagStart--;
                }
                if (tagStart > 0 && before.charAt(tagStart - 1) == '@') {
                    String tagName = before.substring(tagStart, tagEnd);
                    String inside = before.substring(i + 1);
                    String attrName = trailingAttributeBeforeOperator(inside);
                    return new TagFilterContext(tagName, attrName);
                }
                return null;
            }
        }
        return null;
    }

    private static @Nullable String trailingAttributeBeforeOperator(String inside) {
        int lastComma = Math.max(inside.lastIndexOf(','), inside.lastIndexOf('('));
        String segment = lastComma >= 0 ? inside.substring(lastComma + 1) : inside;
        int opPos = -1;
        for (int i = 0; i < segment.length(); i++) {
            char c = segment.charAt(i);
            if (c == '=' || c == '!' || c == '>' || c == '<' || c == '~') {
                opPos = i;
                break;
            }
        }
        if (opPos <= 0) {
            return null;
        }
        String candidate = segment.substring(0, opPos).strip();
        return candidate.isEmpty() ? null : candidate;
    }

    private static List<Completion> tagNameCompletions(List<TagType> tagTypes, String prefix, int start, int end) {
        String lower = prefix.toLowerCase(Locale.ROOT);
        List<Completion> items = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        for (TagType type : tagTypes) {
            for (String name : type.names()) {
                if (name.toLowerCase(Locale.ROOT).startsWith(lower)
                        && seen.add(name.toLowerCase(Locale.ROOT))) {
                    items.add(new Completion("@" + name, "@" + name, type.id(), type.description(), start, end));
                }
            }
        }
        return List.copyOf(items);
    }

    private static List<Completion> attributeNameCompletions(TagType tagType, String prefix, int start, int end) {
        String lower = prefix.toLowerCase(Locale.ROOT);
        List<Completion> items = new ArrayList<>();
        for (TagAttribute attr : tagType.attributes()) {
            if (lower.isEmpty() || attr.name().toLowerCase(Locale.ROOT).startsWith(lower)) {
                String insert = attr.name() + " = ";
                items.add(new Completion(attr.name(), insert, attr.type().name(), "", start, end));
            }
        }
        return List.copyOf(items);
    }

    private static List<Completion> attributeValueCompletions(TagAttribute attr, String prefix, int start, int end) {
        String lower = prefix.toLowerCase(Locale.ROOT);
        List<Completion> items = new ArrayList<>();
        AttributeType type = attr.type();
        if (type.kind() == AttributeType.Kind.ENUM) {
            for (String constant : type.constants()) {
                if (constant.toLowerCase(Locale.ROOT).startsWith(lower)) {
                    items.add(new Completion(constant, constant, type.name(), "", start, end));
                }
            }
        } else if (type.kind() == AttributeType.Kind.BOOLEAN) {
            for (String bool : List.of("true", "false")) {
                if (bool.startsWith(lower)) {
                    items.add(new Completion(bool, bool, "boolean", "", start, end));
                }
            }
        }
        return List.copyOf(items);
    }

    private static int findPrefixStart(String before) {
        int i = before.length();
        while (i > 0) {
            char c = before.charAt(i - 1);
            if (Character.isLetterOrDigit(c) || c == '_' || c == '-' || c == '.' || c == ':') {
                i--;
            } else if (c == '@') {
                i--;
                break;
            } else {
                break;
            }
        }
        return i;
    }

    private static void collectMatchingScenarios(SyntaxTree tree,
                                                 SyntaxNode node,
                                                 @Nullable Feature currentFeature,
                                                 @Nullable Rule currentRule,
                                                 QueryExpression expression,
                                                 List<DocumentOutline.RunTarget> out) {
        for (SyntaxElement child : node.rawChildren()) {
            if (!(child instanceof SyntaxNode inner)) {
                continue;
            }
            switch (inner.kind()) {
                case FILE -> collectMatchingScenarios(tree, inner, currentFeature, currentRule, expression, out);
                case FEATURE -> {
                    Feature feature = new Feature("en", tree.extended(inner), nameOf(inner), "",
                            tagsOf(tree, inner), null, List.of(), List.of(), List.of(), null,
                            lineOf(tree, inner), 0);
                    collectMatchingScenarios(tree, inner, feature, null, expression, out);
                }
                case RULE -> {
                    Rule rule = new Rule(nameOf(inner), "", tagsOf(tree, inner), null, List.of());
                    collectMatchingScenarios(tree, inner, currentFeature, rule, expression, out);
                }
                case SCENARIO -> {
                    if (currentFeature == null) {
                        continue;
                    }
                    List<QueryTarget> targets = targetsForScenario(tree, currentFeature, currentRule, inner);
                    boolean matched = false;
                    for (QueryTarget target : targets) {
                        if (expression.matches(target)) {
                            matched = true;
                            break;
                        }
                    }
                    if (matched) {
                        out.add(new DocumentOutline.RunTarget(NodeKind.SCENARIO, nameOf(inner),
                                lineOf(tree, inner), inner.offset(), inner.end()));
                    }
                }
                default -> {
                    // ignore other top-level nodes
                }
            }
        }
    }

    private static List<QueryTarget> targetsForScenario(SyntaxTree tree,
                                                    Feature feature,
                                                    @Nullable Rule rule,
                                                    SyntaxNode scenarioNode) {
        String name = nameOf(scenarioNode);
        List<Tag> scenarioTags = tagsOf(tree, scenarioNode);
        List<StepNode> steps = stepsOf(scenarioNode);
        List<Examples> examples = new ArrayList<>();
        for (SyntaxElement child : scenarioNode.rawChildren()) {
            if (child instanceof SyntaxNode exNode && exNode.kind() == NodeKind.EXAMPLES) {
                examples.add(new Examples(nameOf(exNode), "", tagsOf(tree, exNode),
                        List.of(), List.of(), List.of(), null, lineOf(tree, exNode), 0));
            }
        }
        if (examples.isEmpty()) {
            Scenario scenario = new Scenario(name, "", scenarioTags, steps, List.of());
            return List.of(ModelQueryTarget.of(feature, rule, scenario));
        }
        List<QueryTarget> targets = new ArrayList<>(examples.size());
        for (Examples example : examples) {
            Scenario scenario = new Scenario(name, "", scenarioTags, steps, List.of(example));
            targets.add(ModelQueryTarget.of(feature, rule, scenario));
        }
        return targets;
    }

    private static List<StepNode> stepsOf(SyntaxNode container) {
        List<StepNode> steps = new ArrayList<>();
        for (SyntaxElement child : container.rawChildren()) {
            if (child instanceof SyntaxNode step && step.kind() == NodeKind.STEP) {
                SyntaxToken kw = step.keyword();
                SyntaxToken text = step.token(TokenKind.STEP_TEXT);
                StepKeyword keyword = kw != null && kw.kind().stepKeyword() != null
                        ? kw.kind().stepKeyword()
                        : StepKeyword.GIVEN;
                steps.add(new StepNode(keyword, text != null ? text.text() : "", null, null));
            }
        }
        return steps;
    }

    private static List<Tag> tagsOf(SyntaxTree tree, SyntaxNode node) {
        List<Tag> tags = new ArrayList<>();
        for (SyntaxNode block : node.nodes(NodeKind.TAGS)) {
            for (SyntaxNode tagNode : block.nodes(NodeKind.TAG)) {
                if (TagNodes.hasError(tagNode)) {
                    continue;
                }
                try {
                    tags.add(TagNodes.tag(tree, tagNode));
                } catch (Literals.LiteralException ignored) {
                    // leave malformed literals to syntax checks
                }
            }
        }
        return tags;
    }

    private static String nameOf(SyntaxNode node) {
        SyntaxToken token = node.token(TokenKind.NAME);
        return token != null ? token.text() : "";
    }

    private static int lineOf(SyntaxTree tree, SyntaxNode node) {
        SyntaxToken kw = node.keyword();
        int offset = kw != null ? kw.offset() : node.offset();
        return tree.line(offset);
    }

    private static List<QToken> tokenize(String s) {
        List<QToken> list = new ArrayList<>();
        int i = 0;
        while (i < s.length()) {
            char c = s.charAt(i);
            char next = i + 1 < s.length() ? s.charAt(i + 1) : 0;
            if (Character.isWhitespace(c)) {
                i++;
            } else if (c == '(' || c == ')' || c == '{' || c == '}' || c == ':' || c == ',') {
                QTokenKind kind = switch (c) {
                    case '(' -> QTokenKind.LPAREN;
                    case ')' -> QTokenKind.RPAREN;
                    case '{' -> QTokenKind.LBRACE;
                    case '}' -> QTokenKind.RBRACE;
                    case ':' -> QTokenKind.COLON;
                    default -> QTokenKind.COMMA;
                };
                list.add(new QToken(kind, String.valueOf(c), i, i + 1));
                i++;
            } else if (c == '&' && next == '&') {
                list.add(new QToken(QTokenKind.AND, "&&", i, i + 2));
                i += 2;
            } else if (c == '|' && next == '|') {
                list.add(new QToken(QTokenKind.OR, "||", i, i + 2));
                i += 2;
            } else if (c == '!' && next != '=') {
                list.add(new QToken(QTokenKind.NOT, "!", i, i + 1));
                i++;
            } else {
                int opLen = operatorLength(c, next);
                if (opLen > 0) {
                    list.add(new QToken(QTokenKind.OPERATOR, s.substring(i, i + opLen), i, i + opLen));
                    i += opLen;
                } else if (c == '"' || c == '\'') {
                    int start = i++;
                    while (i < s.length() && s.charAt(i) != c) {
                        if (s.charAt(i) == '\\' && i + 1 < s.length()) {
                            i++;
                        }
                        i++;
                    }
                    if (i < s.length()) {
                        i++;
                    }
                    list.add(new QToken(QTokenKind.STRING, s.substring(start, i), start, i));
                } else if (c == '@') {
                    int start = i++;
                    while (i < s.length() && isTagChar(s.charAt(i))) {
                        i++;
                    }
                    list.add(new QToken(QTokenKind.TAG, s.substring(start, i), start, i));
                } else {
                    int start = i;
                    while (i < s.length() && !endsWord(s, i)) {
                        i++;
                    }
                    String word = s.substring(start, i);
                    QTokenKind kind = switch (word.toLowerCase(Locale.ROOT)) {
                        case "and" -> QTokenKind.AND;
                        case "or" -> QTokenKind.OR;
                        case "not" -> QTokenKind.NOT;
                        default -> QTokenKind.WORD;
                    };
                    list.add(new QToken(kind, word, start, i));
                }
            }
        }
        return list;
    }

    private static int operatorLength(char c, char next) {
        if ((c == '!' || c == '>' || c == '<' || c == '~') && next == '=') {
            return 2;
        }
        if (c == '=' || c == '>' || c == '<') {
            return 1;
        }
        return 0;
    }

    private static boolean isTagChar(char c) {
        return Character.isLetterOrDigit(c) || c == '_' || c == '-' || c == '.';
    }

    private static boolean endsWord(String s, int i) {
        char c = s.charAt(i);
        char next = i + 1 < s.length() ? s.charAt(i + 1) : 0;
        return Character.isWhitespace(c)
                || c == '(' || c == ')' || c == '{' || c == '}' || c == ':' || c == ','
                || c == '"' || c == '\''
                || (c == '&' && next == '&') || (c == '|' && next == '|')
                || c == '!' || operatorLength(c, next) > 0;
    }
}
