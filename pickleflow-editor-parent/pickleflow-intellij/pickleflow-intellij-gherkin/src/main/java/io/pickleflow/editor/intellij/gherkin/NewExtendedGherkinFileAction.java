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

    public NewExtendedGherkinFileAction() {
        super("Extended Gherkin Feature", "Create a new Extended Gherkin feature file", null);
    }

    @Override
    protected void buildDialog(@NotNull Project project,
                               @NotNull PsiDirectory directory,
                               @NotNull CreateFileFromTemplateDialog.Builder builder) {
        builder.setTitle("New Extended Gherkin Feature")
                .addKind("Extended Gherkin feature", null, "Extended Gherkin Feature");
    }

    @Override
    protected String getActionName(PsiDirectory directory, @NotNull String newName, String templateName) {
        return "Create Extended Gherkin Feature " + newName;
    }
}
