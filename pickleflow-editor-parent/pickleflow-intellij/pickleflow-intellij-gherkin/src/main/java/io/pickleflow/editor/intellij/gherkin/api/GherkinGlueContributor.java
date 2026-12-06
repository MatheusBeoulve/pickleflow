package io.pickleflow.editor.intellij.gherkin.api;

import com.intellij.openapi.extensions.ExtensionPointName;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.ModificationTracker;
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

    /**
     * What the snapshots of {@code project} depend on: a feature file's analysis is reused until the file or this
     * tracker changes, so it must change whenever {@link #contribute} could return different glue.
     */
    @NotNull ModificationTracker modificationTracker(@NotNull Project project);
}
