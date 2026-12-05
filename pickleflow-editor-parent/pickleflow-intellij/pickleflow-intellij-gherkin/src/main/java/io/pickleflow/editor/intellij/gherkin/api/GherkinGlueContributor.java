package io.pickleflow.editor.intellij.gherkin.api;

import com.intellij.openapi.extensions.ExtensionPointName;
import com.intellij.openapi.project.Project;
import com.intellij.psi.PsiFile;
import org.jetbrains.annotations.NotNull;

/**
 * Extension point allowing language plugins (e.g. Java) to supply live PSI-backed PickleFlow step definitions,
 * {@code @Meta} tag schemas, parameter types, and DocString types to Extended Gherkin features.
 */
public interface GherkinGlueContributor {

    ExtensionPointName<GherkinGlueContributor> EP_NAME =
            ExtensionPointName.create("io.pickleflow.intellij.gherkin.glueContributor");

    /**
     * Collects glue definitions visible to {@code file} inside {@code project}. Implementations are invoked inside
     * an IntelliJ read action.
     */
    @NotNull GherkinGlueSnapshot contribute(@NotNull Project project, @NotNull PsiFile file);
}
