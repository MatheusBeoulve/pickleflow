package io.github.pickleflow.editor.intellij.gherkin;

import io.github.pickleflow.gherkin.syntax.ScenarioRefactorings;
import io.github.pickleflow.gherkin.syntax.SyntaxTree;
import io.github.pickleflow.gherkin.syntax.TextEdit;

import java.util.List;

/**
 * Copies the Background's steps into the start of each scenario it runs before, and removes it. See {@link
 * ScenarioRefactorings#inlineBackground}.
 */
public final class InlineBackgroundIntention extends ScenarioRefactoringIntention {

    public InlineBackgroundIntention() {
        super("intention.inline.background");
    }

    @Override
    List<TextEdit> edits(SyntaxTree tree, int offset) {
        return ScenarioRefactorings.inlineBackground(tree, offset);
    }
}
