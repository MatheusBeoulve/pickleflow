package io.github.pickleflow.editor.intellij.gherkin;

import com.intellij.openapi.fileTypes.LanguageFileType;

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
    public String getName() {
        return "Extended Gherkin";
    }

    @Override
    public String getDescription() {
        return ExtendedGherkinBundle.message("filetype.description");
    }

    @Override
    public String getDefaultExtension() {
        return "feature";
    }

    @Override
    public Icon getIcon() {
        return ExtendedGherkinIcons.FEATURE;
    }
}
