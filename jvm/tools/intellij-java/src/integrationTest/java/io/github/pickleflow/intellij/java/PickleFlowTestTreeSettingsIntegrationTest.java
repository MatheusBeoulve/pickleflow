package io.github.pickleflow.intellij.java;

import com.intellij.openapi.options.Configurable;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import io.github.pickleflow.intellij.java.execution.PickleFlowTestTreeConfigurable;
import io.github.pickleflow.intellij.java.execution.PickleFlowTestTreeSettings;

/**
 * The Test Runner settings page: whether arounds and configurers are nodes of the test tree, and whether
 * {@code Examples} lines carry run icons.
 */
public class PickleFlowTestTreeSettingsIntegrationTest extends BasePlatformTestCase {

    @Override
    protected void tearDown() throws Exception {
        try {
            PickleFlowTestTreeSettings.getInstance().testTreeDetail(PickleFlowTestTreeSettings.TestTreeDetail.AROUNDS);
            PickleFlowTestTreeSettings.getInstance().defaultParallelism(0);
            PickleFlowTestTreeSettings.getInstance().examplesRunIcon(false);
            PickleFlowTestTreeSettings.getInstance().examplesRowRunIcons(false);
        } catch (Throwable e) {
            addSuppressedException(e);
        } finally {
            super.tearDown();
        }
    }

    public void testShowsAroundsByDefault() {
        assertEquals(PickleFlowTestTreeSettings.TestTreeDetail.AROUNDS,
                PickleFlowTestTreeSettings.getInstance().testTreeDetail());
        assertTrue(PickleFlowTestTreeSettings.getInstance().showArounds());
        assertEquals(0, PickleFlowTestTreeSettings.getInstance().defaultParallelism());
    }

    public void testHidesExamplesRunIconsByDefault() {
        assertFalse(PickleFlowTestTreeSettings.getInstance().examplesRunIcon());
        assertFalse(PickleFlowTestTreeSettings.getInstance().examplesRowRunIcons());
    }

    public void testTheSettingsPageAppliesTheExamplesRunIcons() {
        PickleFlowTestTreeConfigurable page = new PickleFlowTestTreeConfigurable();
        try {
            page.createComponent();
            assertFalse(page.examplesRunIcon().isSelected());
            assertFalse(page.examplesRowRunIcons().isSelected());

            page.examplesRowRunIcons().setSelected(true);
            assertTrue(page.isModified());
            page.apply();
            assertFalse(page.isModified());
            assertFalse(PickleFlowTestTreeSettings.getInstance().examplesRunIcon());
            assertTrue(PickleFlowTestTreeSettings.getInstance().examplesRowRunIcons());

            page.examplesRunIcon().setSelected(true);
            page.apply();
            assertTrue(PickleFlowTestTreeSettings.getInstance().examplesRunIcon());
            assertTrue(PickleFlowTestTreeSettings.getInstance().showArounds());

            page.examplesRunIcon().setSelected(false);
            page.reset();
            assertTrue(page.examplesRunIcon().isSelected());
        } finally {
            page.disposeUIResources();
        }
    }

    public void testIsAPageUnderPickleFlowNamedJvm() {
        assertTrue(Configurable.APPLICATION_CONFIGURABLE.getExtensionList().stream()
                .anyMatch(page -> "io.github.pickleflow.java.settings.testTree".equals(page.id)
                        && "io.github.pickleflow.gherkin.settings".equals(page.parentId)
                        && PickleFlowTestTreeConfigurable.class.getName().equals(page.instanceClass)));
        assertEquals("JVM", new PickleFlowTestTreeConfigurable().getDisplayName());
    }

    public void testTheSettingsPageAppliesAndResets() {
        PickleFlowTestTreeConfigurable page = new PickleFlowTestTreeConfigurable();
        try {
            page.createComponent();
            assertFalse(page.isModified());
            assertEquals(PickleFlowTestTreeSettings.TestTreeDetail.AROUNDS, page.testTreeDetail().getSelectedItem());
            assertEquals(0, page.defaultParallelism().getNumber());

            page.testTreeDetail().setSelectedItem(PickleFlowTestTreeSettings.TestTreeDetail.SCENARIOS);
            page.defaultParallelism().setNumber(4);
            assertTrue(page.isModified());
            page.apply();
            assertFalse(page.isModified());
            assertEquals(PickleFlowTestTreeSettings.TestTreeDetail.SCENARIOS,
                    PickleFlowTestTreeSettings.getInstance().testTreeDetail());
            assertFalse(PickleFlowTestTreeSettings.getInstance().showArounds());
            assertEquals(4, PickleFlowTestTreeSettings.getInstance().defaultParallelism());

            page.testTreeDetail().setSelectedItem(PickleFlowTestTreeSettings.TestTreeDetail.STEPS);
            page.defaultParallelism().setNumber(2);
            page.reset();
            assertEquals(PickleFlowTestTreeSettings.TestTreeDetail.SCENARIOS, page.testTreeDetail().getSelectedItem());
            assertEquals(4, page.defaultParallelism().getNumber());
        } finally {
            page.disposeUIResources();
        }
    }
}
