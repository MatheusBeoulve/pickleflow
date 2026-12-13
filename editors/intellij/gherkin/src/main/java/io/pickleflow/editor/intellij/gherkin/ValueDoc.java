package io.pickleflow.editor.intellij.gherkin;

import com.intellij.icons.AllIcons;
import com.intellij.openapi.util.TextRange;
import com.intellij.openapi.util.text.HtmlChunk;
import com.intellij.pom.Navigatable;
import com.intellij.psi.PsiElement;
import io.pickleflow.gherkin.model.step.ParameterTypeSchema;
import io.pickleflow.gherkin.model.step.StepMatcher;
import io.pickleflow.gherkin.model.step.StepType;
import io.pickleflow.gherkin.syntax.NodeKind;
import io.pickleflow.gherkin.syntax.SyntaxNode;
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
import static io.pickleflow.editor.intellij.gherkin.FeatureDocBuilder.row;
import static io.pickleflow.editor.intellij.gherkin.FeatureDocBuilder.text;

/**
 * A value of a step: what its parameter type accepts, with a link to that type and to the step it is in, so its format
 * is known before it is wrong.
 */
final class ValueDoc implements FeatureDocSubject {

    private final SyntaxNode step;
    private final String stepId;
    private final ParameterTypeSchema type;
    private final TextRange range;
    private final String value;

    private ValueDoc(SyntaxNode step, String stepId, ParameterTypeSchema type, TextRange range, String value) {
        this.step = step;
        this.stepId = stepId;
        this.type = type;
        this.range = range;
        this.value = value;
    }

    /** @return the value at {@code offset}, with the parameter type that reads it; {@code null} when there is none */
    static @Nullable ValueDoc at(@NotNull FeatureDocContext context, int offset) {
        SyntaxNode step = null;
        for (SyntaxNode node : context.tree().nodesAt(offset)) {
            if (node.kind() == NodeKind.STEP) {
                step = node;
            }
        }
        if (step == null) {
            return null;
        }
        Optional<StepMatcher.Match> match = context.language().matchedStepAt(context.tree(), step.offset())
                .filter(found -> found.stepType().patternKind() == StepType.PatternKind.EXPRESSION);
        Optional<List<String>> placeholders = match.flatMap(found ->
                context.language().stepMatcher().captures(found.stepType()));
        if (placeholders.isEmpty()) {
            return null;
        }
        String stepId = match.get().stepType().id();
        List<StepMatcher.Argument> arguments = match.get().arguments();
        for (int i = 0; i < arguments.size() && i < placeholders.get().size(); i++) {
            StepMatcher.Span span = arguments.get(i).text();
            if (span == null || offset < span.offset() || offset >= span.end()) {
                continue;
            }
            for (ParameterTypeSchema type : context.language().parameterTypes()) {
                if (type.placeholder().equals(placeholders.get().get(i))) {
                    return new ValueDoc(step, stepId, type, new TextRange(span.offset(), span.end()),
                            context.tree().text().substring(span.offset(), span.end()));
                }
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
        return value;
    }

    @Override
    public @NotNull Icon icon() {
        return AllIcons.Nodes.Parameter;
    }

    /** The parameter type reading the value. */
    @Override
    public @Nullable Navigatable source(@NotNull FeatureDocContext context) {
        return FeatureDocContext.sourceOf(
                context.analysis().glue().parameterTypeResolver().apply(stepId, type.placeholder()));
    }

    @Override
    public @NotNull @Nls String hint(@NotNull FeatureDocContext context) {
        return value + " — " + type.placeholder();
    }

    @Override
    public @NotNull @Nls String html(@NotNull FeatureDocContext context) {
        List<HtmlChunk> matches = new ArrayList<>();
        for (String regexp : type.regexps()) {
            matches.add(monospace(regexp));
        }
        PsiElement paramTarget = context.analysis().glue().parameterTypeResolver().apply(stepId, type.placeholder());
        return FeatureDocBuilder.definition(row(code(ExtendedGherkinSyntaxHighlighter.STEP_ARGUMENT, value),
                        text(" : "), monospace(type.placeholder())))
                .description(type.description())
                .section(ExtendedGherkinBundle.message("doc.section.matches"), FeatureDocBuilder.lines(matches))
                .section(ExtendedGherkinBundle.message("doc.section.example"),
                        type.example().isEmpty() ? HtmlChunk.empty() : monospace(type.example()))
                .section(ExtendedGherkinBundle.message("doc.section.parameter.type"),
                        context.glueLink(FeatureDocLinks.parameterType(stepId, type.placeholder()), paramTarget))
                .section(ExtendedGherkinBundle.message("doc.section.in.step"),
                        link(FeatureDocLinks.element(step.offset()), context.stepCode(step)))
                .location(context.location(range.getStartOffset(), null))
                .html();
    }
}
