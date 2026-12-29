package io.github.pickleflow.gherkin.syntax;

import io.github.pickleflow.gherkin.model.tag.AttributeType;
import io.github.pickleflow.gherkin.model.tag.MetaTarget;
import io.github.pickleflow.gherkin.model.tag.TagAttribute;
import io.github.pickleflow.gherkin.model.tag.TagType;
import io.github.pickleflow.gherkin.syntax.tag.TagContext;
import org.jspecify.annotations.Nullable;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Reads what a tag completion completes: the tag type an attribute or value belongs to, the element the tag is on,
 * the tags already in effect there and how often each is used, and what the cursor follows.
 */
final class TagLookups {

    private TagLookups() {}

    /** Where the word, number or string typed from {@code start} ends: its whole token, so it is replaced. */
    static int typedEnd(SyntaxTree tree, int start, int cursor) {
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
    static boolean inList(String text, int start) {
        int at = start - 1;
        while (at >= 0 && (text.charAt(at) == ' ' || text.charAt(at) == '\t')) {
            at--;
        }
        return at >= 0 && (text.charAt(at) == '[' || text.charAt(at) == ',');
    }

    static char nextNonBlank(String text, int from) {
        int at = from;
        while (at < text.length() && (text.charAt(at) == ' ' || text.charAt(at) == '\t')) {
            at++;
        }
        return at < text.length() ? text.charAt(at) : '\0';
    }

    static Optional<TagType> resolveContextTagType(GherkinLanguage language, SyntaxTree tree,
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
    static Set<String> tagNamesInEffect(GherkinLanguage language, SyntaxTree tree, SyntaxNode self) {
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
    static Map<String, Integer> tagUses(GherkinLanguage language, SyntaxTree tree, SyntaxNode self) {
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

    static boolean hasParenAfter(String text, int offset) {
        return nextNonBlank(text, offset) == '(';
    }

    /** Whether a token is a value: a string, a number or a word. */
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
}
