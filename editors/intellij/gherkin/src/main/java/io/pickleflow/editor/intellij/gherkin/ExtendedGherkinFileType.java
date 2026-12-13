package io.pickleflow.editor.intellij.gherkin;

import com.intellij.openapi.fileTypes.LanguageFileType;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import javax.swing.Icon;

/**
 * File type associating {@code .feature} files with {@link ExtendedGherkinLanguage}.
 */
public final class ExtendedGherkinFileType extends LanguageFileType {

    public static final ExtendedGherkinFileType INSTANCE = new ExtendedGherkinFileType();

    private ExtendedGherkinFileType() {
        super(ExtendedGherkinLanguage.INSTANCE);
    }

    @Override
    public @NotNull String getName() {
        return "Extended Gherkin";
    }

    @Override
    public @NotNull String getDescription() {
        return ExtendedGherkinBundle.message("filetype.description");
    }

    @Override
    public @NotNull String getDefaultExtension() {
        return "feature";
    }

    @Override
    public @Nullable Icon getIcon() {
        return ExtendedGherkinIcons.FEATURE;
    }
}
