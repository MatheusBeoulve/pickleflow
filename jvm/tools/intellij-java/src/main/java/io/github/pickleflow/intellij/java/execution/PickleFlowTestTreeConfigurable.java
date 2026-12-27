package io.github.pickleflow.intellij.java.execution;

import com.intellij.openapi.options.Configurable;
import com.intellij.openapi.ui.ComboBox;
import com.intellij.openapi.util.NlsContexts;
import com.intellij.ui.JBIntSpinner;
import com.intellij.ui.SimpleListCellRenderer;
import com.intellij.ui.TitledSeparator;
import com.intellij.ui.components.JBCheckBox;
import com.intellij.ui.components.JBLabel;
import com.intellij.util.ui.FormBuilder;
import com.intellij.util.ui.UIUtil;
import io.github.pickleflow.intellij.java.PickleFlowJavaBundle;
import org.jetbrains.annotations.TestOnly;
import org.jspecify.annotations.Nullable;

import java.util.Objects;
import javax.swing.JComponent;
import javax.swing.JPanel;

/**
 * Settings &gt; Languages &amp; Frameworks &gt; PickleFlow &gt; JVM: how PickleFlow runs show in the
 * test tree, default run parallelism, and which {@code Examples} lines carry a run icon, for every project.
 */
public final class PickleFlowTestTreeConfigurable implements Configurable {

    private final ComboBox<PickleFlowTestTreeSettings.TestTreeDetail> testTreeDetail =
            new ComboBox<>(PickleFlowTestTreeSettings.TestTreeDetail.values());
    private final JBIntSpinner defaultParallelism = new JBIntSpinner(0, 0, 1024);
    private final JBCheckBox examplesRunIcon =
            new JBCheckBox(PickleFlowJavaBundle.message("settings.test.tree.examples"));
    private final JBCheckBox examplesRowRunIcons =
            new JBCheckBox(PickleFlowJavaBundle.message("settings.test.tree.examples.rows"));
    private @Nullable JPanel panel;

    @Override
    public @NlsContexts.ConfigurableName String getDisplayName() {
        return PickleFlowJavaBundle.message("settings.test.tree.name");
    }

    @Override
    public JComponent createComponent() {
        testTreeDetail.setRenderer(SimpleListCellRenderer.create("", detail -> switch (detail) {
            case SCENARIOS -> PickleFlowJavaBundle.message("settings.test.tree.detail.scenarios");
            case STEPS -> PickleFlowJavaBundle.message("settings.test.tree.detail.steps");
            case AROUNDS -> PickleFlowJavaBundle.message("settings.test.tree.detail.arounds");
        }));
        JBLabel detailPropertyHint = hintLabel(PickleFlowJavaBundle.message("settings.test.tree.arounds.property",
                "pickleflow.reporting.teamcity.detail"));
        JBLabel note = hintLabel(PickleFlowJavaBundle.message("settings.test.tree.arounds.note"));
        JBLabel parallelismPropertyHint = hintLabel(PickleFlowJavaBundle.message("settings.execution.parallelism.property",
                "pickleflow.parallelism"));
        panel = FormBuilder.createFormBuilder()
                .addComponent(new TitledSeparator(PickleFlowJavaBundle.message("settings.test.tree.section")))
                .addLabeledComponent(PickleFlowJavaBundle.message("settings.test.tree.detail.label"), testTreeDetail)
                .addComponentToRightColumn(detailPropertyHint)
                .addComponentToRightColumn(note)
                .addComponent(new TitledSeparator(PickleFlowJavaBundle.message("settings.execution.section")))
                .addLabeledComponent(PickleFlowJavaBundle.message("settings.execution.parallelism.label"),
                        defaultParallelism)
                .addComponentToRightColumn(parallelismPropertyHint)
                .addComponent(new TitledSeparator(PickleFlowJavaBundle.message("settings.test.tree.gutter")))
                .addComponent(examplesRunIcon)
                .addComponent(examplesRowRunIcons)
                .addComponentFillVertically(new JPanel(), 0)
                .getPanel();
        reset();
        return Objects.requireNonNull(panel);
    }

    @Override
    public boolean isModified() {
        PickleFlowTestTreeSettings settings = PickleFlowTestTreeSettings.getInstance();
        return settings.testTreeDetail() != selectedDetail()
                || settings.defaultParallelism() != defaultParallelism.getNumber()
                || settings.examplesRunIcon() != examplesRunIcon.isSelected()
                || settings.examplesRowRunIcons() != examplesRowRunIcons.isSelected();
    }

    @Override
    public void apply() {
        PickleFlowTestTreeSettings settings = PickleFlowTestTreeSettings.getInstance();
        settings.testTreeDetail(selectedDetail());
        settings.defaultParallelism(defaultParallelism.getNumber());
        if (settings.examplesRunIcon() != examplesRunIcon.isSelected()) {
            settings.examplesRunIcon(examplesRunIcon.isSelected());
        }
        if (settings.examplesRowRunIcons() != examplesRowRunIcons.isSelected()) {
            settings.examplesRowRunIcons(examplesRowRunIcons.isSelected());
        }
    }

    @Override
    public void reset() {
        PickleFlowTestTreeSettings settings = PickleFlowTestTreeSettings.getInstance();
        testTreeDetail.setSelectedItem(settings.testTreeDetail());
        defaultParallelism.setNumber(settings.defaultParallelism());
        examplesRunIcon.setSelected(settings.examplesRunIcon());
        examplesRowRunIcons.setSelected(settings.examplesRowRunIcons());
    }

    @Override
    public void disposeUIResources() {
        panel = null;
    }

    @TestOnly
    public ComboBox<PickleFlowTestTreeSettings.TestTreeDetail> testTreeDetail() {
        return testTreeDetail;
    }

    @TestOnly
    public JBIntSpinner defaultParallelism() {
        return defaultParallelism;
    }

    @TestOnly
    public JBCheckBox examplesRunIcon() {
        return examplesRunIcon;
    }

    @TestOnly
    public JBCheckBox examplesRowRunIcons() {
        return examplesRowRunIcons;
    }

    private PickleFlowTestTreeSettings.TestTreeDetail selectedDetail() {
        PickleFlowTestTreeSettings.TestTreeDetail selected =
                (PickleFlowTestTreeSettings.TestTreeDetail) testTreeDetail.getSelectedItem();
        return Objects.requireNonNullElse(selected, PickleFlowTestTreeSettings.TestTreeDetail.AROUNDS);
    }

    private static JBLabel hintLabel(@NlsContexts.Label String text) {
        JBLabel label = new JBLabel(text);
        label.setComponentStyle(UIUtil.ComponentStyle.SMALL);
        label.setFontColor(UIUtil.FontColor.BRIGHTER);
        return label;
    }
}
