package io.github.pickleflow.editor.intellij.gherkin;

import com.intellij.ide.actions.CreateFileFromTemplateAction;
import com.intellij.ide.actions.CreateFileFromTemplateDialog;
import com.intellij.openapi.project.DumbAware;
import com.intellij.openapi.project.Project;
import com.intellij.psi.PsiDirectory;

/**
 * Creates a new Extended Gherkin {@code .feature} file from the built-in template.
 */
public final class NewExtendedGherkinFileAction extends CreateFileFromTemplateAction implements DumbAware {

    /** The file template, as {@code fileTemplates/internal} names it. */
    private static final String TEMPLATE = "Extended Gherkin Feature";

    @Override
    protected void buildDialog(Project project,
                               PsiDirectory directory,
                               CreateFileFromTemplateDialog.Builder builder) {
        builder.setTitle(ExtendedGherkinBundle.message("action.new.feature.title"))
                .addKind(ExtendedGherkinBundle.message("action.new.feature.kind"), ExtendedGherkinIcons.FEATURE,
                        TEMPLATE);
    }

    @Override
    protected String getActionName(PsiDirectory directory, String newName, String templateName) {
        return ExtendedGherkinBundle.message("action.new.feature.command", newName);
    }
}
