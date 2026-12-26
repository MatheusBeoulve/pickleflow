package io.github.pickleflow.intellij.gherkin;

import com.intellij.ide.plugins.IdeaPluginDescriptor;
import com.intellij.ide.plugins.PluginManagerCore;
import com.intellij.openapi.actionSystem.ActionManager;
import com.intellij.openapi.actionSystem.AnAction;
import com.intellij.openapi.extensions.PluginId;
import com.intellij.openapi.util.IconLoader;
import com.intellij.openapi.wm.ToolWindowEP;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import io.github.pickleflow.intellij.gherkin.api.GherkinIcons;

import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.util.HashSet;
import java.util.Set;
import javax.swing.Icon;

/**
 * Verifies that every registered {@code PickleFlow: Gherkin} icon loads distinct light and dark variants.
 */
public class ExtendedGherkinIconsIntegrationTest extends BasePlatformTestCase {

    @Override
    protected void setUp() throws Exception {
        super.setUp();
        IconLoader.activate();
    }

    public void testFeatureAndTagQueryIconsHaveDistinctDarkVariants() {
        assertColors("GherkinIcons.FEATURE", GherkinIcons.FEATURE, 0x6600CC, 0x8F4DFF);
        assertColors("ExtendedGherkinIcons.TAG_QUERY", ExtendedGherkinIcons.TAG_QUERY, 0x6C707E, 0xCED0D6);

        Icon newUiTagQuery = IconLoader.getIcon("/icons/expui/tagQuery.svg", ExtendedGherkinIcons.class);
        assertEquals("Expected 20x20 New UI Tag Query icon", 20, newUiTagQuery.getIconWidth());
        assertEquals("Expected 20x20 New UI Tag Query icon", 20, newUiTagQuery.getIconHeight());
        assertColors("New UI expui/tagQuery.svg", newUiTagQuery, 0x6C707E, 0xCED0D6);
    }

    public void testActionToolWindowAndPluginLogoIconsHaveDistinctDarkVariants() {
        AnAction newFeature = ActionManager.getInstance().getAction("io.github.pickleflow.gherkin.NewFeatureFile");
        assertNotNull("Expected NewFeatureFile action", newFeature);
        Icon actionIcon = newFeature.getTemplatePresentation().getIcon();
        assertNotNull("Expected NewFeatureFile icon", actionIcon);
        assertSame("NewFeatureFile action should reuse ExtendedGherkinIcons.FEATURE",
                ExtendedGherkinIcons.FEATURE, actionIcon);
        assertColors("NewFeatureFile action icon", actionIcon, 0x6600CC, 0x8F4DFF);

        ToolWindowEP toolWindow = ToolWindowEP.EP_NAME.getExtensionList().stream()
                .filter(ep -> "ExtendedGherkinTagQuery".equals(ep.id))
                .findFirst()
                .orElse(null);
        assertNotNull("Expected ExtendedGherkinTagQuery tool window", toolWindow);
        IdeaPluginDescriptor plugin = PluginManagerCore.getPlugin(PluginId.getId("io.github.pickleflow.gherkin"));
        assertNotNull(plugin);
        assertEquals("Tool window should reference ExtendedGherkinIcons.TAG_QUERY",
                "io.github.pickleflow.intellij.gherkin.ExtendedGherkinIcons.TAG_QUERY", toolWindow.icon);
        Icon twIcon = IconLoader.findIcon(toolWindow.icon, plugin.getPluginClassLoader());
        assertNotNull("Expected toolWindow icon for " + toolWindow.icon, twIcon);
        assertColors("ExtendedGherkinTagQuery toolWindow icon", twIcon, 0x6C707E, 0xCED0D6);

        Icon pluginIcon = IconLoader.findIcon("/META-INF/pluginIcon.svg", ExtendedGherkinIcons.class);
        assertNotNull("Expected pluginIcon.svg", pluginIcon);
        assertColors("pluginIcon.svg", pluginIcon, 0x6600CC, 0x8F4DFF);
    }

    private static void assertColors(String label, Icon icon, int expectedLightRgb, int expectedDarkRgb) {
        Set<Integer> lightColors = sampleOpaqueRgb(IconLoader.getDarkIcon(icon, false));
        Set<Integer> darkColors = sampleOpaqueRgb(IconLoader.getDarkIcon(icon, true));
        assertTrue(label + " light variant missing #" + String.format("%06X", expectedLightRgb)
                + " (found " + lightColors.size() + " colors)", lightColors.contains(expectedLightRgb));
        assertTrue(label + " dark variant missing #" + String.format("%06X", expectedDarkRgb)
                + " (found " + darkColors.size() + " colors)", darkColors.contains(expectedDarkRgb));
        assertFalse(label + " rendered identical colors in light and dark modes", lightColors.equals(darkColors));
    }

    private static Set<Integer> sampleOpaqueRgb(Icon icon) {
        int scale = 2;
        int width = Math.max(1, icon.getIconWidth()) * scale;
        int height = Math.max(1, icon.getIconHeight()) * scale;
        BufferedImage img = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = img.createGraphics();
        try {
            g.scale(scale, scale);
            icon.paintIcon(null, g, 0, 0);
        } finally {
            g.dispose();
        }
        Set<Integer> colors = new HashSet<>();
        for (int y = 0; y < img.getHeight(); y++) {
            for (int x = 0; x < img.getWidth(); x++) {
                int argb = img.getRGB(x, y);
                if (((argb >>> 24) & 0xFF) >= 200) {
                    colors.add(argb & 0xFFFFFF);
                }
            }
        }
        return colors;
    }
}
