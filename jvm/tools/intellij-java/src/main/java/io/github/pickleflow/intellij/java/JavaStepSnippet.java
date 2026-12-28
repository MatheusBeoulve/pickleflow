package io.github.pickleflow.intellij.java;

import com.intellij.openapi.module.Module;
import com.intellij.openapi.module.ModuleUtilCore;
import com.intellij.openapi.project.Project;
import com.intellij.psi.JavaPsiFacade;
import com.intellij.psi.PsiClass;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import com.intellij.psi.PsiMethod;
import com.intellij.psi.search.GlobalSearchScope;
import io.github.pickleflow.gherkin.model.DataTable;
import io.github.pickleflow.gherkin.model.DocString;
import io.github.pickleflow.gherkin.syntax.StepSnippets;
import io.github.pickleflow.glue.annotation.api.Given;
import io.github.pickleflow.glue.annotation.api.Step;
import io.github.pickleflow.glue.annotation.api.Then;
import io.github.pickleflow.glue.annotation.api.When;
import io.github.pickleflow.glue.model.api.GlueStep;
import io.github.pickleflow.intellij.gherkin.api.GherkinStepSnippet;
import org.jspecify.annotations.Nullable;

import java.util.EnumMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Writes the step definition for a step no definition matches, for the editor to copy: a method annotated for the
 * step's keyword ({@code @Given}, {@code @When}, {@code @Then}, or {@code @Step} for {@code *}), with a parameter per
 * value, in the language the feature's module writes its glue in (Java, Kotlin or Groovy), its types named by their
 * simple names, for the IDE to import where it is pasted. Its body fails until it is written: with the run's
 * {@code PendingException} when the module has it, which reports the step as pending, else with an
 * {@code UnsupportedOperationException}.
 */
public final class JavaStepSnippet implements GherkinStepSnippet {

    /** The runtime's exception for a step not written yet, named as the plugin does not depend on its module. */
    static final String PENDING_EXCEPTION = "io.github.pickleflow.platform.api.PendingException";

    @Override
    public boolean isAvailable(Project project, PsiFile file, StepSnippets.Skeleton skeleton) {
        Module module = ModuleUtilCore.findModuleForFile(file.getOriginalFile());
        return module != null && JavaPsiFacade.getInstance(project).findClass(JavaPsiStepReader.STEP,
                GlobalSearchScope.moduleWithDependenciesAndLibrariesScope(module, true)) != null;
    }

    @Override
    public @Nullable String snippet(Project project, PsiFile file, StepSnippets.Skeleton skeleton) {
        Module module = ModuleUtilCore.findModuleForFile(file.getOriginalFile());
        if (module == null) {
            return null;
        }
        boolean pending = JavaPsiFacade.getInstance(project).findClass(PENDING_EXCEPTION,
                GlobalSearchScope.moduleWithDependenciesAndLibrariesScope(module, true)) != null;
        GlueSourceText.Language language = glueLanguage(module);
        return source(skeleton, methodName(skeleton.words(), language), pending, language);
    }

    /**
     * The language {@code module}'s glue is written in: the one most of its PickleFlow step classes are written in,
     * Java when they are as many or there is none.
     */
    static GlueSourceText.Language glueLanguage(Module module) {
        PsiModuleGlue glue = JavaPsiGlueContributor.moduleGlue(module.getProject(), module);
        Map<GlueSourceText.Language, Set<PsiClass>> byLanguage = new EnumMap<>(GlueSourceText.Language.class);
        for (GlueStep<PsiClass, PsiMethod> step : glue.glue().steps()) {
            PsiClass owner = step.owner();
            PsiElement written = owner.getNavigationElement() != null ? owner.getNavigationElement() : owner;
            GlueSourceText.Language language = GlueSourceText.Language.of(written.getContainingFile());
            if (language != null && module.equals(ModuleUtilCore.findModuleForPsiElement(written))
                    && JavaGlueDeclarations.isStepDefinition(step.method())) {
                byLanguage.computeIfAbsent(language, unused -> new HashSet<>()).add(owner);
            }
        }
        GlueSourceText.Language chosen = GlueSourceText.Language.JAVA;
        int most = byLanguage.getOrDefault(chosen, Set.of()).size();
        for (Map.Entry<GlueSourceText.Language, Set<PsiClass>> entry : byLanguage.entrySet()) {
            if (entry.getValue().size() > most) {
                chosen = entry.getKey();
                most = entry.getValue().size();
            }
        }
        return chosen;
    }

    /**
     * A step's words as a Java method name: camelCase, {@code step} first when it would start with a digit or have no
     * word, and {@code Step} after one Java reserves.
     */
    static String methodName(List<String> words) {
        return methodName(words, GlueSourceText.Language.JAVA);
    }

    /**
     * A step's words as a method name of {@code language}: camelCase, {@code step} first when it would start with a
     * digit or have no word, and {@code Step} after one the language reserves.
     */
    static String methodName(List<String> words, GlueSourceText.Language language) {
        StringBuilder name = new StringBuilder();
        for (String word : words) {
            if (name.isEmpty()) {
                name.append(Character.isDigit(word.charAt(0)) ? "step" + word : word);
            } else {
                name.append(Character.toUpperCase(word.charAt(0))).append(word, 1, word.length());
            }
        }
        if (name.isEmpty()) {
            return "step";
        }
        String candidate = name.toString();
        return language.isKeyword(candidate) ? candidate + "Step" : candidate;
    }

    /**
     * @param pending whether the run's {@code PendingException} can be thrown, which reports the step as pending
     * @return the step definition's source in {@code language}, whose body fails until it is written, so that no
     *         scenario passes on it
     */
    static String source(StepSnippets.Skeleton skeleton, String methodName, boolean pending,
                         GlueSourceText.Language language) {
        String annotation = switch (skeleton.kind()) {
            case GIVEN -> Given.class.getSimpleName();
            case WHEN -> When.class.getSimpleName();
            case THEN -> Then.class.getSimpleName();
            case ANY -> Step.class.getSimpleName();
        };
        boolean kotlin = language == GlueSourceText.Language.KOTLIN;
        StringBuilder source = new StringBuilder()
                .append('@').append(annotation)
                .append('(').append(language.literal(skeleton.pattern())).append(")\n")
                .append(switch (language) {
                    case JAVA -> "public void ";
                    case KOTLIN -> "fun ";
                    case GROOVY -> "void ";
                })
                .append(methodName).append('(');
        for (int i = 0; i < skeleton.parameters().size(); i++) {
            StepSnippets.Parameter parameter = skeleton.parameters().get(i);
            String type = type(parameter.kind(), kotlin);
            source.append(i > 0 ? ", " : "");
            if (kotlin) {
                source.append(parameterName(parameter)).append(": ").append(type);
            } else {
                source.append(type).append(' ').append(parameterName(parameter));
            }
        }
        String create = kotlin ? "throw " : "throw new ";
        String unwritten = pending
                ? create + GlueSourceText.simpleName(PENDING_EXCEPTION) + "()"
                : create + "UnsupportedOperationException("
                        + language.literal(PickleFlowJavaBundle.message("step.unwritten")) + ")";
        return source.append(") {\n    ").append(unwritten)
                .append(language == GlueSourceText.Language.JAVA ? ";" : "").append("\n}\n").toString();
    }

    /** A parameter's name: the table and doc string as their types read. */
    private static String parameterName(StepSnippets.Parameter parameter) {
        return switch (parameter.kind()) {
            case DATA_TABLE -> "dataTable";
            case DOC_STRING -> "docString";
            default -> parameter.name();
        };
    }

    /** A parameter's type, by its simple name: Kotlin's own numbers, Java's elsewhere. */
    private static String type(StepSnippets.ParameterKind kind, boolean kotlin) {
        return switch (kind) {
            case INT -> kotlin ? "Int" : "int";
            case DECIMAL -> kotlin ? "Double" : "double";
            case STRING -> "String";
            case DATA_TABLE -> DataTable.class.getSimpleName();
            case DOC_STRING -> DocString.class.getSimpleName();
        };
    }
}
