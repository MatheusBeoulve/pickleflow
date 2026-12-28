package io.github.pickleflow.intellij.gherkin.api;

import com.intellij.openapi.extensions.ExtensionPointName;
import com.intellij.openapi.project.Project;
import com.intellij.psi.PsiFile;
import io.github.pickleflow.gherkin.syntax.StepSnippets;
import org.jspecify.annotations.Nullable;

/**
 * Extension point letting a host-language plugin (such as Java) write a step definition for a step no definition
 * matches, from a language-neutral {@link StepSnippets.Skeleton}: as source text, which the editor copies for the
 * user to paste where it belongs.
 */
public interface GherkinStepSnippet {

    ExtensionPointName<GherkinStepSnippet> EP_NAME =
            ExtensionPointName.create("io.github.pickleflow.gherkin.stepSnippet");

    /**
     * Requires a read action; cheap, as it is asked while the feature is highlighted.
     *
     * @return {@code true} when this host can write a step definition for {@code file} in {@code project}
     */
    boolean isAvailable(Project project, PsiFile file, StepSnippets.Skeleton skeleton);

    /**
     * Requires a read action.
     *
     * @return the step definition {@code skeleton} describes, as source of the host's language, or {@code null} when
     *         it cannot write one for {@code file}
     */
    @Nullable String snippet(Project project, PsiFile file, StepSnippets.Skeleton skeleton);
}
