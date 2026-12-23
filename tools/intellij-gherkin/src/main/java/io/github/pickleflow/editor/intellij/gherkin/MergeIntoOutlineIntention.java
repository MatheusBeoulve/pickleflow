package io.github.pickleflow.editor.intellij.gherkin;

import io.github.pickleflow.gherkin.syntax.ScenarioRefactorings;
import io.github.pickleflow.gherkin.syntax.SyntaxTree;
import io.github.pickleflow.gherkin.syntax.TextEdit;

import java.util.List;

/**
 * Merges the scenario under the caret and the others that differ from it only in quoted strings and numbers into one
 * Scenario Outline. See {@link ScenarioRefactorings#mergeIntoOutline}.
 */
public final class MergeIntoOutlineIntention extends ScenarioRefactoringIntention {

    public MergeIntoOutlineIntention() {
        super("intention.merge.into.outline");
    }

    @Override
    List<TextEdit> edits(SyntaxTree tree, int offset) {
        return ScenarioRefactorings.mergeIntoOutline(tree, offset);
    }
}
