package io.github.pickleflow.intellij.java;

import com.intellij.openapi.util.IconLoader;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import io.github.pickleflow.intellij.gherkin.api.GherkinIcons;

import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.util.HashSet;
import java.util.Set;
import javax.swing.Icon;

/**
 * Verifies that PickleFlow: JVM's plugin logo and shared feature icon render distinct light and dark variants
 * (including the SVG mask cutout around the JVM badge).
 */
public class PickleFlowJavaIconsIntegrationTest extends BasePlatformTestCase {

    @Override
    protected void setUp() throws Exception {
        super.setUp();
        IconLoader.activate();
    }

    public void testPluginLogoAndSharedFeatureIconRenderDistinctLightAndDarkVariants() {
        Icon pluginIcon = IconLoader.findIcon("/META-INF/pluginIcon.svg", PickleFlowJavaBundle.class);
        assertNotNull("Expected pluginIcon.svg", pluginIcon);
        BufferedImage lightImg = renderAt2x(IconLoader.getDarkIcon(pluginIcon, false));
        BufferedImage darkImg = renderAt2x(IconLoader.getDarkIcon(pluginIcon, true));
        Set<Integer> light = sampleOpaqueRgb(lightImg);
        Set<Integer> dark = sampleOpaqueRgb(darkImg);
        int lx = (int) Math.round(14.7 * lightImg.getWidth() / 40.0);
        int ly = (int) Math.round(28.5 * lightImg.getHeight() / 40.0);
        int px = (int) Math.round(16.5 * lightImg.getWidth() / 40.0);
        int py = (int) Math.round(24.5 * lightImg.getHeight() / 40.0);
        assertTrue("Light logo should include dark pill #170B2B", light.contains(0x170B2B));
        assertTrue("Light logo should include light cloud #6600CC", light.contains(0x6600CC));
        assertTrue("Light logo should include light cloud #4B0096", light.contains(0x4B0096));
        assertTrue("Dark logo should include light pill #F3EDFC", dark.contains(0xF3EDFC));
        assertTrue("Dark logo should include dark cloud #8F4DFF", dark.contains(0x8F4DFF));
        assertTrue("Dark logo should include dark cloud #B98AFF", dark.contains(0xB98AFF));
        assertEquals("Cutout gap should stay transparent in light logo", 0, (lightImg.getRGB(lx, ly) >>> 24) & 0xFF);
        assertEquals("Cutout gap should stay transparent in dark logo", 0, (darkImg.getRGB(lx, ly) >>> 24) & 0xFF);
        assertEquals("Pill should be #170B2B in light logo", 0x170B2B, lightImg.getRGB(px, py) & 0xFFFFFF);
        assertEquals("Pill should be #F3EDFC in dark logo", 0xF3EDFC, darkImg.getRGB(px, py) & 0xFFFFFF);

        // Also check shared GherkinIcons.FEATURE across the plugin boundary
        Set<Integer> featureLight = sampleOpaqueRgb(renderAt2x(IconLoader.getDarkIcon(GherkinIcons.FEATURE, false)));
        Set<Integer> featureDark = sampleOpaqueRgb(renderAt2x(IconLoader.getDarkIcon(GherkinIcons.FEATURE, true)));
        assertTrue("Shared feature icon light should include #6600CC", featureLight.contains(0x6600CC));
        assertTrue("Shared feature icon dark should include #8F4DFF", featureDark.contains(0x8F4DFF));
    }

    private static BufferedImage renderAt2x(Icon icon) {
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
        return img;
    }

    private static Set<Integer> sampleOpaqueRgb(BufferedImage img) {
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
