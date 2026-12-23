package io.github.pickleflow.editor.intellij.gherkin;

import io.github.pickleflow.gherkin.syntax.ScenarioRefactorings;
import io.github.pickleflow.gherkin.syntax.SyntaxTree;
import io.github.pickleflow.gherkin.syntax.TextEdit;

import java.util.List;

/**
 * Moves the steps every scenario of the Feature or Rule starts with into its Background, creating one if needed. See
 * {@link ScenarioRefactorings#moveToBackground}.
 */
public final class MoveToBackgroundIntention extends ScenarioRefactoringIntention {

    public MoveToBackgroundIntention() {
        super("intention.move.to.background");
    }

    @Override
    List<TextEdit> edits(SyntaxTree tree, int offset) {
        return ScenarioRefactorings.moveToBackground(tree, offset);
    }
}
