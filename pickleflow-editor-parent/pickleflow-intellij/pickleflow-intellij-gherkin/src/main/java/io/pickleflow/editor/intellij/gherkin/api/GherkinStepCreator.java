package io.pickleflow.editor.intellij.gherkin.api;

import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.extensions.ExtensionPointName;
import com.intellij.openapi.project.Project;
import com.intellij.psi.PsiFile;
import io.pickleflow.gherkin.syntax.StepSnippets;
import org.jetbrains.annotations.NotNull;

/**
 * Extension point allowing host-language plugins (such as Java) to generate step definition methods from a
 * language-neutral {@link StepSnippets.Skeleton}.
 */
public interface GherkinStepCreator {

    ExtensionPointName<GherkinStepCreator> EP_NAME =
            ExtensionPointName.create("io.pickleflow.intellij.gherkin.stepCreator");

    /**
     * @return {@code true} when this creator can generate a step definition for {@code file} in {@code project}
     */
    boolean isAvailable(@NotNull Project project, @NotNull PsiFile file, @NotNull StepSnippets.Skeleton skeleton);

    /**
     * Generates the step definition represented by {@code skeleton} (typically inside a write command action) and
     * optionally navigates to it.
     */
    void createStep(@NotNull Project project,
                    @NotNull PsiFile file,
                    @NotNull Editor editor,
                    @NotNull StepSnippets.Skeleton skeleton);
}
