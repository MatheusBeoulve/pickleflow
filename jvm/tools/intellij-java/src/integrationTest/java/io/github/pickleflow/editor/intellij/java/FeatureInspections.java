package io.github.pickleflow.editor.intellij.java;

import com.intellij.codeInspection.InspectionProfileEntry;
import com.intellij.codeInspection.LocalInspectionEP;

import java.util.Set;

/**
 * The inspections that show problems, as {@code plugin.xml} registers them, for a test to enable: the Extended
 * Gherkin ones and the glue ones (a light test runs no inspection it does not enable). The unused-glue inspections
 * are left to the tests about them.
 */
final class FeatureInspections {

    private static final Set<String> GLUE = Set.of(GlueProblemInspection.Steps.class.getName(),
            GlueProblemInspection.Converters.class.getName(), GlueProblemInspection.Hooks.class.getName(),
            GlueProblemInspection.Filters.class.getName(), GlueProblemInspection.Tags.class.getName(),
            GlueProblemInspection.Declarations.class.getName(), PackageGlueWithoutFeaturesInspection.class.getName());

    private FeatureInspections() {}

    /** @return a new instance of each */
    static InspectionProfileEntry[] all() {
        return LocalInspectionEP.LOCAL_INSPECTION.getExtensionList().stream()
                .filter(registered -> "ExtendedGherkin".equals(registered.language)
                        || GLUE.contains(registered.implementationClass))
                .map(LocalInspectionEP::instantiateTool)
                .toArray(InspectionProfileEntry[]::new);
    }
}
