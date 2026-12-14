package io.pickleflow.editor.intellij.gherkin.settings;

import com.intellij.openapi.fileChooser.FileChooserDescriptorFactory;
import com.intellij.openapi.options.Configurable;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.ComboBox;
import com.intellij.openapi.ui.TextFieldWithBrowseButton;
import com.intellij.openapi.util.NlsContexts;
import com.intellij.ui.SimpleListCellRenderer;
import com.intellij.ui.components.JBCheckBox;
import com.intellij.ui.components.JBLabel;
import com.intellij.util.ui.FormBuilder;
import com.intellij.util.ui.UIUtil;
import io.pickleflow.editor.intellij.gherkin.ExtendedGherkinBundle;
import io.pickleflow.editor.intellij.gherkin.ExtendedGherkinInlayHintsProvider;
import io.pickleflow.editor.intellij.gherkin.ExtendedGherkinLanguage;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.jetbrains.annotations.TestOnly;

import javax.swing.JComponent;
import javax.swing.JPanel;
import java.util.Objects;

/**
 * Settings &gt; Languages &amp; Frameworks &gt; Extended Gherkin: the {@link TagPolicy}, and a properties file that
 * may override it, for the project; and how the arguments of matched steps look, for every project.
 */
public final class ExtendedGherkinConfigurable implements Configurable {

    private final Project project;
    private final ComboBox<TagPolicy.Strictness> strictTags = new ComboBox<>(TagPolicy.Strictness.values());
    private final JBCheckBox allowFlags = new JBCheckBox(ExtendedGherkinBundle.message("settings.allow.flags"));
    private final JBCheckBox usePropertiesFile = new JBCheckBox(ExtendedGherkinBundle.message("settings.use.properties.file"));
    private final TextFieldWithBrowseButton propertiesFile = new TextFieldWithBrowseButton();
    private final JBCheckBox showParameterNames =
            new JBCheckBox(ExtendedGherkinBundle.message("settings.show.parameter.names"));
    private final JBCheckBox highlightArguments = new JBCheckBox(ExtendedGherkinBundle.message("settings.highlight.arguments"));
    private @Nullable JPanel panel;

    public ExtendedGherkinConfigurable(@NotNull Project project) {
        this.project = project;
    }

    @Override
    public @NlsContexts.ConfigurableName String getDisplayName() {
        return ExtendedGherkinLanguage.INSTANCE.getDisplayName();
    }

    @Override
    public @NotNull JComponent createComponent() {
        strictTags.setRenderer(SimpleListCellRenderer.create("", strictness -> switch (strictness) {
            case OFF -> ExtendedGherkinBundle.message("settings.strict.off");
            case WARNING -> ExtendedGherkinBundle.message("settings.strict.warning");
            case ERROR -> ExtendedGherkinBundle.message("settings.strict.error");
        }));
        propertiesFile.addBrowseFolderListener(project, FileChooserDescriptorFactory.createSingleFileDescriptor()
                .withTitle(ExtendedGherkinBundle.message("settings.properties.file.chooser.title")));
        usePropertiesFile.addItemListener(event -> propertiesFile.setEnabled(usePropertiesFile.isSelected()));
        JBLabel keys = new JBLabel(ExtendedGherkinBundle.message("settings.properties.keys",
                TagPolicy.STRICT_KEY, TagPolicy.ALLOW_FLAGS_KEY));
        keys.setComponentStyle(UIUtil.ComponentStyle.SMALL);
        keys.setFontColor(UIUtil.FontColor.BRIGHTER);
        JBLabel editorNote = new JBLabel(ExtendedGherkinBundle.message("settings.editor.note"));
        editorNote.setComponentStyle(UIUtil.ComponentStyle.SMALL);
        editorNote.setFontColor(UIUtil.FontColor.BRIGHTER);
        panel = FormBuilder.createFormBuilder()
                .addLabeledComponent(ExtendedGherkinBundle.message("settings.strict.label"), strictTags)
                .addComponent(allowFlags)
                .addVerticalGap(8)
                .addComponent(usePropertiesFile)
                .addLabeledComponent(ExtendedGherkinBundle.message("settings.properties.file.label"), propertiesFile)
                .addComponentToRightColumn(keys)
                .addSeparator(8)
                .addComponent(showParameterNames)
                .addComponent(highlightArguments)
                .addComponent(editorNote)
                .addComponentFillVertically(new JPanel(), 0)
                .getPanel();
        reset();
        return Objects.requireNonNull(panel);
    }

    @Override
    public boolean isModified() {
        ExtendedGherkinSettings settings = ExtendedGherkinSettings.getInstance(project);
        ExtendedGherkinEditorSettings editor = ExtendedGherkinEditorSettings.getInstance();
        return !settings.tagPolicy().equals(policy())
                || settings.usePropertiesFile() != usePropertiesFile.isSelected()
                || !settings.propertiesFile().equals(propertiesFile.getText().strip())
                || ExtendedGherkinInlayHintsProvider.shown() != showParameterNames.isSelected()
                || editor.highlightStepArguments() != highlightArguments.isSelected();
    }

    @Override
    public void apply() {
        ExtendedGherkinSettings.getInstance(project)
                .update(policy(), usePropertiesFile.isSelected(), propertiesFile.getText().strip());
        ExtendedGherkinInlayHintsProvider.show(showParameterNames.isSelected());
        ExtendedGherkinEditorSettings editor = ExtendedGherkinEditorSettings.getInstance();
        editor.highlightStepArguments(highlightArguments.isSelected());
    }

    @Override
    public void reset() {
        ExtendedGherkinSettings settings = ExtendedGherkinSettings.getInstance(project);
        strictTags.setSelectedItem(settings.tagPolicy().strictness());
        allowFlags.setSelected(settings.tagPolicy().allowFlags());
        usePropertiesFile.setSelected(settings.usePropertiesFile());
        propertiesFile.setText(settings.propertiesFile());
        propertiesFile.setEnabled(settings.usePropertiesFile());
        showParameterNames.setSelected(ExtendedGherkinInlayHintsProvider.shown());
        ExtendedGherkinEditorSettings editor = ExtendedGherkinEditorSettings.getInstance();
        highlightArguments.setSelected(editor.highlightStepArguments());
    }

    @Override
    public void disposeUIResources() {
        panel = null;
    }

    @TestOnly
    public @NotNull ComboBox<TagPolicy.Strictness> strictTags() {
        return strictTags;
    }

    @TestOnly
    public @NotNull JBCheckBox allowFlags() {
        return allowFlags;
    }

    @TestOnly
    public @NotNull JBCheckBox usePropertiesFile() {
        return usePropertiesFile;
    }

    @TestOnly
    public @NotNull TextFieldWithBrowseButton propertiesFile() {
        return propertiesFile;
    }

    @TestOnly
    public @NotNull JBCheckBox showParameterNames() {
        return showParameterNames;
    }

    @TestOnly
    public @NotNull JBCheckBox highlightArguments() {
        return highlightArguments;
    }

    private TagPolicy policy() {
        TagPolicy.Strictness selected = (TagPolicy.Strictness) strictTags.getSelectedItem();
        return new TagPolicy(Objects.requireNonNullElse(selected, TagPolicy.Strictness.OFF), allowFlags.isSelected());
    }
}
