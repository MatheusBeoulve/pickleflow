package io.github.pickleflow.editor.intellij.gherkin.api;

import com.intellij.codeInsight.intention.IntentionAction;
import com.intellij.openapi.extensions.ExtensionPointName;
import com.intellij.psi.PsiElement;
import io.github.pickleflow.gherkin.model.step.StepType;

import java.util.List;

/**
 * Extension point allowing host-language plugins (such as Java) to widen a step definition for one keyword, such as
 * {@code Given}, to steps under any keyword, for a step that uses it under another one. How the definition declares
 * its {@link StepType.Kind kind} is the host's knowledge.
 */
public interface GherkinStepKindFixer {

    ExtensionPointName<GherkinStepKindFixer> EP_NAME =
            ExtensionPointName.create("io.github.pickleflow.gherkin.stepKindFixer");

    /**
     * Invoked inside an IntelliJ read action.
     *
     * @param definition what a {@link GherkinGlueSnapshot#stepResolver()} resolved {@code stepType}'s id to
     * @param stepType   the definition, for one keyword
     * @return edits to the host's sources that make the definition match steps under any keyword, possibly none
     */
    List<IntentionAction> anyKeyword(PsiElement definition, StepType stepType);
}
