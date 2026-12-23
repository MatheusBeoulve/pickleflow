package io.github.pickleflow.editor.intellij.gherkin;

import com.intellij.codeInspection.InspectionProfileEntry;
import com.intellij.codeInspection.LocalInspectionEP;

/**
 * The Extended Gherkin inspections, as {@code plugin.xml} registers them, for a test to enable: a light test runs no
 * inspection it does not enable.
 */
final class FeatureInspections {

    private FeatureInspections() {}

    /** @return a new instance of each */
    static InspectionProfileEntry[] all() {
        return LocalInspectionEP.LOCAL_INSPECTION.getExtensionList().stream()
                .filter(registered -> "ExtendedGherkin".equals(registered.language))
                .map(LocalInspectionEP::instantiateTool)
                .toArray(InspectionProfileEntry[]::new);
    }
}
