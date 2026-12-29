package io.github.pickleflow.gherkin.syntax;

import io.github.pickleflow.gherkin.model.tag.MetaTarget;
import io.github.pickleflow.gherkin.model.tag.TagType;
import io.github.pickleflow.gherkin.syntax.QuickFixes.Fix;
import io.github.pickleflow.gherkin.syntax.QuickFixes.Kind;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import static io.github.pickleflow.gherkin.syntax.FixEdits.detectEol;
import static io.github.pickleflow.gherkin.syntax.FixEdits.findEnclosing;
import static io.github.pickleflow.gherkin.syntax.FixEdits.findTagNode;
import static io.github.pickleflow.gherkin.syntax.FixEdits.onlyHorizontalSpace;
import static io.github.pickleflow.gherkin.syntax.FixEdits.removeSpanCleanly;
import static io.github.pickleflow.gherkin.syntax.FixEdits.resolvedTagName;

/**
 * The fixes of tags and the header they need: the Extended Gherkin directive, tags apart, a required tag added, an
 * unknown one renamed or removed.
 */
final class TagFixes {

    private TagFixes() {}

    static List<Fix> addExtendedHeader(SyntaxTree tree, Diagnostic diagnostic) {
        String text = tree.text();
        if (text.isEmpty() || diagnostic.offset() >= text.length()) {
            return List.of();
        }
        SyntaxNode feature = findEnclosing(tree, diagnostic.offset(), NodeKind.FEATURE);
        if (feature == null || tree.extended(feature)) {
            return List.of();
        }
        TextEdit edit = promoteExtendedEdit(tree, feature);
        return List.of(new Fix(Kind.ADD_EXTENDED_HEADER, Map.of(), diagnostic, List.of(edit), true));
    }

    static List<Fix> separateTags(SyntaxTree tree, Diagnostic diagnostic) {
        String text = tree.text();
        int at = diagnostic.offset();
        if (at <= 0 || at >= text.length() || Character.isWhitespace(text.charAt(at - 1))) {
            return List.of();
        }
        return List.of(new Fix(Kind.SEPARATE_TAGS, Map.of(), diagnostic,
                List.of(TextEdit.insert(at, " ")), true));
    }

    static TextEdit promoteExtendedEdit(SyntaxTree tree, SyntaxNode feature) {
        String text = tree.text();
        List<SyntaxNode> features = tree.root().nodes(NodeKind.FEATURE);
        int featureIndex = features.indexOf(feature);
        int searchFrom = featureIndex > 0 ? features.get(featureIndex - 1).end() : 0;
        SyntaxToken lastExtended = findLastExtendedDirective(tree, searchFrom, feature.offset());
        if (lastExtended != null) {
            return TextEdit.replace(lastExtended.offset(), lastExtended.end(), "# extended: true");
        }
        int insertAt = tree.lineStart(tree.line(feature.offset()));
        return TextEdit.insert(insertAt, "# extended: true" + detectEol(text));
    }

    private static @Nullable SyntaxToken findLastExtendedDirective(SyntaxTree tree, int from, int to) {
        String text = tree.text();
        SyntaxToken found = null;
        for (SyntaxElement child : tree.root().rawChildren()) {
            if (child instanceof SyntaxToken token && token.kind() == TokenKind.DIRECTIVE
                    && token.offset() >= from && token.end() <= to
                    && Directives.extended(text, token.offset(), token.end()) != null) {
                found = token;
            }
        }
        return found;
    }

    // ------------------------------------------------------------------------------------------------
    // ADD_REQUIRED_TAG
    // ------------------------------------------------------------------------------------------------

    static List<Fix> addRequiredTag(GherkinLanguage language, SyntaxTree tree, Diagnostic diagnostic) {
        String tagName = diagnostic.arguments().get("tag");
        MetaTarget target = metaTarget(diagnostic.arguments().get("target"));
        TagType type = tagName != null ? language.tagType(tagName).orElse(null) : null;
        if (type == null || target == null) {
            return List.of();
        }
        // the innermost element that may carry the tag: the one missing it, then those enclosing it
        SyntaxNode carrier = null;
        for (MetaTarget candidate : selfAndEnclosing(target)) {
            if (carrier == null && type.targets().contains(candidate)) {
                carrier = findEnclosing(tree, diagnostic.offset(), nodeKind(candidate));
            }
        }
        SyntaxToken keyword = carrier != null ? carrier.keyword() : null;
        if (keyword == null) {
            return List.of();
        }
        String text = tree.text();
        int lineStart = tree.lineStart(tree.line(keyword.offset()));
        if (!onlyHorizontalSpace(text, lineStart, keyword.offset())) {
            return List.of();
        }
        String tag = AttributeFixes.requiredTagText(type);
        String line = text.substring(lineStart, keyword.offset()) + tag + detectEol(text);
        List<TextEdit> edits = new ArrayList<>(2);
        SyntaxNode feature = findEnclosing(tree, diagnostic.offset(), NodeKind.FEATURE);
        TextEdit header = tag.indexOf('(') >= 0 && feature != null && !tree.extended(feature)
                ? promoteExtendedEdit(tree, feature) : null;
        if (header != null && header.offset() == lineStart && header.end() == lineStart) {
            // two insertions at one place: one edit, the header first
            edits.add(TextEdit.insert(lineStart, header.replacement() + line));
        } else {
            if (header != null) {
                edits.add(header);
            }
            edits.add(TextEdit.insert(lineStart, line));
        }
        return List.of(new Fix(Kind.ADD_REQUIRED_TAG, Diagnostic.argumentMap("tag", type.name()), diagnostic, edits,
                true));
    }

    private static @Nullable MetaTarget metaTarget(@Nullable String name) {
        for (MetaTarget target : MetaTarget.values()) {
            if (target.name().equals(name)) {
                return target;
            }
        }
        return null;
    }

    /** {@code target}, then the kinds of element that may enclose it, innermost first. */
    private static List<MetaTarget> selfAndEnclosing(MetaTarget target) {
        return switch (target) {
            case EXAMPLES -> List.of(MetaTarget.EXAMPLES, MetaTarget.SCENARIO, MetaTarget.RULE, MetaTarget.FEATURE);
            case SCENARIO -> List.of(MetaTarget.SCENARIO, MetaTarget.RULE, MetaTarget.FEATURE);
            case RULE -> List.of(MetaTarget.RULE, MetaTarget.FEATURE);
            case FEATURE -> List.of(MetaTarget.FEATURE);
        };
    }

    private static NodeKind nodeKind(MetaTarget target) {
        return switch (target) {
            case FEATURE -> NodeKind.FEATURE;
            case RULE -> NodeKind.RULE;
            case SCENARIO -> NodeKind.SCENARIO;
            case EXAMPLES -> NodeKind.EXAMPLES;
        };
    }

    // ------------------------------------------------------------------------------------------------
    // REMOVE_TAG / RENAME_TAG
    // ------------------------------------------------------------------------------------------------

    static List<Fix> removeTag(SyntaxTree tree, Diagnostic diagnostic) {
        SyntaxNode tagNode = findTagNode(tree, diagnostic);
        if (tagNode == null) {
            return List.of();
        }
        String tagName = resolvedTagName(diagnostic, tagNode);
        return List.of(new Fix(Kind.REMOVE_TAG, Diagnostic.argumentMap("tag", tagName), diagnostic,
                List.of(removeTagEdit(tree, tagNode)), false));
    }

    static List<Fix> fixUnknownTag(GherkinLanguage language, SyntaxTree tree, Diagnostic diagnostic) {
        SyntaxNode tagNode = findTagNode(tree, diagnostic);
        if (tagNode == null) {
            return List.of();
        }
        SyntaxToken nameToken = tagNode.token(TokenKind.TAG);
        if (nameToken == null || nameToken.length() <= 1) {
            return List.of();
        }
        String unknownName = resolvedTagName(diagnostic, tagNode);
        MetaTarget target = TagLookups.targetForTag(tree, tagNode);
        Set<String> existingNonRepeatable = TagLookups.existingTagNamesOnTarget(language, tree, tagNode);

        List<NameSimilarity.CandidateMatch> rawMatches = new ArrayList<>();
        for (TagType type : language.tagTypes()) {
            if (target != null && !type.targets().contains(target)) {
                continue;
            }
            if (!type.repeatable() && existingNonRepeatable.contains(type.name().toLowerCase(Locale.ROOT))) {
                continue;
            }
            NameSimilarity.addCandidateMatch(rawMatches, unknownName, type.name(), false);
            for (String alias : type.aliases()) {
                NameSimilarity.addCandidateMatch(rawMatches, unknownName, alias, true);
            }
        }

        List<NameSimilarity.CandidateMatch> top = NameSimilarity.topMatches(rawMatches, unknownName, false);
        List<Fix> fixes = new ArrayList<>(top.size() + 1);
        for (int i = 0; i < top.size(); i++) {
            NameSimilarity.CandidateMatch match = top.get(i);
            boolean preferred = i == 0 && NameSimilarity.isUnambiguousBest(match, top);
            TextEdit renameEdit = TextEdit.replace(nameToken.offset(), nameToken.end(), "@" + match.candidate());
            fixes.add(new Fix(Kind.RENAME_TAG, Diagnostic.argumentMap("from", unknownName, "to", match.candidate()),
                    diagnostic, List.of(renameEdit), preferred));
        }
        fixes.add(new Fix(Kind.REMOVE_TAG, Diagnostic.argumentMap("tag", unknownName), diagnostic,
                List.of(removeTagEdit(tree, tagNode)), false));
        return List.copyOf(fixes);
    }

    private static TextEdit removeTagEdit(SyntaxTree tree, SyntaxNode tagNode) {
        return removeSpanCleanly(tree, tagNode.offset(), tagNode.end());
    }
}
