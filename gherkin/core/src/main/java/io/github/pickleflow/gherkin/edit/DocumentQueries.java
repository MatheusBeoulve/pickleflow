package io.github.pickleflow.gherkin.edit;

import io.github.pickleflow.gherkin.api.docstring.DocStringLanguages;
import io.github.pickleflow.gherkin.model.Background;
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
import io.github.pickleflow.gherkin.model.query.ModelQueryTarget;
import io.github.pickleflow.gherkin.model.query.QueryExpression;
import io.github.pickleflow.gherkin.syntax.DocStringInjection;
import io.github.pickleflow.gherkin.syntax.NodeKind;
import io.github.pickleflow.gherkin.syntax.SyntaxNode;
import io.github.pickleflow.gherkin.syntax.SyntaxToken;
import io.github.pickleflow.gherkin.syntax.SyntaxTree;
import io.github.pickleflow.gherkin.syntax.TableCells;
import io.github.pickleflow.gherkin.syntax.TokenKind;
import io.github.pickleflow.gherkin.syntax.tag.TagNodes;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Evaluates {@link QueryExpression}s over a {@link SyntaxTree} to locate matching scenarios without requiring the full
 * document to be error-free.
 */
final class DocumentQueries {

    private DocumentQueries() {}

    static List<GherkinDocument.ScenarioMatch> matchingScenarios(SyntaxTree tree, QueryExpression query) {
        List<GherkinDocument.ScenarioMatch> matches = new ArrayList<>();
        List<SyntaxNode> featureNodes = tree.root().nodes(NodeKind.FEATURE);
        for (int f = 0; f < featureNodes.size(); f++) {
            Feature feature = syntaxFeature(tree, featureNodes.get(f));
            for (int s = 0; s < feature.scenarios().size(); s++) {
                Scenario scenario = feature.scenarios().get(s);
                if (query.matches(ModelQueryTarget.of(feature, null, scenario))) {
                    matches.add(new GherkinDocument.ScenarioMatch(f, -1, s));
                }
            }
            for (int r = 0; r < feature.rules().size(); r++) {
                Rule rule = feature.rules().get(r);
                for (int s = 0; s < rule.scenarios().size(); s++) {
                    Scenario scenario = rule.scenarios().get(s);
                    if (query.matches(ModelQueryTarget.of(feature, rule, scenario))) {
                        matches.add(new GherkinDocument.ScenarioMatch(f, r, s));
                    }
                }
            }
        }
        return List.copyOf(matches);
    }

    private static Feature syntaxFeature(SyntaxTree tree, SyntaxNode node) {
        SyntaxToken keyword = node.keyword();
        Feature.Builder builder = Feature.builder()
                .language(tree.dialect(node).languageCode())
                .extended(tree.extended(node))
                .name(name(node))
                .tags(tags(tree, node))
                .line(line(tree, keyword))
                .column(column(tree, keyword));
        SyntaxNode background = node.node(NodeKind.BACKGROUND);
        if (background != null) {
            builder.background(syntaxBackground(tree, background));
        }
        for (SyntaxNode scenario : node.nodes(NodeKind.SCENARIO)) {
            builder.addScenario(syntaxScenario(tree, scenario));
        }
        for (SyntaxNode rule : node.nodes(NodeKind.RULE)) {
            builder.addRule(syntaxRule(tree, rule));
        }
        return builder.build();
    }

    private static Rule syntaxRule(SyntaxTree tree, SyntaxNode node) {
        SyntaxToken keyword = node.keyword();
        Rule.Builder builder = Rule.builder()
                .name(name(node))
                .tags(tags(tree, node))
                .line(line(tree, keyword))
                .column(column(tree, keyword));
        SyntaxNode background = node.node(NodeKind.BACKGROUND);
        if (background != null) {
            builder.background(syntaxBackground(tree, background));
        }
        for (SyntaxNode scenario : node.nodes(NodeKind.SCENARIO)) {
            builder.addScenario(syntaxScenario(tree, scenario));
        }
        return builder.build();
    }

    private static Background syntaxBackground(SyntaxTree tree, SyntaxNode node) {
        SyntaxToken keyword = node.keyword();
        return Background.builder()
                .name(name(node))
                .steps(steps(tree, node))
                .line(line(tree, keyword))
                .column(column(tree, keyword))
                .build();
    }

    private static Scenario syntaxScenario(SyntaxTree tree, SyntaxNode node) {
        SyntaxToken keyword = node.keyword();
        Scenario.Builder builder = Scenario.builder()
                .name(name(node))
                .tags(tags(tree, node))
                .steps(steps(tree, node))
                .line(line(tree, keyword))
                .column(column(tree, keyword));
        for (SyntaxNode examples : node.nodes(NodeKind.EXAMPLES)) {
            builder.addExamples(syntaxExamples(tree, examples));
        }
        return builder.build();
    }

    private static Examples syntaxExamples(SyntaxTree tree, SyntaxNode node) {
        SyntaxToken keyword = node.keyword();
        Examples.Builder builder = Examples.builder()
                .name(name(node))
                .tags(tags(tree, node))
                .line(line(tree, keyword))
                .column(column(tree, keyword));
        SyntaxNode table = node.node(NodeKind.DATA_TABLE);
        List<SyntaxNode> rows = table != null ? table.nodes(NodeKind.ROW) : List.of();
        if (!rows.isEmpty()) {
            builder.headers(TableCells.of(tree, rows.get(0)));
            for (SyntaxNode row : rows.subList(1, rows.size())) {
                SyntaxToken pipe = row.token(TokenKind.PIPE);
                Location at = pipe != null
                        ? new Location(tree.line(pipe.offset()), tree.column(pipe.offset()))
                        : Location.UNKNOWN;
                builder.addRow(TableCells.of(tree, row), at);
            }
        }
        return builder.build();
    }

    private static List<StepNode> steps(SyntaxTree tree, SyntaxNode parent) {
        List<StepNode> steps = new ArrayList<>();
        for (SyntaxNode node : parent.nodes(NodeKind.STEP)) {
            SyntaxToken keyword = node.keyword();
            StepKeyword kind = keyword != null ? keyword.kind().stepKeyword() : null;
            if (keyword == null || kind == null) {
                continue;
            }
            SyntaxToken text = node.token(TokenKind.STEP_TEXT);
            StepNode.Builder step = StepNode.builder()
                    .keyword(kind)
                    .rawKeyword(keyword.text())
                    .text(text != null ? text.text() : "")
                    .line(tree.line(keyword.offset()))
                    .column(tree.column(keyword.offset()));
            SyntaxNode docString = node.node(NodeKind.DOC_STRING);
            SyntaxNode table = node.node(NodeKind.DATA_TABLE);
            if (docString != null) {
                DocStringInjection injection = DocStringInjection.of(tree, docString, DocStringLanguages.none());
                step.docString(new DocString(injection.contentType(), injection.content(), injection.fence(),
                        injection.line()));
            } else if (table != null) {
                List<List<String>> rows = new ArrayList<>();
                for (SyntaxNode row : table.nodes(NodeKind.ROW)) {
                    rows.add(TableCells.of(tree, row));
                }
                if (!rows.isEmpty()) {
                    step.dataTable(DataTable.of(rows));
                }
            }
            steps.add(step.build());
        }
        return steps;
    }

    private static List<Tag> tags(SyntaxTree tree, SyntaxNode node) {
        List<Tag> tags = new ArrayList<>();
        for (SyntaxNode block : node.nodes(NodeKind.TAGS)) {
            for (SyntaxNode tagNode : block.nodes(NodeKind.TAG)) {
                SyntaxToken nameTok = tagNode.token(TokenKind.TAG);
                if (nameTok == null) {
                    continue;
                }
                if (!TagNodes.hasError(tagNode)) {
                    try {
                        tags.add(TagNodes.tag(tree, tagNode));
                        continue;
                    } catch (IllegalArgumentException ignored) {
                        // Fall back to the bare tag name when an incomplete literal cannot be read yet
                    }
                }
                String raw = nameTok.text();
                if (!raw.isBlank() && !"@".equals(raw)) {
                    tags.add(new Tag(raw, Map.of(), tree.line(nameTok.offset()), tree.column(nameTok.offset())));
                }
            }
        }
        return List.copyOf(tags);
    }

    private static String name(SyntaxNode node) {
        SyntaxToken name = node.token(TokenKind.NAME);
        return name != null ? name.text() : "";
    }

    private static int line(SyntaxTree tree, @Nullable SyntaxToken token) {
        return token != null ? tree.line(token.offset()) : 1;
    }

    private static int column(SyntaxTree tree, @Nullable SyntaxToken token) {
        return token != null ? tree.column(token.offset()) : 0;
    }
}
