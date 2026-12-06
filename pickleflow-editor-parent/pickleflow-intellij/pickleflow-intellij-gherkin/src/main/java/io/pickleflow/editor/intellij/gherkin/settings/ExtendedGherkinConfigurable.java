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
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.jetbrains.annotations.TestOnly;

import javax.swing.JComponent;
import javax.swing.JPanel;
import java.util.Objects;

/**
 * Settings &gt; Languages &amp; Frameworks &gt; Extended Gherkin: the {@link TagPolicy}, and a properties file that
 * may override it.
 */
public final class ExtendedGherkinConfigurable implements Configurable {

    private final Project project;
    private final ComboBox<TagPolicy.Strictness> strictTags = new ComboBox<>(TagPolicy.Strictness.values());
    private final JBCheckBox allowFlags = new JBCheckBox("Allow plain flag tags, such as @smoke, when strict");
    private final JBCheckBox usePropertiesFile = new JBCheckBox("Read these settings from a properties file");
    private final TextFieldWithBrowseButton propertiesFile = new TextFieldWithBrowseButton();
    private @Nullable JPanel panel;

    public ExtendedGherkinConfigurable(@NotNull Project project) {
        this.project = project;
    }

    @Override
    public @NlsContexts.ConfigurableName String getDisplayName() {
        return "Extended Gherkin";
    }

    @Override
    public @NotNull JComponent createComponent() {
        strictTags.setRenderer(SimpleListCellRenderer.create("", strictness -> switch (strictness) {
            case OFF -> "Off: ignore them";
            case WARNING -> "Warning";
            case ERROR -> "Error";
        }));
        propertiesFile.addBrowseFolderListener(project, FileChooserDescriptorFactory.createSingleFileDescriptor()
                .withTitle("Tag Policy Properties File"));
        usePropertiesFile.addItemListener(event -> propertiesFile.setEnabled(usePropertiesFile.isSelected()));
        JBLabel keys = new JBLabel("<html>Keys: <code>" + TagPolicy.STRICT_KEY + "</code> = off | warning | error, "
                + "<code>" + TagPolicy.ALLOW_FLAGS_KEY + "</code> = true | false. A key the file lacks keeps the "
                + "setting above; the file is read again whenever it is saved.</html>");
        keys.setComponentStyle(UIUtil.ComponentStyle.SMALL);
        keys.setFontColor(UIUtil.FontColor.BRIGHTER);
        panel = FormBuilder.createFormBuilder()
                .addLabeledComponent("Tags no @Meta annotation declares:", strictTags)
                .addComponent(allowFlags)
                .addVerticalGap(8)
                .addComponent(usePropertiesFile)
                .addLabeledComponent("Properties file:", propertiesFile)
                .addComponentToRightColumn(keys)
                .addComponentFillVertically(new JPanel(), 0)
                .getPanel();
        reset();
        return panel;
    }

    @Override
    public boolean isModified() {
        ExtendedGherkinSettings settings = ExtendedGherkinSettings.getInstance(project);
        return !settings.tagPolicy().equals(policy())
                || settings.usePropertiesFile() != usePropertiesFile.isSelected()
                || !settings.propertiesFile().equals(propertiesFile.getText().strip());
    }

    @Override
    public void apply() {
        ExtendedGherkinSettings.getInstance(project)
                .update(policy(), usePropertiesFile.isSelected(), propertiesFile.getText().strip());
    }

    @Override
    public void reset() {
        ExtendedGherkinSettings settings = ExtendedGherkinSettings.getInstance(project);
        strictTags.setSelectedItem(settings.tagPolicy().strictness());
        allowFlags.setSelected(settings.tagPolicy().allowFlags());
        usePropertiesFile.setSelected(settings.usePropertiesFile());
        propertiesFile.setText(settings.propertiesFile());
        propertiesFile.setEnabled(settings.usePropertiesFile());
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

    private TagPolicy policy() {
        TagPolicy.Strictness selected = (TagPolicy.Strictness) strictTags.getSelectedItem();
        return new TagPolicy(Objects.requireNonNullElse(selected, TagPolicy.Strictness.OFF), allowFlags.isSelected());
    }
}
