package io.github.pickleflow.gherkin.syntax;

import io.github.pickleflow.gherkin.model.tag.AttributeType;
import io.github.pickleflow.gherkin.model.tag.MetaTarget;
import io.github.pickleflow.gherkin.model.tag.TagAttribute;
import io.github.pickleflow.gherkin.model.tag.TagType;
import io.github.pickleflow.gherkin.syntax.Completions.Item;
import io.github.pickleflow.gherkin.syntax.Completions.Kind;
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

import static io.github.pickleflow.gherkin.syntax.TagDescriptions.attributeDocumentation;
import static io.github.pickleflow.gherkin.syntax.TagDescriptions.attributeTail;
import static io.github.pickleflow.gherkin.syntax.TagDescriptions.attributesTail;
import static io.github.pickleflow.gherkin.syntax.TagDescriptions.shortDescription;
import static io.github.pickleflow.gherkin.syntax.TagDescriptions.tagDocumentation;
import static io.github.pickleflow.gherkin.syntax.TagLookups.existingTagNamesOnTarget;
import static io.github.pickleflow.gherkin.syntax.TagLookups.findAttribute;
import static io.github.pickleflow.gherkin.syntax.TagLookups.hasParenAfter;
import static io.github.pickleflow.gherkin.syntax.TagLookups.inList;
import static io.github.pickleflow.gherkin.syntax.TagLookups.nextNonBlank;
import static io.github.pickleflow.gherkin.syntax.TagLookups.resolveContextTagType;
import static io.github.pickleflow.gherkin.syntax.TagLookups.resolveObjectTagType;
import static io.github.pickleflow.gherkin.syntax.TagLookups.tagNamesInEffect;
import static io.github.pickleflow.gherkin.syntax.TagLookups.tagUses;
import static io.github.pickleflow.gherkin.syntax.TagLookups.targetForTag;
import static io.github.pickleflow.gherkin.syntax.TagLookups.typedEnd;
import static io.github.pickleflow.gherkin.syntax.TagSnippets.appendAssignments;
import static io.github.pickleflow.gherkin.syntax.TagSnippets.appendObject;
import static io.github.pickleflow.gherkin.syntax.TagSnippets.appendValue;
import static io.github.pickleflow.gherkin.syntax.TagSnippets.loneValueAttribute;
import static io.github.pickleflow.gherkin.syntax.TagSnippets.quote;
import static io.github.pickleflow.gherkin.syntax.TagSnippets.requiredAttributes;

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
    static final int MAX_SNIPPET_DEPTH = 4;
    /** How long a description may be to stand in for a tag's detail. */
    static final int MAX_DETAIL_LENGTH = 48;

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
        TagSnippets.Snippet snippet = new TagSnippets.Snippet().append("@").append(written);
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
            TagSnippets.Snippet snippet = new TagSnippets.Snippet().append(attr.name());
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
            TagSnippets.Snippet list = new TagSnippets.Snippet();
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
            TagSnippets.Snippet object = new TagSnippets.Snippet();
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

    static boolean isValueToken(TokenKind kind) {
        return kind == TokenKind.STRING || kind == TokenKind.NUMBER || kind == TokenKind.WORD;
    }

    /** Whether a string token has its closing quote; every other token is whole. */
    static boolean isClosed(SyntaxToken token) {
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
}
