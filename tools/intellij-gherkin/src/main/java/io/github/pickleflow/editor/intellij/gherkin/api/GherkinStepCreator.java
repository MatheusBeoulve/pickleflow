package io.github.pickleflow.editor.intellij.gherkin.api;

import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.extensions.ExtensionPointName;
import com.intellij.openapi.project.Project;
import com.intellij.psi.PsiFile;
import io.github.pickleflow.gherkin.syntax.StepSnippets;

/**
 * Extension point allowing host-language plugins (such as Java) to generate step definition methods from a
 * language-neutral {@link StepSnippets.Skeleton}.
 */
public interface GherkinStepCreator {

    ExtensionPointName<GherkinStepCreator> EP_NAME =
            ExtensionPointName.create("io.github.pickleflow.gherkin.stepCreator");

    /**
     * @return {@code true} when this creator can generate a step definition for {@code file} in {@code project}
     */
    boolean isAvailable(Project project, PsiFile file, StepSnippets.Skeleton skeleton);

    /**
     * Generates the step definition represented by {@code skeleton} (typically inside a write command action) and
     * optionally navigates to it.
     */
    void createStep(Project project,
                    PsiFile file,
                    Editor editor,
                    StepSnippets.Skeleton skeleton);
}
