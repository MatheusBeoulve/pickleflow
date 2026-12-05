package io.pickleflow.editor.intellij;

import com.intellij.extapi.psi.PsiFileBase;
import com.intellij.openapi.fileTypes.FileType;
import com.intellij.psi.FileViewProvider;
import org.jetbrains.annotations.NotNull;

/**
 * PSI file backing {@code .feature} files for {@link PickleFlowGherkinLanguage}.
 */
public final class PickleFlowFeatureFile extends PsiFileBase {

    public PickleFlowFeatureFile(@NotNull FileViewProvider viewProvider) {
        super(viewProvider, PickleFlowGherkinLanguage.INSTANCE);
    }

    @Override
    public @NotNull FileType getFileType() {
        return PickleFlowFeatureFileType.INSTANCE;
    }
}
