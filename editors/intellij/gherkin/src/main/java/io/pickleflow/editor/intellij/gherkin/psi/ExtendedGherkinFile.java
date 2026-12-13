package io.pickleflow.editor.intellij.gherkin.psi;

import com.intellij.extapi.psi.PsiFileBase;
import com.intellij.openapi.fileTypes.FileType;
import com.intellij.psi.FileViewProvider;
import io.pickleflow.editor.intellij.gherkin.ExtendedGherkinFileType;
import io.pickleflow.editor.intellij.gherkin.ExtendedGherkinLanguage;
import org.jetbrains.annotations.NotNull;

/**
 * PSI file backing {@code .feature} documents.
 */
@SuppressWarnings("serial") // IntelliJ PsiFileBase is Serializable without serialVersionUID
public final class ExtendedGherkinFile extends PsiFileBase {

    public ExtendedGherkinFile(@NotNull FileViewProvider viewProvider) {
        super(viewProvider, ExtendedGherkinLanguage.INSTANCE);
    }

    @Override
    public @NotNull FileType getFileType() {
        return ExtendedGherkinFileType.INSTANCE;
    }
}
