package io.pickleflow.editor.intellij.gherkin;

import com.intellij.icons.AllIcons;
import com.intellij.openapi.util.TextRange;
import com.intellij.openapi.util.text.HtmlChunk;
import com.intellij.pom.Navigatable;
import io.pickleflow.gherkin.syntax.NodeKind;
import io.pickleflow.gherkin.syntax.OutlineParameter;
import io.pickleflow.gherkin.syntax.ScenarioOutlines;
import io.pickleflow.gherkin.syntax.SyntaxNode;
import io.pickleflow.gherkin.syntax.SyntaxTree;
import io.pickleflow.gherkin.syntax.TableCells;
import org.jetbrains.annotations.Nls;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import javax.swing.Icon;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static io.pickleflow.editor.intellij.gherkin.FeatureDocBuilder.code;
import static io.pickleflow.editor.intellij.gherkin.FeatureDocBuilder.link;
import static io.pickleflow.editor.intellij.gherkin.FeatureDocBuilder.monospace;

/**
 * An Examples column of a scenario outline, from a {@code <column>} or from its header cell: the values it gives each
 * run, the steps that read it, and, from a {@code <column>}, a link to the column.
 */
final class ColumnDoc implements FeatureDocSubject {

    /** At most this many values are listed; the rest are counted. */
    private static final int LISTED_VALUES = 8;

    private final SyntaxNode outline;
    private final String name;
    private final TextRange range;
    private final boolean parameter;

    private ColumnDoc(SyntaxNode outline, String name, TextRange range, boolean parameter) {
        this.outline = outline;
        this.name = name;
        this.range = range;
        this.parameter = parameter;
    }

    /** @return the {@code <column>} or Examples header cell at {@code offset}; {@code null} when there is none */
    static @Nullable ColumnDoc at(@NotNull FeatureDocContext context, int offset) {
        SyntaxTree tree = context.tree();
        Optional<SyntaxNode> outline = ScenarioOutlines.at(tree, offset);
        if (outline.isEmpty()) {
            return null;
        }
        for (OutlineParameter parameter : ScenarioOutlines.parameters(tree, outline.get())) {
            if (parameter.offset() <= offset && offset <= parameter.end()) {
                return new ColumnDoc(outline.get(), parameter.name(),
                        new TextRange(parameter.offset(), parameter.end()), true);
            }
        }
        for (ScenarioOutlines.Column column : ScenarioOutlines.columns(tree, outline.get())) {
            if (column.offset() <= offset && offset <= column.end()) {
                return new ColumnDoc(outline.get(), column.name(), new TextRange(column.offset(), column.end()), false);
            }
        }
        return null;
    }

    @Override
    public @NotNull TextRange range() {
        return range;
    }

    @Override
    public @NotNull String title() {
        return "<" + name + ">";
    }

    @Override
    public @NotNull Icon icon() {
        return AllIcons.Nodes.DataColumn;
    }

    /** The column's header cell: from a {@code <column>}, where Ctrl+click goes; from the header cell, itself. */
    @Override
    public @Nullable Navigatable source(@NotNull FeatureDocContext context) {
        return parameter ? context.sourceOfReference(range.getStartOffset() + 1)
                : context.sourceAt(range.getStartOffset());
    }

    @Override
    public @NotNull @Nls String hint(@NotNull FeatureDocContext context) {
        return ExtendedGherkinBundle.message("doc.column.hint", name, FeatureDocContext.header(outline));
    }

    @Override
    public @NotNull @Nls String html(@NotNull FeatureDocContext context) {
        HtmlChunk declaration = parameter && FeatureDocLinks.resolve(context.file(), range.getStartOffset() + 1) != null
                ? link(FeatureDocLinks.reference(range.getStartOffset() + 1), monospace(name))
                : HtmlChunk.empty();
        return FeatureDocBuilder.definition(code(ExtendedGherkinSyntaxHighlighter.OUTLINE_PARAMETER, title()))
                .description(ExtendedGherkinBundle.message("doc.column.description"))
                .section(ExtendedGherkinBundle.message("doc.section.values"), values(context.tree()))
                .section(ExtendedGherkinBundle.message("doc.section.read.by"), readers(context))
                .section(ExtendedGherkinBundle.message("doc.section.column"), declaration)
                .location(context.location(range.getStartOffset(), null))
                .html();
    }

    /** @return the column's values, one per run, in the order its Examples give them */
    private HtmlChunk values(SyntaxTree tree) {
        List<HtmlChunk> values = new ArrayList<>();
        int total = 0;
        for (SyntaxNode examples : outline.nodes(NodeKind.EXAMPLES)) {
            SyntaxNode table = examples.node(NodeKind.DATA_TABLE);
            List<SyntaxNode> rows = table == null ? List.of() : table.nodes(NodeKind.ROW);
            if (rows.isEmpty()) {
                continue;
            }
            int index = TableCells.of(tree, rows.get(0)).indexOf(name);
            for (SyntaxNode row : rows.subList(1, rows.size())) {
                List<String> cells = TableCells.of(tree, row);
                if (index >= 0 && index < cells.size()) {
                    total++;
                    if (values.size() < LISTED_VALUES) {
                        values.add(code(ExtendedGherkinSyntaxHighlighter.CELL, cells.get(index)));
                    }
                }
            }
        }
        if (total > values.size()) {
            values.add(FeatureDocBuilder.grayed(ExtendedGherkinBundle.message("doc.more", total - values.size())));
        }
        return FeatureDocBuilder.joined(", ", values);
    }

    /** @return the steps reading the column, each leading to its documentation */
    private HtmlChunk readers(FeatureDocContext context) {
        List<HtmlChunk> steps = new ArrayList<>();
        for (SyntaxNode step : outline.nodes(NodeKind.STEP)) {
            for (OutlineParameter parameter : ScenarioOutlines.parameters(context.tree(), outline)) {
                if (parameter.name().equals(name) && parameter.offset() >= step.offset()
                        && parameter.end() <= step.end()) {
                    steps.add(link(FeatureDocLinks.element(step.offset()), context.stepCode(step)));
                    break;
                }
            }
        }
        return FeatureDocBuilder.lines(steps);
    }
}
