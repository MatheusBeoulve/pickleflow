package io.pickleflow.editor.intellij;

import com.intellij.icons.AllIcons;
import com.intellij.openapi.fileTypes.LanguageFileType;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import javax.swing.Icon;

/**
 * File type associating {@code .feature} files with {@link PickleFlowGherkinLanguage}.
 */
public final class PickleFlowFeatureFileType extends LanguageFileType {

    public static final PickleFlowFeatureFileType INSTANCE = new PickleFlowFeatureFileType();

    private PickleFlowFeatureFileType() {
        super(PickleFlowGherkinLanguage.INSTANCE);
    }

    @Override
    public @NotNull String getName() {
        return "PickleFlow Feature";
    }

    @Override
    public @NotNull String getDescription() {
        return "Extended Gherkin feature file";
    }

    @Override
    public @NotNull String getDefaultExtension() {
        return "feature";
    }

    @Override
    public @Nullable Icon getIcon() {
        return AllIcons.FileTypes.Text;
    }
}
