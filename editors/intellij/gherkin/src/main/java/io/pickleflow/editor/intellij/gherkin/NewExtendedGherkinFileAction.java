package io.pickleflow.editor.intellij.gherkin;

import com.intellij.ide.actions.CreateFileFromTemplateAction;
import com.intellij.ide.actions.CreateFileFromTemplateDialog;
import com.intellij.openapi.project.DumbAware;
import com.intellij.openapi.project.Project;
import com.intellij.psi.PsiDirectory;
import org.jetbrains.annotations.NotNull;

/**
 * Creates a new Extended Gherkin {@code .feature} file from the built-in template.
 */
public final class NewExtendedGherkinFileAction extends CreateFileFromTemplateAction implements DumbAware {

    /** The file template, as {@code fileTemplates/internal} names it. */
    private static final String TEMPLATE = "Extended Gherkin Feature";

    @Override
    protected void buildDialog(@NotNull Project project,
                               @NotNull PsiDirectory directory,
                               @NotNull CreateFileFromTemplateDialog.Builder builder) {
        builder.setTitle(ExtendedGherkinBundle.message("action.new.feature.title"))
                .addKind(ExtendedGherkinBundle.message("action.new.feature.kind"), ExtendedGherkinIcons.FEATURE,
                        TEMPLATE);
    }

    @Override
    protected String getActionName(PsiDirectory directory, @NotNull String newName, String templateName) {
        return ExtendedGherkinBundle.message("action.new.feature.command", newName);
    }
}
