package io.pickleflow.editor.intellij.java.execution;

import com.intellij.application.options.ModulesComboBox;
import com.intellij.execution.ui.CommonJavaParametersPanel;
import com.intellij.openapi.options.SettingsEditor;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.ComboBox;
import com.intellij.ui.JBIntSpinner;
import com.intellij.ui.components.JBTextField;
import com.intellij.util.ui.FormBuilder;
import io.pickleflow.editor.intellij.java.PickleFlowJavaBundle;
import org.jetbrains.annotations.NotNull;

import javax.swing.JComponent;
import javax.swing.JPanel;

/**
 * Settings UI editor for {@link PickleFlowRunConfiguration}.
 */
public final class PickleFlowSettingsEditor extends SettingsEditor<PickleFlowRunConfiguration> {

    private final ComboBox<PickleFlowRunTargetKind> targetKindCombo =
            new ComboBox<>(PickleFlowRunTargetKind.values());
    private final JBTextField targetPathField = new JBTextField();
    private final JBIntSpinner lineSpinner = new JBIntSpinner(0, 0, Integer.MAX_VALUE);
    private final JBTextField queryField = new JBTextField();
    private final JBIntSpinner parallelismSpinner = new JBIntSpinner(0, 0, 1024);
    private final ModulesComboBox moduleCombo = new ModulesComboBox();
    private final CommonJavaParametersPanel javaParameters = new CommonJavaParametersPanel();

    /** Creates the editor bound to {@code project}. */
    public PickleFlowSettingsEditor(@NotNull Project project) {
        moduleCombo.fillModules(project);
        targetKindCombo.addActionListener(e -> updateEnabledFields());
        updateEnabledFields();
    }

    @Override
    protected void resetEditorFrom(@NotNull PickleFlowRunConfiguration config) {
        targetKindCombo.setSelectedItem(config.getTargetKind());
        targetPathField.setText(config.getTargetPath());
        lineSpinner.setNumber(config.getLineNumber());
        queryField.setText(config.getQuery());
        parallelismSpinner.setNumber(config.getParallelism());
        moduleCombo.setSelectedModule(config.getConfigurationModule().getModule());
        javaParameters.reset(config);
        updateEnabledFields();
    }

    @Override
    protected void applyEditorTo(@NotNull PickleFlowRunConfiguration config) {
        PickleFlowRunTargetKind selected = (PickleFlowRunTargetKind) targetKindCombo.getSelectedItem();
        config.setTargetKind(selected != null ? selected : PickleFlowRunTargetKind.ALL);
        config.setTargetPath(targetPathField.getText().trim());
        config.setLineNumber(lineSpinner.getNumber());
        config.setQuery(queryField.getText().trim());
        config.setParallelism(parallelismSpinner.getNumber());
        config.setModule(moduleCombo.getSelectedModule());
        javaParameters.applyTo(config);
    }

    @Override
    protected @NotNull JComponent createEditor() {
        return FormBuilder.createFormBuilder()
                .addLabeledComponent(PickleFlowJavaBundle.message("run.config.target.kind"), targetKindCombo)
                .addLabeledComponent(PickleFlowJavaBundle.message("run.config.target.path"), targetPathField)
                .addLabeledComponent(PickleFlowJavaBundle.message("run.config.target.line"), lineSpinner)
                .addLabeledComponent(PickleFlowJavaBundle.message("run.config.query"), queryField)
                .addLabeledComponent(PickleFlowJavaBundle.message("run.config.parallelism"), parallelismSpinner)
                .addLabeledComponent(PickleFlowJavaBundle.message("run.config.module"), moduleCombo)
                .addComponent(javaParameters)
                .addComponentFillVertically(new JPanel(), 0)
                .getPanel();
    }

    private void updateEnabledFields() {
        PickleFlowRunTargetKind kind = (PickleFlowRunTargetKind) targetKindCombo.getSelectedItem();
        boolean needsPath = kind == PickleFlowRunTargetKind.DIRECTORY
                || kind == PickleFlowRunTargetKind.FEATURE_FILE
                || kind == PickleFlowRunTargetKind.LINE;
        targetPathField.setEnabled(needsPath);
        lineSpinner.setEnabled(kind == PickleFlowRunTargetKind.LINE);
    }
}
