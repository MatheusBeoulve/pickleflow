package io.github.pickleflow.editor.intellij.gherkin.psi;

import com.intellij.extapi.psi.PsiFileBase;
import com.intellij.openapi.fileTypes.FileType;
import com.intellij.psi.FileViewProvider;
import io.github.pickleflow.editor.intellij.gherkin.ExtendedGherkinFileType;
import io.github.pickleflow.editor.intellij.gherkin.ExtendedGherkinLanguage;

/**
 * PSI file backing {@code .feature} documents.
 */
@SuppressWarnings("serial") // IntelliJ PsiFileBase is Serializable without serialVersionUID
public final class ExtendedGherkinFile extends PsiFileBase {

    public ExtendedGherkinFile(FileViewProvider viewProvider) {
        super(viewProvider, ExtendedGherkinLanguage.INSTANCE);
    }

    @Override
    public FileType getFileType() {
        return ExtendedGherkinFileType.INSTANCE;
    }
}
