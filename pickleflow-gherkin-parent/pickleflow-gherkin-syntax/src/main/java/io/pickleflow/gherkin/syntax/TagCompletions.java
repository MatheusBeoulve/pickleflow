package io.pickleflow.gherkin.syntax;

import io.pickleflow.gherkin.model.tag.AttributeType;
import io.pickleflow.gherkin.model.tag.MetaTarget;
import io.pickleflow.gherkin.model.tag.TagAttribute;
import io.pickleflow.gherkin.model.tag.TagType;
import io.pickleflow.gherkin.syntax.Completions.Item;
import io.pickleflow.gherkin.syntax.Completions.Kind;
import io.pickleflow.gherkin.syntax.tag.TagContext;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

/**
 * Completions inside tags: tag names, attributes and their values, and the signatures and documentation shown with
 * them.
 */
final class TagCompletions {

    private TagCompletions() {}

    static List<Item> completeTag(GherkinLanguage language, SyntaxTree tree, TagContext context, int cursor) {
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

        MetaTarget target = targetForTag(tree, tagNode);
        Set<String> existingNonRepeatable = existingTagNamesOnTarget(language, tree, tagNode);

        List<Item> items = new ArrayList<>();
        Set<String> emittedLabels = new HashSet<>();
        for (TagType type : language.tagTypes()) {
            if (type.targets().isEmpty() || (target != null && !type.targets().contains(target))) {
                continue;
            }
            if (!type.repeatable() && existingNonRepeatable.contains(type.name().toLowerCase(Locale.ROOT))) {
                continue;
            }
            addMatchingTagTypeItems(type, lowerPrefix, replaceStart, cursor, parenFollows, emittedLabels, items);
        }
        return items;
    }

    private static void addMatchingTagTypeItems(TagType type, String lowerPrefix, int replaceStart, int cursor,
                                                boolean parenFollows, Set<String> emittedLabels, List<Item> items) {
        String signature = tagSignature(type);
        String doc = tagDocumentation(type);
        if (lowerPrefix.isEmpty() || type.name().toLowerCase(Locale.ROOT).startsWith(lowerPrefix)) {
            if (emittedLabels.add(type.name().toLowerCase(Locale.ROOT))) {
                String insert = tagInsertText(type, type.name(), parenFollows);
                items.add(new Item(Kind.TAG, "@" + type.name(), insert, signature, doc, type.deprecated(),
                        replaceStart, cursor));
            }
            return;
        }
        for (String alias : type.aliases()) {
            if (alias.toLowerCase(Locale.ROOT).startsWith(lowerPrefix)
                    && emittedLabels.add(alias.toLowerCase(Locale.ROOT))) {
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
}
