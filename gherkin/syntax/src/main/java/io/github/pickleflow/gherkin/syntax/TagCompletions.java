package io.github.pickleflow.gherkin.syntax;

import io.github.pickleflow.gherkin.model.tag.AttributeType;
import io.github.pickleflow.gherkin.model.tag.MetaTarget;
import io.github.pickleflow.gherkin.model.tag.TagAttribute;
import io.github.pickleflow.gherkin.model.tag.TagType;
import io.github.pickleflow.gherkin.syntax.Completions.Item;
import io.github.pickleflow.gherkin.syntax.Completions.Kind;
import io.github.pickleflow.gherkin.syntax.Completions.TabStop;
import io.github.pickleflow.gherkin.syntax.tag.TagContext;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Completions inside tags: tag names, attributes and their values, and the signatures and documentation shown with
 * them.
 *
 * <p>Names match what is typed as a prefix, by the starts of their words or anywhere in them, in that order. Then come
 * the tags the element must have and does not, the tags and values this file already uses, most used first, and the
 * rest in declaration order; deprecated ones last. A tag is inserted with its required attributes, an attribute with
 * its value, each value a tab stop to fill in: {@code @Owner(team = "|")}, {@code mode = |READ|}.</p>
 */
final class TagCompletions {

    /** How deep a nested object's required attributes are written out when inserting. */
    private static final int MAX_SNIPPET_DEPTH = 4;
    /** How long a description may be to stand in for a tag's detail. */
    private static final int MAX_DETAIL_LENGTH = 48;

    private TagCompletions() {}

    static List<Item> completeTag(GherkinLanguage language, SyntaxTree tree, TagContext context, int cursor) {
        return switch (context.place()) {
            case NAME -> completeTagNames(language, tree, context, cursor);
            case ATTRIBUTE_NAME -> completeTagAttributes(language, tree, context, cursor);
            case VALUE -> completeTagValues(language, tree, context, cursor);
        };
    }

    // ------------------------------------------------------------------------------------------------
    // Tag names
    // ------------------------------------------------------------------------------------------------

    /** An item with what ranks it, lower first. */
    private record Ranked(Item item, boolean deprecated, int match, int group, int uses, int order) {

        static final Comparator<Ranked> ORDER = Comparator.comparing(Ranked::deprecated)
                .thenComparingInt(Ranked::match)
                .thenComparingInt(Ranked::group)
                .thenComparing(Comparator.comparingInt(Ranked::uses).reversed())
                .thenComparingInt(Ranked::order);

        static List<Item> sorted(List<Ranked> ranked) {
            List<Ranked> copy = new ArrayList<>(ranked);
            copy.sort(ORDER);
            List<Item> items = new ArrayList<>(copy.size());
            for (Ranked r : copy) {
                items.add(r.item());
            }
            return items;
        }
    }

    private static List<Item> completeTagNames(GherkinLanguage language, SyntaxTree tree, TagContext context,
                                               int cursor) {
        SyntaxNode tagNode = context.tag();
        SyntaxToken nameToken = tagNode.token(TokenKind.TAG);
        if (nameToken == null) {
            return List.of();
        }
        int replaceStart = Math.min(nameToken.offset(), cursor);
        int replaceEnd = Math.max(nameToken.end(), cursor);
        String typed = context.prefix();
        boolean parenFollows = hasParenAfter(tree.text(), nameToken.end());

        MetaTarget target = targetForTag(tree, tagNode);
        Set<String> existingNonRepeatable = existingTagNamesOnTarget(language, tree, tagNode);
        Set<String> inEffect = tagNamesInEffect(language, tree, tagNode);
        Map<String, Integer> uses = tagUses(language, tree, tagNode);

        List<Ranked> ranked = new ArrayList<>();
        Set<String> emittedLabels = new HashSet<>();
        int order = 0;
        for (TagType type : language.tagTypes()) {
            order++;
            if (type.targets().isEmpty() || (target != null && !type.targets().contains(target))) {
                continue;
            }
            String key = type.name().toLowerCase(Locale.ROOT);
            if (!type.repeatable() && existingNonRepeatable.contains(key)) {
                continue;
            }
            boolean requiredHere = target != null && type.requiredOn(target) && !inEffect.contains(key);
            int used = uses.getOrDefault(key, 0);
            int group = requiredHere ? 0 : used > 0 ? 1 : 2;

            int nameMatch = NameMatch.rank(type.name(), typed);
            if (nameMatch != NameMatch.NONE && emittedLabels.add(key)) {
                Item item = tagItem(type, type.name(), parenFollows, requiredHere, used, replaceStart, replaceEnd);
                ranked.add(new Ranked(item, type.deprecated(), nameMatch, group, used, order));
            }
            for (String alias : type.aliases()) {
                int aliasMatch = NameMatch.rank(alias, typed);
                boolean better = aliasMatch != NameMatch.NONE
                        && (nameMatch == NameMatch.NONE || aliasMatch < nameMatch);
                if (better && emittedLabels.add(alias.toLowerCase(Locale.ROOT))) {
                    Item item = tagItem(type, alias, parenFollows, requiredHere, used, replaceStart, replaceEnd);
                    ranked.add(new Ranked(item, type.deprecated(), aliasMatch, group, used, order));
                }
            }
        }
        return Ranked.sorted(ranked);
    }

    private static Item tagItem(TagType type, String written, boolean parenFollows, boolean requiredHere, int uses,
                                int replaceStart, int replaceEnd) {
        Snippet snippet = new Snippet().append("@").append(written);
        if (!parenFollows) {
            List<TagAttribute> required = requiredAttributes(type);
            if (!required.isEmpty()) {
                snippet.append("(");
                appendAssignments(snippet, required, 0);
                snippet.append(")");
            }
        }
        List<String> details = new ArrayList<>();
        if (requiredHere) {
            details.add("required here");
        }
        if (!written.equals(type.name())) {
            details.add("alias of @" + type.name());
        }
        if (uses > 0) {
            details.add("used " + uses + "× in this file");
        }
        if (details.isEmpty()) {
            details.add(shortDescription(type.description()));
        }
        return new Item(Kind.TAG, "@" + written, snippet.text(), String.join(" · ", details),
                tagDocumentation(type), type.deprecated(), replaceStart, replaceEnd, snippet.stops(),
                attributesTail(type));
    }

    // ------------------------------------------------------------------------------------------------
    // Attribute names
    // ------------------------------------------------------------------------------------------------

    private static List<Item> completeTagAttributes(GherkinLanguage language, SyntaxTree tree, TagContext context,
                                                    int cursor) {
        Optional<TagType> typeOpt = resolveContextTagType(language, tree, context);
        if (typeOpt.isEmpty()) {
            return List.of();
        }
        TagType type = typeOpt.get();
        String typed = context.prefix();
        int replaceStart = Math.max(0, cursor - typed.length());
        int replaceEnd = typedEnd(tree, replaceStart, cursor);
        boolean assigned = nextNonBlank(tree.text(), replaceEnd) == '=';

        Set<String> satisfied = new HashSet<>(context.given());
        if (assigned) {
            // the attribute being renamed is not given yet
            satisfied.remove(tree.text().substring(replaceStart, replaceEnd));
        }
        for (TagAttribute attr : type.attributes()) {
            if (satisfied.contains(attr.name()) || attr.aliases().stream().anyMatch(satisfied::contains)) {
                satisfied.add(attr.name());
                satisfied.addAll(attr.aliases());
            }
        }

        List<Ranked> ranked = new ArrayList<>();
        int order = 0;
        for (TagAttribute attr : type.attributes()) {
            order++;
            if (satisfied.contains(attr.name())) {
                continue;
            }
            int match = NameMatch.rank(attr.name(), typed);
            if (match == NameMatch.NONE) {
                continue;
            }
            Snippet snippet = new Snippet().append(attr.name());
            if (!assigned) {
                snippet.append(" = ");
                appendValue(snippet, attr, attr.defaultValue(), 0);
            }
            Item item = new Item(Kind.ATTRIBUTE, attr.name(), snippet.text(),
                    attr.required() ? "required" : "optional", attributeDocumentation(type, attr), type.deprecated(),
                    replaceStart, replaceEnd, snippet.stops(), attributeTail(attr));
            ranked.add(new Ranked(item, false, match, attr.required() ? 0 : 1, 0, order));
        }
        List<Item> items = Ranked.sorted(ranked);

        // A lone value: @Severity(|) takes the value of "value", or of the only attribute, directly
        if (context.given().isEmpty() && !assigned) {
            loneValueAttribute(type).ifPresent(valueAttr -> items.addAll(valueItems(language, tree, type, valueAttr,
                    valueAttr.type(), typed, replaceStart, replaceEnd)));
        }
        return items;
    }

    // ------------------------------------------------------------------------------------------------
    // Attribute values
    // ------------------------------------------------------------------------------------------------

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
        Optional<TagAttribute> attrOpt = "value".equals(attrName) && type.attribute("value").isEmpty()
                ? loneValueAttribute(type)
                : findAttribute(type, attrName);
        if (attrOpt.isEmpty()) {
            return List.of();
        }
        TagAttribute attr = attrOpt.get();
        String typed = context.prefix();
        int replaceStart = Math.max(0, cursor - typed.length());
        int replaceEnd = typedEnd(tree, replaceStart, cursor);
        AttributeType valueType = attr.type();
        if (valueType.array() && inList(tree.text(), replaceStart)) {
            valueType = new AttributeType(valueType.kind(), false, valueType.name(), valueType.constants(),
                    valueType.nested());
        }
        return valueItems(language, tree, type, attr, valueType, typed, replaceStart, replaceEnd);
    }

    /** The values {@code valueType} takes for {@code attr}, ranked; {@code valueType} is an array's element in a list. */
    private static List<Item> valueItems(GherkinLanguage language, SyntaxTree tree, TagType tagType, TagAttribute attr,
                                         AttributeType valueType, String typed, int replaceStart, int replaceEnd) {
        if (valueType.array()) {
            Snippet list = new Snippet();
            appendValue(list, attr, attr.defaultValue(), 0);
            Item item = new Item(Kind.VALUE, "[ ... ]", list.text(), valueType.written(),
                    attributeDocumentation(tagType, attr), tagType.deprecated(), replaceStart, replaceEnd,
                    list.stops(), "");
            return typed.isEmpty() || typed.startsWith("[") ? List.of(item) : List.of();
        }
        if (valueType.kind() == AttributeType.Kind.TAG) {
            TagType nested = valueType.nested();
            if (nested == null || !"{".startsWith(typed)) {
                return List.of();
            }
            Snippet object = new Snippet();
            appendObject(object, nested, 1);
            String label = nested.attributes().isEmpty() ? "{}" : "{ ... }";
            return List.of(new Item(Kind.VALUE, label, object.text(), nested.name(), tagDocumentation(nested),
                    nested.deprecated(), replaceStart, replaceEnd, object.stops(), attributesTail(nested)));
        }

        String defaultText = defaultValueText(valueType, attr.defaultValue());
        Map<String, Integer> written = writtenValues(language, tree, tagType, attr, replaceStart);
        // candidates by what they say, unquoted, so "x" and 'x' and x count as one; first written spelling wins
        Map<String, String> spelling = new LinkedHashMap<>();
        Map<String, Integer> uses = new HashMap<>();
        List<String> fixed = switch (valueType.kind()) {
            case ENUM -> valueType.constants();
            case BOOLEAN -> List.of("true", "false");
            default -> List.of();
        };
        for (String value : fixed) {
            spelling.putIfAbsent(valueKey(value), value);
        }
        if (defaultText != null) {
            spelling.putIfAbsent(valueKey(defaultText), defaultText);
        }
        for (Map.Entry<String, Integer> entry : written.entrySet()) {
            String key = valueKey(entry.getKey());
            if (!fixed.isEmpty() && !spelling.containsKey(key)) {
                continue; // a constant the type does not have
            }
            spelling.putIfAbsent(key, entry.getKey());
            uses.merge(key, entry.getValue(), Integer::sum);
        }

        String typedKey = unquote(typed);
        String defaultKey = defaultText == null ? null : valueKey(defaultText);
        List<Ranked> ranked = new ArrayList<>();
        int order = 0;
        for (Map.Entry<String, String> entry : spelling.entrySet()) {
            order++;
            String key = entry.getKey();
            int match = NameMatch.rank(unquote(entry.getValue()), typedKey);
            if (match == NameMatch.NONE) {
                continue;
            }
            int used = uses.getOrDefault(key, 0);
            List<String> tail = new ArrayList<>();
            if (key.equals(defaultKey)) {
                tail.add("default");
            }
            if (used > 0) {
                tail.add("used " + used + "×");
            }
            Item item = new Item(Kind.VALUE, entry.getValue(), entry.getValue(),
                    valueType.written() + " for @" + tagType.name() + "." + attr.name(),
                    valueDocumentation(tagType, attr, valueType), tagType.deprecated(), replaceStart, replaceEnd,
                    List.of(), String.join(" · ", tail));
            // a fixed set keeps its declaration order among values unused alike; free values go by use
            int group = fixed.isEmpty() && key.equals(defaultKey) && used == 0 ? 1 : 0;
            ranked.add(new Ranked(item, false, match, group, used, order));
        }
        return Ranked.sorted(ranked);
    }

    private static String valueDocumentation(TagType tagType, TagAttribute attr, AttributeType valueType) {
        String doc = attributeDocumentation(tagType, attr);
        return valueType.kind() == AttributeType.Kind.ENUM
                ? doc + "\nAllowed enum constants: " + String.join(", ", valueType.constants())
                : doc;
    }

    /** The values written for {@code attr} of tags and objects of {@code owner} in the file, with how often. */
    private static Map<String, Integer> writtenValues(GherkinLanguage language, SyntaxTree tree, TagType owner,
                                                      TagAttribute attr, int excluded) {
        Map<String, Integer> values = new LinkedHashMap<>();
        collectWrittenValues(language, tree, tree.root(), owner, attr, excluded, values);
        return values;
    }

    private static void collectWrittenValues(GherkinLanguage language, SyntaxTree tree, SyntaxNode node,
                                             TagType owner, TagAttribute attr, int excluded,
                                             Map<String, Integer> values) {
        Optional<TagType> type = Optional.empty();
        SyntaxNode arguments = null;
        if (node.kind() == NodeKind.TAG) {
            SyntaxToken name = node.token(TokenKind.TAG);
            arguments = node.node(NodeKind.ARGUMENTS);
            if (name != null && arguments != null) {
                type = language.tagType(name.text().substring(1));
            }
        } else if (node.kind() == NodeKind.OBJECT) {
            arguments = node;
            type = resolveObjectTagType(language, tree, node);
        }
        if (arguments != null && type.isPresent() && type.get().id().equals(owner.id())) {
            List<SyntaxNode> pairs = arguments.nodes(NodeKind.ATTRIBUTE);
            if (pairs.isEmpty()) {
                if (loneValueAttribute(owner).filter(lone -> lone.name().equals(attr.name())).isPresent()) {
                    addValues(arguments, false, excluded, values);
                }
            } else {
                for (SyntaxNode pair : pairs) {
                    SyntaxToken key = pair.token(TokenKind.WORD);
                    if (key != null && (key.text().equals(attr.name()) || attr.aliases().contains(key.text()))) {
                        addValues(pair, true, excluded, values);
                    }
                }
            }
        }
        for (SyntaxNode child : node.nodes()) {
            collectWrittenValues(language, tree, child, owner, attr, excluded, values);
        }
    }

    /** The plain values of an argument list, an attribute ({@code afterEquals}) or a list, in order. */
    private static void addValues(SyntaxNode node, boolean afterEquals, int excluded, Map<String, Integer> values) {
        boolean started = !afterEquals;
        for (SyntaxElement child : node.children()) {
            if (child instanceof SyntaxToken token && token.kind() == TokenKind.EQUALS) {
                started = true;
            } else if (started && child instanceof SyntaxToken token) {
                if (isValueToken(token.kind()) && token.offset() != excluded && isClosed(token)) {
                    values.merge(token.text(), 1, Integer::sum);
                }
            } else if (started && child instanceof SyntaxNode inner && inner.kind() == NodeKind.LIST) {
                addValues(inner, false, excluded, values);
            }
            // nested objects hold other attributes
        }
    }

    private static boolean isValueToken(TokenKind kind) {
        return kind == TokenKind.STRING || kind == TokenKind.NUMBER || kind == TokenKind.WORD;
    }

    /** Whether a string token has its closing quote; every other token is whole. */
    private static boolean isClosed(SyntaxToken token) {
        if (token.kind() != TokenKind.STRING) {
            return true;
        }
        String text = token.text();
        return text.length() >= 2 && text.charAt(text.length() - 1) == text.charAt(0);
    }

    /** A value as it reads, without quotes or case, so {@code "x"}, {@code 'X'} and {@code x} are one. */
    private static String valueKey(String written) {
        return unquote(written).toLowerCase(Locale.ROOT);
    }

    private static String unquote(String text) {
        if (text.isEmpty() || (text.charAt(0) != '"' && text.charAt(0) != '\'')) {
            return text;
        }
        char quote = text.charAt(0);
        int end = text.length() > 1 && text.charAt(text.length() - 1) == quote ? text.length() - 1 : text.length();
        return text.substring(1, end);
    }

    /** The default as a tag writes it, or {@code null} when there is none worth offering. */
    private static @Nullable String defaultValueText(AttributeType type, @Nullable Object value) {
        if (value == null || value instanceof List<?> || value instanceof Map<?, ?>) {
            return null;
        }
        return switch (type.kind()) {
            case STRING, CHAR, CLASS -> {
                String text = String.valueOf(value);
                yield text.isEmpty() ? null : quote(text);
            }
            default -> String.valueOf(value);
        };
    }

    // ------------------------------------------------------------------------------------------------
    // Inserted text
    // ------------------------------------------------------------------------------------------------

    /** Inserted text with the parts to fill in. */
    private static final class Snippet {
        private final StringBuilder text = new StringBuilder();
        private final List<TabStop> stops = new ArrayList<>();

        Snippet append(String part) {
            text.append(part);
            return this;
        }

        Snippet stop(String name, String value, List<String> choices) {
            int start = text.length();
            text.append(value);
            stops.add(new TabStop(start, text.length(), name, choices));
            return this;
        }

        String text() {
            return text.toString();
        }

        List<TabStop> stops() {
            return stops;
        }
    }

    /** {@code a = 1, b = "|"}, or the lone value of a type whose one required attribute takes it. */
    private static void appendAssignments(Snippet out, List<TagAttribute> required, int depth) {
        if (required.size() == 1 && "value".equals(required.get(0).name())) {
            appendValue(out, required.get(0), null, depth);
            return;
        }
        for (int i = 0; i < required.size(); i++) {
            if (i > 0) {
                out.append(", ");
            }
            out.append(required.get(i).name()).append(" = ");
            appendValue(out, required.get(i), null, depth);
        }
    }

    /** A value for {@code attr}: {@code defaultValue} if given, else a placeholder, as a tab stop. */
    private static void appendValue(Snippet out, TagAttribute attr, @Nullable Object defaultValue, int depth) {
        AttributeType type = attr.type();
        String name = attr.name();
        if (type.array()) {
            out.append("[").stop(name, "", choices(type)).append("]");
            return;
        }
        switch (type.kind()) {
            case STRING, CHAR, CLASS -> out.append("\"")
                    .stop(name, defaultValue == null ? "" : escape(String.valueOf(defaultValue)), List.of())
                    .append("\"");
            case BOOLEAN -> out.stop(name, defaultValue == null ? "false" : String.valueOf(defaultValue),
                    choices(type));
            case BYTE, SHORT, INT, LONG -> out.stop(name, defaultValue == null ? "0" : String.valueOf(defaultValue),
                    List.of());
            case FLOAT, DOUBLE -> out.stop(name, defaultValue == null ? "0.0" : String.valueOf(defaultValue),
                    List.of());
            case ENUM -> out.stop(name, defaultValue != null ? String.valueOf(defaultValue)
                    : type.constants().isEmpty() ? "" : type.constants().get(0), choices(type));
            case TAG -> appendObject(out, type.nested(), depth + 1);
        }
    }

    /** {@code { a = 1 }} with the nested type's required attributes, or {@code { | }} when it requires none. */
    private static void appendObject(Snippet out, @Nullable TagType nested, int depth) {
        if (nested == null || nested.attributes().isEmpty() || depth > MAX_SNIPPET_DEPTH) {
            out.append("{}");
            return;
        }
        List<TagAttribute> required = requiredAttributes(nested);
        out.append("{ ");
        if (required.isEmpty()) {
            out.stop(nested.name(), "", List.of());
        } else {
            appendAssignments(out, required, depth);
        }
        out.append(" }");
    }

    private static List<String> choices(AttributeType type) {
        return switch (type.kind()) {
            case ENUM -> type.constants();
            case BOOLEAN -> List.of("true", "false");
            default -> List.of();
        };
    }

    private static String quote(String text) {
        return "\"" + escape(text) + "\"";
    }

    private static String escape(String text) {
        return text.replace("\\", "\\\\").replace("\"", "\\\"");
    }

    /** The required attributes of {@code type}, an attribute and its aliases counting once. */
    private static List<TagAttribute> requiredAttributes(TagType type) {
        Set<String> covered = new HashSet<>();
        List<TagAttribute> required = new ArrayList<>();
        for (TagAttribute attr : type.attributes()) {
            if (attr.required() && !covered.contains(attr.name())
                    && attr.aliases().stream().noneMatch(covered::contains)) {
                required.add(attr);
                covered.add(attr.name());
                covered.addAll(attr.aliases());
            }
        }
        return required;
    }

    /** The attribute a lone value feeds: {@code value}, or the only attribute of a type that declares one. */
    private static Optional<TagAttribute> loneValueAttribute(TagType type) {
        Optional<TagAttribute> value = findAttribute(type, "value");
        if (value.isPresent()) {
            return value;
        }
        return type.attributes().size() == 1 ? Optional.of(type.attributes().get(0)) : Optional.empty();
    }

    // ------------------------------------------------------------------------------------------------
    // Where things are
    // ------------------------------------------------------------------------------------------------

    /** Where the word, number or string typed from {@code start} ends: its whole token, so it is replaced. */
    private static int typedEnd(SyntaxTree tree, int start, int cursor) {
        SyntaxToken token = tree.tokenAt(start);
        if (token == null || token.offset() != start || !isValueToken(token.kind()) || token.end() < cursor) {
            return cursor;
        }
        if (token.kind() == TokenKind.STRING && !isClosed(token)) {
            return cursor;
        }
        return token.end();
    }

    /** Whether the value at {@code start} is an element of a list: {@code [} or {@code ,} before it. */
    private static boolean inList(String text, int start) {
        int at = start - 1;
        while (at >= 0 && (text.charAt(at) == ' ' || text.charAt(at) == '\t')) {
            at--;
        }
        return at >= 0 && (text.charAt(at) == '[' || text.charAt(at) == ',');
    }

    private static char nextNonBlank(String text, int from) {
        int at = from;
        while (at < text.length() && (text.charAt(at) == ' ' || text.charAt(at) == '\t')) {
            at++;
        }
        return at < text.length() ? text.charAt(at) : '\0';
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

    private static boolean isTaggable(NodeKind kind) {
        return kind == NodeKind.FEATURE || kind == NodeKind.RULE || kind == NodeKind.SCENARIO
                || kind == NodeKind.EXAMPLES;
    }

    static Set<String> existingTagNamesOnTarget(GherkinLanguage language, SyntaxTree tree, SyntaxNode self) {
        List<SyntaxNode> path = tree.nodesAt(Math.min(self.offset(), Math.max(0, tree.text().length() - 1)));
        for (int i = path.size() - 1; i >= 0; i--) {
            if (isTaggable(path.get(i).kind())) {
                Set<String> names = new HashSet<>();
                addTagNames(language, path.get(i), self, names);
                return names;
            }
        }
        return Set.of();
    }

    /** The names of the tags on the element {@code self} tags and on the elements holding it, lower case. */
    private static Set<String> tagNamesInEffect(GherkinLanguage language, SyntaxTree tree, SyntaxNode self) {
        Set<String> names = new HashSet<>();
        for (SyntaxNode node : tree.nodesAt(Math.min(self.offset(), Math.max(0, tree.text().length() - 1)))) {
            if (isTaggable(node.kind())) {
                addTagNames(language, node, self, names);
            }
        }
        return names;
    }

    private static void addTagNames(GherkinLanguage language, SyntaxNode holder, SyntaxNode self, Set<String> names) {
        for (SyntaxNode block : holder.nodes(NodeKind.TAGS)) {
            for (SyntaxNode tagNode : block.nodes(NodeKind.TAG)) {
                if (tagNode != self) {
                    String key = tagKey(language, tagNode);
                    if (key != null) {
                        names.add(key);
                    }
                }
            }
        }
    }

    /** How often each tag, by its type's name in lower case, is written in the file, {@code self} left out. */
    private static Map<String, Integer> tagUses(GherkinLanguage language, SyntaxTree tree, SyntaxNode self) {
        Map<String, Integer> uses = new HashMap<>();
        countTagUses(language, tree.root(), self, uses);
        return uses;
    }

    private static void countTagUses(GherkinLanguage language, SyntaxNode node, SyntaxNode self,
                                     Map<String, Integer> uses) {
        for (SyntaxNode child : node.nodes()) {
            if (child.kind() == NodeKind.TAG) {
                String key = child == self ? null : tagKey(language, child);
                if (key != null) {
                    uses.merge(key, 1, Integer::sum);
                }
            } else {
                countTagUses(language, child, self, uses);
            }
        }
    }

    /** A tag's type's name in lower case, or its own name when no type has it. */
    private static @Nullable String tagKey(GherkinLanguage language, SyntaxNode tagNode) {
        SyntaxToken tok = tagNode.token(TokenKind.TAG);
        if (tok == null) {
            return null;
        }
        String raw = tok.text().startsWith("@") ? tok.text().substring(1) : tok.text();
        return language.tagType(raw).map(found -> found.name().toLowerCase(Locale.ROOT))
                .orElse(raw.toLowerCase(Locale.ROOT));
    }

    private static boolean hasParenAfter(String text, int offset) {
        return nextNonBlank(text, offset) == '(';
    }

    // ------------------------------------------------------------------------------------------------
    // Signatures and documentation
    // ------------------------------------------------------------------------------------------------

    /** {@code (team: String, mode: Mode = READ)}, or empty for a type without attributes. */
    private static String attributesTail(TagType type) {
        if (type.attributes().isEmpty()) {
            return "";
        }
        StringBuilder out = new StringBuilder("(");
        appendAttributesSignature(out, type.attributes());
        return out.append(')').toString();
    }

    /** {@code : int = 2}, {@code : String}. */
    private static String attributeTail(TagAttribute attr) {
        return ": " + attr.type().written()
                + (attr.required() ? "" : " = " + formatDefault(attr.type(), attr.defaultValue()));
    }

    /** The first line of a description, shortened to fit a detail column. */
    private static String shortDescription(String description) {
        String line = description.strip();
        int newline = line.indexOf('\n');
        if (newline >= 0) {
            line = line.substring(0, newline).strip();
        }
        return line.length() <= MAX_DETAIL_LENGTH ? line : line.substring(0, MAX_DETAIL_LENGTH - 1) + "…";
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
        if (!type.required().isEmpty()) {
            out.append(" required on [");
            for (int i = 0; i < type.required().size(); i++) {
                if (i > 0) {
                    out.append(", ");
                }
                out.append(type.required().get(i).name());
            }
            out.append(']');
        }
        return out.toString();
    }

    private static void appendAttributesSignature(StringBuilder out, List<TagAttribute> attrs) {
        for (int i = 0; i < attrs.size(); i++) {
            if (i > 0) {
                out.append(", ");
            }
            TagAttribute attr = attrs.get(i);
            out.append(attr.name()).append(": ").append(attr.type().written());
            if (!attr.required()) {
                out.append(" = ").append(formatDefault(attr.type(), attr.defaultValue()));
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
        return attr.type().written()
                + (attr.required() ? " (required)" : " = " + formatDefault(attr.type(), attr.defaultValue()));
    }

    static String attributeDocumentation(TagType type, TagAttribute attr) {
        StringBuilder doc = new StringBuilder();
        doc.append(attr.required()
                ? "Required attribute"
                : "Optional attribute (default: `" + formatDefault(attr.type(), attr.defaultValue()) + "`)");
        doc.append(" of `@").append(type.name()).append("` (`").append(attr.type().written()).append("`).");
        if (!attr.aliases().isEmpty()) {
            doc.append("\nAliases: ").append(String.join(", ", attr.aliases()));
        }
        return doc.toString();
    }

    /** A default as a tag writes it: an enum constant bare, text quoted. */
    static String formatDefault(AttributeType type, @Nullable Object value) {
        if (type.kind() == AttributeType.Kind.ENUM && value instanceof String constant) {
            return constant;
        }
        if (type.kind() == AttributeType.Kind.ENUM && value instanceof List<?> list) {
            List<String> constants = new ArrayList<>();
            for (Object item : list) {
                constants.add(String.valueOf(item));
            }
            return "[" + String.join(", ", constants) + "]";
        }
        return formatDefault(value);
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
}
