package io.github.pickleflow.editor.intellij.gherkin;

import com.intellij.codeInsight.template.TemplateActionContext;
import com.intellij.codeInsight.template.TemplateContextType;
import io.github.pickleflow.editor.intellij.gherkin.psi.ExtendedGherkinFile;

/**
 * Live template context active inside Extended Gherkin {@code .feature} files.
 */
public final class ExtendedGherkinLiveTemplateContext extends TemplateContextType {

    @SuppressWarnings("DialogTitleCapitalization") // Extended Gherkin is a proper noun
    public ExtendedGherkinLiveTemplateContext() {
        super(ExtendedGherkinLanguage.INSTANCE.getDisplayName());
    }

    @Override
    public boolean isInContext(TemplateActionContext templateActionContext) {
        return templateActionContext.getFile() instanceof ExtendedGherkinFile;
    }
}
