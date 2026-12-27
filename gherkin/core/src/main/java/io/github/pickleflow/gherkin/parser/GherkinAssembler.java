package io.github.pickleflow.gherkin.parser;

import io.github.pickleflow.gherkin.model.Background;
import io.github.pickleflow.gherkin.model.Comment;
import io.github.pickleflow.gherkin.model.DataTable;
import io.github.pickleflow.gherkin.model.DocString;
import io.github.pickleflow.gherkin.model.Examples;
import io.github.pickleflow.gherkin.model.Feature;
import io.github.pickleflow.gherkin.model.Location;
import io.github.pickleflow.gherkin.model.Rule;
import io.github.pickleflow.gherkin.model.Scenario;
import io.github.pickleflow.gherkin.model.StepKeyword;
import io.github.pickleflow.gherkin.model.StepNode;
import io.github.pickleflow.gherkin.model.Tag;
import io.github.pickleflow.gherkin.api.docstring.DocStringLanguages;
import io.github.pickleflow.gherkin.syntax.DocStringInjection;
import io.github.pickleflow.gherkin.syntax.NodeKind;
import io.github.pickleflow.gherkin.syntax.SyntaxNode;
import io.github.pickleflow.gherkin.syntax.SyntaxToken;
import io.github.pickleflow.gherkin.syntax.SyntaxTree;
import io.github.pickleflow.gherkin.syntax.TableCells;
import io.github.pickleflow.gherkin.syntax.TokenKind;
import io.github.pickleflow.gherkin.syntax.tag.TagNodes;
import org.jspecify.annotations.Nullable;

import java.net.URI;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeMap;

/**
 * Builds the model from a syntax tree with no errors: each {@link NodeKind#FEATURE} node becomes a {@link Feature}.
 *
 * <p>Comments may appear anywhere. Each one is kept, with its line, in the feature it belongs to: the first
 * feature whose last line is not before it, so the comments heading a feature belong to it. A feature whose last
 * element is a header or a description reaches up to the next feature, taking the comments in between.</p>
 */
final class GherkinAssembler {

    private final @Nullable URI source;
    private final SyntaxTree tree;

    GherkinAssembler(@Nullable URI source, SyntaxTree tree) {
        this.source = source;
        this.tree = tree;
    }

    List<Feature> features() {
        List<SyntaxNode> nodes = tree.root().nodes(NodeKind.FEATURE);
        List<Feature> features = new ArrayList<>();
        List<Integer> lastLines = new ArrayList<>();
        for (int i = 0; i < nodes.size(); i++) {
            features.add(feature(nodes.get(i)));
            lastLines.add(lastLine(nodes.get(i), i + 1 < nodes.size() ? nodes.get(i + 1) : null));
        }
        return attachComments(features, lastLines);
    }

    // ------------------------------------------------------------------------------------------------
    // Elements
    // ------------------------------------------------------------------------------------------------

    private Feature feature(SyntaxNode node) {
        SyntaxToken keyword = keyword(node);
        Feature.Builder feature = Feature.builder()
                .language(tree.dialect(node).languageCode()).extended(tree.extended(node))
                .name(name(node)).description(description(node)).tags(tags(node))
                .sourceUri(source).line(line(keyword)).column(column(keyword)).rawKeyword(keyword.text());
        SyntaxNode background = node.node(NodeKind.BACKGROUND);
        if (background != null) {
            feature.background(background(background));
        }
        node.nodes(NodeKind.SCENARIO).forEach(scenario -> feature.addScenario(scenario(scenario)));
        node.nodes(NodeKind.RULE).forEach(rule -> feature.addRule(rule(rule)));
        return feature.build();
    }

    private Rule rule(SyntaxNode node) {
        SyntaxToken keyword = keyword(node);
        Rule.Builder rule = Rule.builder().name(name(node)).description(description(node)).tags(tags(node))
                .sourceUri(source).line(line(keyword)).column(column(keyword)).rawKeyword(keyword.text());
        SyntaxNode background = node.node(NodeKind.BACKGROUND);
        if (background != null) {
            rule.background(background(background));
        }
        node.nodes(NodeKind.SCENARIO).forEach(scenario -> rule.addScenario(scenario(scenario)));
        return rule.build();
    }

    private Background background(SyntaxNode node) {
        SyntaxToken keyword = keyword(node);
        return Background.builder().name(name(node)).description(description(node)).steps(steps(node))
                .line(line(keyword)).column(column(keyword)).rawKeyword(keyword.text()).build();
    }

    private Scenario scenario(SyntaxNode node) {
        SyntaxToken keyword = keyword(node);
        Scenario.Builder scenario = Scenario.builder().name(name(node)).description(description(node))
                .tags(tags(node)).steps(steps(node)).sourceUri(source).line(line(keyword)).column(column(keyword))
                .rawKeyword(keyword.text());
        node.nodes(NodeKind.EXAMPLES).forEach(examples -> scenario.addExamples(examples(examples)));
        return scenario.build();
    }

    private Examples examples(SyntaxNode node) {
        SyntaxToken keyword = keyword(node);
        Examples.Builder examples = Examples.builder().name(name(node)).description(description(node))
                .tags(tags(node)).sourceUri(source).line(line(keyword)).column(column(keyword))
                .rawKeyword(keyword.text());
        SyntaxNode table = node.node(NodeKind.DATA_TABLE);
        List<SyntaxNode> rows = table != null ? table.nodes(NodeKind.ROW) : List.of();
        if (!rows.isEmpty()) {
            examples.headers(cells(rows.get(0)));
            for (SyntaxNode row : rows.subList(1, rows.size())) {
                SyntaxToken pipe = required(row.token(TokenKind.PIPE), row);
                examples.addRow(cells(row), new Location(line(pipe), column(pipe)));
            }
        }
        return examples.build();
    }

    private List<StepNode> steps(SyntaxNode parent) {
        List<StepNode> steps = new ArrayList<>();
        for (SyntaxNode node : parent.nodes(NodeKind.STEP)) {
            SyntaxToken keyword = keyword(node);
            StepKeyword kind = required(keyword.kind().stepKeyword(), node);
            SyntaxToken text = node.token(TokenKind.STEP_TEXT);
            StepNode.Builder step = StepNode.builder().keyword(kind).rawKeyword(keyword.text())
                    .text(text != null ? text.text() : "").line(line(keyword)).column(column(keyword));
            SyntaxNode docString = node.node(NodeKind.DOC_STRING);
            SyntaxNode table = node.node(NodeKind.DATA_TABLE);
            if (docString != null) {
                step.docString(docString(docString));
            } else if (table != null) {
                step.dataTable(DataTable.of(table.nodes(NodeKind.ROW).stream().map(this::cells).toList()));
            }
            steps.add(step.build());
        }
        return steps;
    }

    private List<Tag> tags(SyntaxNode node) {
        List<Tag> tags = new ArrayList<>();
        for (SyntaxNode block : node.nodes(NodeKind.TAGS)) {
            block.nodes(NodeKind.TAG).forEach(tag -> tags.add(TagNodes.tag(tree, tag)));
        }
        return List.copyOf(tags);
    }

    /** The DocString's content, as {@link DocStringInjection} reads it. */
    private DocString docString(SyntaxNode node) {
        DocStringInjection injection = DocStringInjection.of(tree, node, DocStringLanguages.none());
        return new DocString(injection.contentType(), injection.content(), injection.fence(), injection.line());
    }

    private List<String> cells(SyntaxNode row) {
        return TableCells.of(tree, row);
    }

    /** Free text after a header: its lines, blank lines inside kept, comments left out, the common indentation removed. */
    private String description(SyntaxNode node) {
        SyntaxNode description = node.node(NodeKind.DESCRIPTION);
        if (description == null) {
            return "";
        }
        TreeMap<Integer, String> texts = new TreeMap<>();
        Set<Integer> comments = new HashSet<>();
        for (SyntaxToken token : description.tokens()) {
            if (token.kind() == TokenKind.TEXT) {
                texts.put(line(token), tree.lineText(line(token)));
            } else if (token.kind() == TokenKind.COMMENT || token.kind() == TokenKind.DIRECTIVE) {
                comments.add(line(token));
            }
        }
        // as Gherkin keeps it: each line as written, indentation included, from its first text line to its last
        List<String> lines = new ArrayList<>();
        for (int line = texts.firstKey(); line <= texts.lastKey(); line++) {
            String text = texts.get(line);
            if (text != null) {
                lines.add(text);
            } else if (!comments.contains(line)) {
                lines.add(tree.lineText(line));
            }
        }
        return String.join("\n", lines);
    }

    // ------------------------------------------------------------------------------------------------
    // Comments
    // ------------------------------------------------------------------------------------------------

    /**
     * The last line a feature takes: its last element's, or, when that is a header or description, the line before
     * the next feature (the file's last line if none).
     */
    private int lastLine(SyntaxNode feature, @Nullable SyntaxNode next) {
        List<SyntaxToken> tokens = feature.tokens();
        int index = tokens.size() - 1;
        while (tokens.get(index).kind().isTrivia()) {
            index--;
        }
        SyntaxToken last = tokens.get(index);
        TokenKind kind = last.kind();
        if (kind.isHeaderKeyword() || kind == TokenKind.COLON || kind == TokenKind.NAME || kind == TokenKind.TEXT) {
            return next != null ? tree.line(next.offset()) - 1 : tree.lineCount();
        }
        return line(last);
    }

    private List<Feature> attachComments(List<Feature> features, List<Integer> lastLines) {
        if (features.isEmpty()) {
            return List.of();
        }
        List<List<Comment>> owned = new ArrayList<>();
        features.forEach(f -> owned.add(new ArrayList<>()));
        int lastCommentLine = 0;
        for (SyntaxToken token : tree.root().tokens()) {
            if ((token.kind() != TokenKind.COMMENT && token.kind() != TokenKind.DIRECTIVE) || line(token) <= lastCommentLine) {
                continue;
            }
            Comment comment = new Comment(token.text().substring(1), line(token));
            lastCommentLine = comment.line();
            int low = 0;
            int high = features.size() - 1;
            while (low < high) {
                int mid = (low + high) >>> 1;
                if (comment.line() <= lastLines.get(mid)) {
                    high = mid;
                } else {
                    low = mid + 1;
                }
            }
            int owner = comment.line() <= lastLines.get(low) ? low : features.size() - 1;
            owned.get(owner).add(comment);
        }
        List<Feature> result = new ArrayList<>();
        for (int i = 0; i < features.size(); i++) {
            result.add(features.get(i).toBuilder().comments(owned.get(i)).build());
        }
        return List.copyOf(result);
    }

    // ------------------------------------------------------------------------------------------------
    // Tokens
    // ------------------------------------------------------------------------------------------------

    /** The keyword an element or step of a tree with no errors starts with. */
    private static SyntaxToken keyword(SyntaxNode node) {
        return required(node.keyword(), node);
    }

    private static String name(SyntaxNode node) {
        SyntaxToken name = node.token(TokenKind.NAME);
        return name != null ? name.text() : "";
    }

    private static <T> T required(@Nullable T value, SyntaxNode node) {
        if (value == null) {
            throw new IllegalStateException(node + " is incomplete");
        }
        return value;
    }

    private int line(SyntaxToken token) {
        return tree.line(token.offset());
    }

    private int column(SyntaxToken token) {
        return tree.column(token.offset());
    }
}
