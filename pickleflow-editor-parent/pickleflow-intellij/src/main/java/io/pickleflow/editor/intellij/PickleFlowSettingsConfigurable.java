package io.pickleflow.editor.intellij;

import com.intellij.openapi.options.Configurable;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.ComboBox;
import com.intellij.ui.components.JBCheckBox;
import com.intellij.ui.components.JBTextField;
import com.intellij.util.ui.FormBuilder;
import com.redhat.devtools.lsp4ij.LanguageServerManager;
import com.redhat.devtools.lsp4ij.ServerStatus;
import org.eclipse.lsp4j.DidChangeConfigurationParams;
import org.jetbrains.annotations.Nls;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import javax.swing.JComponent;
import java.util.Objects;

/**
 * Project settings UI under Tools -> PickleFlow.
 */
public final class PickleFlowSettingsConfigurable implements Configurable {

    private static final String SERVER_ID = "pickleflowLanguageServer";

    private final Project project;
    private @Nullable ComboBox<String> dialectsCombo;
    private @Nullable JBCheckBox strictTagsBox;
    private @Nullable JBCheckBox allowFlagsBox;
    private @Nullable JBCheckBox codeLensBox;
    private @Nullable JBTextField disabledProvidersField;
    private @Nullable JBTextField vocabularyJsonField;
    private @Nullable JBTextField serverJarField;

    public PickleFlowSettingsConfigurable(@NotNull Project project) {
        this.project = Objects.requireNonNull(project, "project");
    }

    @Override
    public @Nls(capitalization = Nls.Capitalization.Title) String getDisplayName() {
        return "PickleFlow";
    }

    @Override
    public @Nullable JComponent createComponent() {
        dialectsCombo = new ComboBox<>(new String[]{"standard", "builtIn"});
        strictTagsBox = new JBCheckBox("Strict @Meta tag validation");
        allowFlagsBox = new JBCheckBox("Allow bare tag flags when strict tags are enabled");
        codeLensBox = new JBCheckBox("Enable run target CodeLens");
        disabledProvidersField = new JBTextField();
        vocabularyJsonField = new JBTextField();
        serverJarField = new JBTextField();
        reset();
        return FormBuilder.createFormBuilder()
                .addLabeledComponent("Dialects:", dialectsCombo)
                .addComponent(strictTagsBox)
                .addComponent(allowFlagsBox)
                .addComponent(codeLensBox)
                .addLabeledComponent("Disabled providers (comma-separated):", disabledProvidersField)
                .addLabeledComponent("Custom vocabulary.json path:", vocabularyJsonField)
                .addLabeledComponent("Override language server JAR (optional):", serverJarField)
                .addComponentFillVertically(new javax.swing.JPanel(), 0)
                .getPanel();
    }

    @Override
    public boolean isModified() {
        PickleFlowSettings.State state = PickleFlowSettings.getInstance(project).getState();
        if (dialectsCombo == null || strictTagsBox == null || allowFlagsBox == null || codeLensBox == null
                || disabledProvidersField == null || vocabularyJsonField == null || serverJarField == null) {
            return false;
        }
        return !Objects.equals(state.dialects, dialectsCombo.getSelectedItem())
                || state.strictTags != strictTagsBox.isSelected()
                || state.allowFlags != allowFlagsBox.isSelected()
                || state.codeLens != codeLensBox.isSelected()
                || !Objects.equals(state.disabledProviders, disabledProvidersField.getText())
                || !Objects.equals(state.vocabularyJsonPath, vocabularyJsonField.getText())
                || !Objects.equals(state.serverJarPath, serverJarField.getText());
    }

    @Override
    public void apply() {
        if (dialectsCombo == null || strictTagsBox == null || allowFlagsBox == null || codeLensBox == null
                || disabledProvidersField == null || vocabularyJsonField == null || serverJarField == null) {
            return;
        }
        PickleFlowSettings.State state = PickleFlowSettings.getInstance(project).getState();
        String previousJar = state.serverJarPath;
        boolean previousCodeLens = state.codeLens;

        Object selectedDialect = dialectsCombo.getSelectedItem();
        state.dialects = selectedDialect != null ? selectedDialect.toString() : "standard";
        state.strictTags = strictTagsBox.isSelected();
        state.allowFlags = allowFlagsBox.isSelected();
        state.codeLens = codeLensBox.isSelected();
        state.disabledProviders = disabledProvidersField.getText().strip();
        state.vocabularyJsonPath = vocabularyJsonField.getText().strip();
        state.serverJarPath = serverJarField.getText().strip();

        LanguageServerManager manager = LanguageServerManager.getInstance(project);
        if (!Objects.equals(previousJar, state.serverJarPath) || previousCodeLens != state.codeLens) {
            manager.stop(SERVER_ID);
            manager.start(SERVER_ID);
            return;
        }
        if (manager.getServerStatus(SERVER_ID) == ServerStatus.started) {
            manager.getLanguageServer(SERVER_ID).thenAccept(item -> {
                if (item != null) {
                    item.getWorkspaceService().didChangeConfiguration(
                            new DidChangeConfigurationParams(PickleFlowLanguageClient.buildConfigurationPayload(project)));
                }
            });
        }
    }

    @Override
    public void reset() {
        PickleFlowSettings.State state = PickleFlowSettings.getInstance(project).getState();
        if (dialectsCombo != null) {
            dialectsCombo.setSelectedItem(state.dialects);
        }
        if (strictTagsBox != null) {
            strictTagsBox.setSelected(state.strictTags);
        }
        if (allowFlagsBox != null) {
            allowFlagsBox.setSelected(state.allowFlags);
        }
        if (codeLensBox != null) {
            codeLensBox.setSelected(state.codeLens);
        }
        if (disabledProvidersField != null) {
            disabledProvidersField.setText(state.disabledProviders);
        }
        if (vocabularyJsonField != null) {
            vocabularyJsonField.setText(state.vocabularyJsonPath);
        }
        if (serverJarField != null) {
            serverJarField.setText(state.serverJarPath);
        }
    }
}
