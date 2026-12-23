package io.github.pickleflow.gherkin.syntax;

import io.github.pickleflow.gherkin.syntax.tag.TagNodes;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;

/**
 * Formats the tags of a document for a {@link FormatSession}: flags, annotation tags and their values, wrapped when too
 * long, and tags written over several lines with comments kept as written.
 */
final class TagFormatting {

    private final FormatSession session;

    TagFormatting(FormatSession session) {
        this.session = session;
    }

    void formatTags(SyntaxNode tagsNode, int depth) {
        if (tagsNode.rawChildren().length == 0) {
            return;
        }
        if (isBrokenTags(tagsNode)) {
            session.reindentNodeLines(tagsNode, depth);
            return;
        }
        String m = session.margin(depth);
        List<String> plainFlags = new ArrayList<>();
        boolean lineOpen = false;
        int lastTagLine = -1;
        for (SyntaxElement child : tagsNode.rawChildren()) {
            switch (child) {
                case SyntaxNode inner -> {
                    if (inner.kind() != NodeKind.TAG) {
                        if (lineOpen) {
                            session.out.append(session.eol);
                            lineOpen = false;
                        }
                        flushFlags(plainFlags, m);
                        session.formatNode(inner, depth);
                        lastTagLine = -1;
                        continue;
                    }
                    SyntaxNode args = inner.node(NodeKind.ARGUMENTS);
                    if (args == null) {
                        if (lineOpen) {
                            session.out.append(session.eol);
                            lineOpen = false;
                        }
                        SyntaxToken tagToken = inner.token(TokenKind.TAG);
                        if (tagToken != null) {
                            plainFlags.add(tagToken.text());
                            lastTagLine = session.tree.line(inner.end() - 1);
                        }
                    } else {
                        if (lineOpen) {
                            session.out.append(session.eol);
                            lineOpen = false;
                        }
                        flushFlags(plainFlags, m);
                        if (hasComment(inner)) {
                            formatCommentedTag(inner, depth);
                            lastTagLine = session.tree.line(inner.end() - 1);
                        } else {
                            session.out.append(formatAnnotationTag(inner, m));
                            lineOpen = true;
                            lastTagLine = session.tree.line(inner.end() - 1);
                        }
                    }
                }
                case SyntaxToken token -> {
                    if (FormatSession.isCommentOrDirective(token)) {
                        int commentLine = session.tree.line(token.offset());
                        if (lineOpen) {
                            if (commentLine == lastTagLine) {
                                session.out.append(' ');
                                token.appendTo(session.out);
                                session.out.append(session.eol);
                            } else {
                                session.out.append(session.eol);
                                session.appendComment(token, depth);
                            }
                            lineOpen = false;
                        } else if (!plainFlags.isEmpty()) {
                            if (commentLine == lastTagLine) {
                                session.out.append(m).append(String.join(" ", plainFlags)).append(' ');
                                token.appendTo(session.out);
                                session.out.append(session.eol);
                                plainFlags.clear();
                            } else {
                                flushFlags(plainFlags, m);
                                session.appendComment(token, depth);
                            }
                        } else {
                            session.appendComment(token, depth);
                        }
                        lastTagLine = -1;
                    }
                }
            }
        }
        if (lineOpen) {
            session.out.append(session.eol);
        }
        flushFlags(plainFlags, m);
    }

    private void flushFlags(List<String> flags, String m) {
        if (!flags.isEmpty()) {
            session.out.append(m).append(String.join(" ", flags)).append(session.eol);
            flags.clear();
        }
    }

    private String formatAnnotationTag(SyntaxNode tag, String m) {
        SyntaxToken nameToken = tag.token(TokenKind.TAG);
        String name = nameToken != null ? nameToken.text() : "@";
        SyntaxNode args = tag.node(NodeKind.ARGUMENTS);
        if (args == null) {
            return m + name;
        }
        List<SyntaxNode> attributes = args.nodes(NodeKind.ATTRIBUTE);
        if (attributes.isEmpty()) {
            SyntaxElement loneValue = firstArgumentValue(args);
            if (loneValue == null) {
                return m + name + "()";
            }
            return m + name + "(" + formatTagValue(loneValue) + ")";
        }
        List<String> formattedAttrs = new ArrayList<>(attributes.size());
        for (SyntaxNode attr : attributes) {
            formattedAttrs.add(formatAttribute(attr));
        }
        String single = m + name + "(" + String.join(", ", formattedAttrs) + ")";
        int wrap = session.options.tagWrapColumn();
        if (wrap == 0 || attributes.size() < 2 || single.length() <= wrap) {
            return single;
        }
        StringBuilder wrapped = new StringBuilder();
        String innerMargin = m + session.options.indent();
        wrapped.append(m).append(name).append('(').append(session.eol);
        for (int i = 0; i < formattedAttrs.size(); i++) {
            wrapped.append(innerMargin).append(formattedAttrs.get(i));
            if (i + 1 < formattedAttrs.size()) {
                wrapped.append(',');
            }
            wrapped.append(session.eol);
        }
        wrapped.append(m).append(')');
        return wrapped.toString();
    }

    private String formatAttribute(SyntaxNode attribute) {
        SyntaxToken key = attribute.token(TokenKind.WORD);
        String name = key != null ? key.text() : "";
        SyntaxElement value = attributeValue(attribute);
        return value != null ? name + " = " + formatTagValue(value) : name;
    }

    private String formatTagValue(SyntaxElement element) {
        return switch (element) {
            case SyntaxToken token -> token.text();
            case SyntaxNode node when node.kind() == NodeKind.LIST -> formatTagList(node);
            case SyntaxNode node when node.kind() == NodeKind.OBJECT -> formatTagObject(node);
            case SyntaxNode node -> node.text().strip();
        };
    }

    private String formatTagList(SyntaxNode list) {
        List<String> items = new ArrayList<>();
        for (SyntaxElement child : list.rawChildren()) {
            if (isTagValueElement(child)) {
                items.add(formatTagValue(child));
            }
        }
        return "[" + String.join(", ", items) + "]";
    }

    private String formatTagObject(SyntaxNode object) {
        List<SyntaxNode> attributes = object.nodes(NodeKind.ATTRIBUTE);
        if (attributes.isEmpty()) {
            SyntaxElement loneValue = firstArgumentValue(object);
            return loneValue == null ? "{}" : "{ " + formatTagValue(loneValue) + " }";
        }
        List<String> formattedAttrs = new ArrayList<>(attributes.size());
        for (SyntaxNode attr : attributes) {
            formattedAttrs.add(formatAttribute(attr));
        }
        return "{ " + String.join(", ", formattedAttrs) + " }";
    }

    private static @Nullable SyntaxElement firstArgumentValue(SyntaxNode arguments) {
        for (SyntaxElement child : arguments.rawChildren()) {
            if (isTagValueElement(child)) {
                return child;
            }
        }
        return null;
    }

    private static @Nullable SyntaxElement attributeValue(SyntaxNode attribute) {
        boolean afterEquals = false;
        for (SyntaxElement child : attribute.rawChildren()) {
            if (afterEquals && isTagValueElement(child)) {
                return child;
            }
            if (child instanceof SyntaxToken token && token.kind() == TokenKind.EQUALS) {
                afterEquals = true;
            }
        }
        return null;
    }

    private static boolean isTagValueElement(SyntaxElement element) {
        return switch (element) {
            case SyntaxToken token -> token.kind() == TokenKind.STRING || token.kind() == TokenKind.NUMBER
                    || token.kind() == TokenKind.WORD;
            case SyntaxNode node -> node.kind() == NodeKind.LIST || node.kind() == NodeKind.OBJECT;
        };
    }

    private static boolean isBrokenTags(SyntaxNode tagsNode) {
        if (TagNodes.hasError(tagsNode)) {
            return true;
        }
        return hasBrokenTagPart(tagsNode);
    }

    private static boolean hasBrokenTagPart(SyntaxNode node) {
        if (node.kind() == NodeKind.ARGUMENTS && node.token(TokenKind.RPAREN) == null) {
            return true;
        }
        if (node.kind() == NodeKind.LIST && node.token(TokenKind.RBRACKET) == null) {
            return true;
        }
        if (node.kind() == NodeKind.OBJECT && node.token(TokenKind.RBRACE) == null) {
            return true;
        }
        if (node.kind() == NodeKind.ATTRIBUTE && attributeValue(node) == null) {
            return true;
        }
        for (SyntaxElement child : node.rawChildren()) {
            switch (child) {
                case SyntaxToken token -> {
                    if (token.kind() == TokenKind.TAG && token.length() <= 1) {
                        return true;
                    }
                    if (token.kind() == TokenKind.STRING && !TagGrammar.closes(token)) {
                        return true;
                    }
                }
                case SyntaxNode inner -> {
                    if (hasBrokenTagPart(inner)) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    private static boolean hasComment(SyntaxNode node) {
        for (SyntaxElement child : node.rawChildren()) {
            switch (child) {
                case SyntaxToken token -> {
                    if (FormatSession.isCommentOrDirective(token)) {
                        return true;
                    }
                }
                case SyntaxNode inner -> {
                    if (hasComment(inner)) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    /**
     * A tag with comments between its attributes, which cannot be reprinted without losing them: its line breaks
     * and comments stay, spaces inside a line become one, and each line is indented by the brackets open before
     * it, a line starting with a closing bracket one level less.
     */
    private void formatCommentedTag(SyntaxNode tag, int depth) {
        StringBuilder line = new StringBuilder();
        int open = 0;
        int lineDepth = 0;
        boolean lineStarted = false;
        boolean space = false;
        for (SyntaxToken token : tag.tokens()) {
            TokenKind kind = token.kind();
            if (kind == TokenKind.NEWLINE) {
                session.out.append(session.margin(depth + lineDepth)).append(line).append(session.eol);
                line.setLength(0);
                lineStarted = false;
                space = false;
                continue;
            }
            if (kind == TokenKind.WHITESPACE) {
                space = lineStarted;
                continue;
            }
            boolean closer = kind == TokenKind.RPAREN || kind == TokenKind.RBRACKET || kind == TokenKind.RBRACE;
            if (!lineStarted) {
                lineDepth = closer ? Math.max(open - 1, 0) : open;
                lineStarted = true;
            } else if (space || kind == TokenKind.COMMENT) {
                line.append(' ');
            }
            token.appendTo(line);
            space = false;
            if (kind == TokenKind.LPAREN || kind == TokenKind.LBRACKET || kind == TokenKind.LBRACE) {
                open++;
            } else if (closer) {
                open = Math.max(open - 1, 0);
            }
        }
        if (lineStarted) {
            session.out.append(session.margin(depth + lineDepth)).append(line).append(session.eol);
        }
    }
}
