package io.pickleflow.editor.intellij.gherkin;

import com.intellij.openapi.util.TextRange;
import com.intellij.pom.Navigatable;
import io.pickleflow.gherkin.syntax.Hovers;
import io.pickleflow.gherkin.syntax.SyntaxNode;
import org.jetbrains.annotations.Nls;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import javax.swing.Icon;
import java.util.Optional;

/**
 * What a feature file documents at an offset: a step, a value, a tag, a tag attribute, a variable, an Examples column, or
 * a header (Feature, Rule, Background, Scenario, Examples). Each renders itself in the one layout of
 * {@link FeatureDocBuilder}, and names itself for the popup and for one-line hints.
 */
interface FeatureDocSubject {

    /** @return the text it is, in its file */
    @NotNull TextRange range();

    /** @return what names it in the popup, such as {@code Scenario: Pay} or {@code @Retry} */
    @NotNull String title();

    /** @return its icon */
    @NotNull Icon icon();

    /**
     * @return where Jump to Source goes, as from Java's documentation: for a reference, what it documents, where
     *         Ctrl+click on it goes; for a declaration, itself; {@code null} when there is no source to go to
     */
    @Nullable Navigatable source(@NotNull FeatureDocContext context);

    /** @return one line saying what it is and where, plain text */
    @NotNull @Nls String hint(@NotNull FeatureDocContext context);

    /** @return its documentation, as HTML */
    @NotNull @Nls String html(@NotNull FeatureDocContext context);

    /**
     * @return what is documented at {@code offset}, the most specific first: a value before its step, a
     *         {@code <column>} before its step, a header's tags before the header; empty when nothing is
     */
    static Optional<FeatureDocSubject> at(@NotNull FeatureDocContext context, int offset) {
        Optional<Hovers.Hover> hover = context.language().hover(context.tree(), offset);
        if (hover.isPresent()) {
            FeatureDocSubject subject = switch (hover.get().kind()) {
                case STEP -> StepDoc.at(context, offset);
                case PARAMETER -> {
                    FeatureDocSubject column = ColumnDoc.at(context, offset);
                    yield column != null ? column : ValueDoc.at(context, offset);
                }
                case TAG -> TagDoc.at(context, hover.get());
                case ATTRIBUTE, VARIABLE -> new SymbolDoc(hover.get());
            };
            if (subject != null) {
                return Optional.of(subject);
            }
        }
        // a step the syntax module has no hover for, as one nothing in reach matches, is documented all the same
        StepDoc step = StepDoc.at(context, offset);
        if (step != null) {
            return Optional.of(step);
        }
        @Nullable SyntaxNode header = context.headerAt(offset);
        return header != null ? Optional.of(new HeaderDoc(context, header)) : Optional.empty();
    }
}
