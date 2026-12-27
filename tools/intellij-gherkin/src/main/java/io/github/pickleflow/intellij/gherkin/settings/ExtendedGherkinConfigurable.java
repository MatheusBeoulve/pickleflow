package io.github.pickleflow.intellij.gherkin.settings;

import com.intellij.openapi.fileChooser.FileChooserDescriptorFactory;
import com.intellij.openapi.options.Configurable;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.ComboBox;
import com.intellij.openapi.ui.TextFieldWithBrowseButton;
import com.intellij.openapi.util.NlsContexts;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.ui.SimpleListCellRenderer;
import com.intellij.ui.TitledSeparator;
import com.intellij.ui.components.JBCheckBox;
import com.intellij.ui.components.JBLabel;
import com.intellij.util.ui.FormBuilder;
import com.intellij.util.ui.UIUtil;
import io.github.pickleflow.intellij.gherkin.ExtendedGherkinBundle;
import io.github.pickleflow.intellij.gherkin.ExtendedGherkinLanguageService;
import org.jetbrains.annotations.TestOnly;
import org.jspecify.annotations.Nullable;

import java.util.Objects;
import javax.swing.JComponent;
import javax.swing.JPanel;

/**
 * Settings &gt; Languages &amp; Frameworks &gt; PickleFlow: the project configuration file ({@code .properties} or
 * {@code .json}) and the {@link TagPolicy}.
 */
public final class ExtendedGherkinConfigurable implements Configurable {

    private final Project project;
    private final JBCheckBox usePropertiesFile =
            new JBCheckBox(ExtendedGherkinBundle.message("settings.use.properties.file"));
    private final TextFieldWithBrowseButton propertiesFile = new TextFieldWithBrowseButton();
    private final ComboBox<TagPolicy.Strictness> strictTags = new ComboBox<>(TagPolicy.Strictness.values());
    private final JBCheckBox allowFlags = new JBCheckBox(ExtendedGherkinBundle.message("settings.allow.flags"));
    private final JBLabel strictOverrideHint = hintLabel("");
    private final JBLabel allowFlagsOverrideHint = hintLabel("");
    private @Nullable JPanel panel;

    public ExtendedGherkinConfigurable(Project project) {
        this.project = project;
    }

    @Override
    public @NlsContexts.ConfigurableName String getDisplayName() {
        return ExtendedGherkinBundle.message("configurable.name");
    }

    @Override
    public JComponent createComponent() {
        strictTags.setRenderer(SimpleListCellRenderer.create("", strictness -> switch (strictness) {
            case OFF -> ExtendedGherkinBundle.message("settings.strict.off");
            case WARNING -> ExtendedGherkinBundle.message("settings.strict.warning");
            case ERROR -> ExtendedGherkinBundle.message("settings.strict.error");
        }));
        propertiesFile.addBrowseFolderListener(project, FileChooserDescriptorFactory.createSingleFileDescriptor()
                .withTitle(ExtendedGherkinBundle.message("settings.properties.file.chooser.title")));
        usePropertiesFile.addItemListener(event -> {
            propertiesFile.setEnabled(usePropertiesFile.isSelected());
            updateOverrideHints();
        });
        JBLabel fileNote = hintLabel(ExtendedGherkinBundle.message("settings.properties.file.note"));
        JBLabel strictKeyHint = hintLabel(ExtendedGherkinBundle.message("settings.strict.property",
                TagPolicy.STRICT_KEY, TagPolicy.JSON_STRICT_KEY));
        JBLabel allowFlagsKeyHint = hintLabel(ExtendedGherkinBundle.message("settings.allow.flags.property",
                TagPolicy.ALLOW_FLAGS_KEY, TagPolicy.JSON_ALLOW_FLAGS_KEY));
        panel = FormBuilder.createFormBuilder()
                .addComponent(new TitledSeparator(ExtendedGherkinBundle.message("settings.section.config.file")))
                .addComponent(usePropertiesFile)
                .addLabeledComponent(ExtendedGherkinBundle.message("settings.properties.file.label"), propertiesFile)
                .addComponentToRightColumn(fileNote)
                .addComponent(new TitledSeparator(ExtendedGherkinBundle.message("settings.section.tag.policy")))
                .addLabeledComponent(ExtendedGherkinBundle.message("settings.strict.label"), strictTags)
                .addComponentToRightColumn(strictKeyHint)
                .addComponentToRightColumn(strictOverrideHint)
                .addVerticalGap(4)
                .addComponent(allowFlags)
                .addComponentToRightColumn(allowFlagsKeyHint)
                .addComponentToRightColumn(allowFlagsOverrideHint)
                .addComponentFillVertically(new JPanel(), 0)
                .getPanel();
        reset();
        return Objects.requireNonNull(panel);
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
        updateOverrideHints();
    }

    @Override
    public void reset() {
        ExtendedGherkinSettings settings = ExtendedGherkinSettings.getInstance(project);
        strictTags.setSelectedItem(settings.tagPolicy().strictness());
        allowFlags.setSelected(settings.tagPolicy().allowFlags());
        usePropertiesFile.setSelected(settings.usePropertiesFile());
        propertiesFile.setText(settings.propertiesFile());
        propertiesFile.setEnabled(settings.usePropertiesFile());
        updateOverrideHints();
    }

    @Override
    public void disposeUIResources() {
        panel = null;
    }

    @TestOnly
    public ComboBox<TagPolicy.Strictness> strictTags() {
        return strictTags;
    }

    @TestOnly
    public JBCheckBox allowFlags() {
        return allowFlags;
    }

    @TestOnly
    public JBCheckBox usePropertiesFile() {
        return usePropertiesFile;
    }

    @TestOnly
    public TextFieldWithBrowseButton propertiesFile() {
        return propertiesFile;
    }

    @TestOnly
    public JBLabel strictOverrideHint() {
        return strictOverrideHint;
    }

    @TestOnly
    public JBLabel allowFlagsOverrideHint() {
        return allowFlagsOverrideHint;
    }

    private void updateOverrideHints() {
        ExtendedGherkinLanguageService service = ExtendedGherkinLanguageService.getInstance(project);
        TagPolicy.Loaded loaded = service.resolvedTagPolicy();
        VirtualFile file = service.tagPolicyFile();
        String fileName = file != null ? file.getName() : ExtendedGherkinSettings.getInstance(project).propertiesFile();
        boolean active = usePropertiesFile.isSelected() && file != null && !file.isDirectory();
        updateHint(strictOverrideHint, active && loaded.strictFromFile(), fileName);
        updateHint(allowFlagsOverrideHint, active && loaded.allowFlagsFromFile(), fileName);
    }

    private static void updateHint(JBLabel label, boolean overridden, String fileName) {
        if (overridden) {
            label.setText(ExtendedGherkinBundle.message("settings.overridden.by.file", fileName));
            label.setVisible(true);
        } else {
            label.setText("");
            label.setVisible(false);
        }
    }

    private static JBLabel hintLabel(@NlsContexts.Label String text) {
        JBLabel label = new JBLabel(text);
        label.setComponentStyle(UIUtil.ComponentStyle.SMALL);
        label.setFontColor(UIUtil.FontColor.BRIGHTER);
        return label;
    }

    private TagPolicy policy() {
        TagPolicy.Strictness selected = (TagPolicy.Strictness) strictTags.getSelectedItem();
        return new TagPolicy(Objects.requireNonNullElse(selected, TagPolicy.Strictness.OFF), allowFlags.isSelected());
    }
}
