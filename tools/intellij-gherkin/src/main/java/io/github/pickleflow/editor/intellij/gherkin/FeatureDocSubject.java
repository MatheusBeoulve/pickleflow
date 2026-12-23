package io.github.pickleflow.editor.intellij.gherkin;

import com.intellij.openapi.util.TextRange;
import com.intellij.pom.Navigatable;
import io.github.pickleflow.gherkin.syntax.Hovers;
import io.github.pickleflow.gherkin.syntax.SyntaxNode;
import org.jetbrains.annotations.Nls;
import org.jspecify.annotations.Nullable;

import javax.swing.Icon;
import java.util.Optional;

/**
 * What a feature file documents at an offset: a step, a value, a tag, a tag attribute, an Examples column, or a
 * header (Feature, Rule, Background, Scenario, Examples). Each renders itself in the one layout of
 * {@link FeatureDocBuilder}, and names itself for the popup and for one-line hints.
 */
interface FeatureDocSubject {

    /** @return the text it is, in its file */
    TextRange range();

    /** @return what names it in the popup, such as {@code Scenario: Pay} or {@code @Retry} */
    String title();

    /** @return its icon */
    Icon icon();

    /**
     * @return where Jump to Source goes, as from Java's documentation: for a reference, what it documents, where
     *         Ctrl+click on it goes; for a declaration, itself; {@code null} when there is no source to go to
     */
    @Nullable Navigatable source(FeatureDocContext context);

    /** @return one line saying what it is and where, plain text */
    @Nls String hint(FeatureDocContext context);

    /** @return its documentation, as HTML */
    @Nls String html(FeatureDocContext context);

    /**
     * @return what is documented at {@code offset}, the most specific first: a value before its step, a
     *         {@code <column>} before its step, a header's tags before the header; empty when nothing is
     */
    static Optional<FeatureDocSubject> at(FeatureDocContext context, int offset) {
        Optional<Hovers.Hover> hover = context.language().hover(context.tree(), offset);
        if (hover.isPresent()) {
            FeatureDocSubject subject = switch (hover.get().kind()) {
                case STEP -> StepDoc.at(context, offset);
                case PARAMETER -> {
                    FeatureDocSubject column = ColumnDoc.at(context, offset);
                    yield column != null ? column : ValueDoc.at(context, offset);
                }
                case TAG -> TagDoc.at(context, hover.get());
                case ATTRIBUTE -> new SymbolDoc(hover.get());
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
        SyntaxNode header = context.headerAt(offset);
        return header != null ? Optional.of(new HeaderDoc(context, header)) : Optional.empty();
    }
}
