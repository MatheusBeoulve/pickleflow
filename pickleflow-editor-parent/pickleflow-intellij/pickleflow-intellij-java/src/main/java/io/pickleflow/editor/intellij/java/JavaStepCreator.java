package io.pickleflow.editor.intellij.java;

import com.intellij.lang.java.JavaLanguage;
import com.intellij.openapi.command.WriteCommandAction;
import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.fileEditor.OpenFileDescriptor;
import com.intellij.openapi.module.Module;
import com.intellij.openapi.module.ModuleUtilCore;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.text.StringUtil;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.psi.JavaDirectoryService;
import com.intellij.psi.JavaPsiFacade;
import com.intellij.psi.JVMElementFactories;
import com.intellij.psi.JVMElementFactory;
import com.intellij.psi.PsiClass;
import com.intellij.psi.PsiDirectory;
import com.intellij.psi.PsiFile;
import com.intellij.psi.PsiMethod;
import com.intellij.psi.codeStyle.JavaCodeStyleManager;
import com.intellij.psi.search.GlobalSearchScope;
import com.intellij.psi.search.searches.AnnotatedElementsSearch;
import io.pickleflow.editor.intellij.gherkin.api.GherkinStepCreator;
import io.pickleflow.gherkin.model.DataTable;
import io.pickleflow.gherkin.model.DocString;
import io.pickleflow.gherkin.model.step.StepType;
import io.pickleflow.gherkin.syntax.StepSnippets;
import io.pickleflow.glue.annotation.api.Given;
import io.pickleflow.glue.annotation.api.Step;
import io.pickleflow.glue.annotation.api.Then;
import io.pickleflow.glue.annotation.api.When;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.HashSet;
import java.util.Set;

/**
 * Generates Java step-definition methods annotated with {@code @Given}, {@code @When}, or {@code @Then} from a
 * {@link StepSnippets.Skeleton}.
 */
public final class JavaStepCreator implements GherkinStepCreator {

    @Override
    public boolean isAvailable(@NotNull Project project, @NotNull PsiFile file,
                               @NotNull StepSnippets.Skeleton skeleton) {
        return findTargetClass(project, file) != null || file.getOriginalFile().getContainingDirectory() != null;
    }

    @Override
    public void createStep(@NotNull Project project,
                           @NotNull PsiFile file,
                           @NotNull Editor editor,
                           @NotNull StepSnippets.Skeleton skeleton) {
        PsiMethod created = createStepMethod(project, file, skeleton);
        if (created != null && created.getContainingFile() != null) {
            VirtualFile vf = created.getContainingFile().getVirtualFile();
            if (vf != null) {
                new OpenFileDescriptor(project, vf, created.getTextRange().getStartOffset()).navigate(true);
            }
        }
    }

    /**
     * Inserts the generated step method inside a write command action and returns it (also convenient for tests).
     */
    public static @Nullable PsiMethod createStepMethod(@NotNull Project project,
                                                       @NotNull PsiFile featureFile,
                                                       @NotNull StepSnippets.Skeleton skeleton) {
        PsiClass existing = findTargetClass(project, featureFile);
        return WriteCommandAction.writeCommandAction(project).withName("Create Step Definition").compute(() -> {
            PsiClass target = existing != null ? existing : createGlueClass(project, featureFile);
            if (target == null) {
                return null;
            }
            JVMElementFactory factory = JVMElementFactories.getFactory(JavaLanguage.INSTANCE, project);
            if (factory == null) {
                return null;
            }
            String methodName = uniqueMethodName(target, skeleton.methodName());
            String methodSource = buildMethodSource(skeleton, methodName);
            PsiMethod method = factory.createMethodFromText(methodSource, target);
            PsiMethod added = (PsiMethod) target.add(method);
            return (PsiMethod) JavaCodeStyleManager.getInstance(project).shortenClassReferences(added);
        });
    }

    private static @Nullable PsiClass findTargetClass(Project project, PsiFile featureFile) {
        PsiFile original = featureFile.getOriginalFile();
        Module module = ModuleUtilCore.findModuleForFile(original);
        GlobalSearchScope scope = module != null
                ? GlobalSearchScope.moduleScope(module)
                : GlobalSearchScope.projectScope(project);
        JavaPsiFacade facade = JavaPsiFacade.getInstance(project);
        PsiClass stepAnn = facade.findClass(Step.class.getName(),
                GlobalSearchScope.allScope(project));
        if (stepAnn == null) {
            return null;
        }
        Set<PsiClass> carriers = new HashSet<>();
        carriers.add(stepAnn);
        for (PsiClass candidate : AnnotatedElementsSearch.searchPsiClasses(stepAnn, GlobalSearchScope.allScope(project))
                .findAll()) {
            if (candidate.isAnnotationType()) {
                carriers.add(candidate);
            }
        }
        PsiDirectory featureDir = original.getContainingDirectory();
        PsiClass fallback = null;
        for (PsiClass carrier : carriers) {
            for (PsiMethod method : AnnotatedElementsSearch.searchPsiMethods(carrier, scope).findAll()) {
                PsiClass owner = method.getContainingClass();
                if (owner != null && owner.getContainingFile() != null && owner.getContainingFile().isWritable()) {
                    if (featureDir != null && featureDir.equals(owner.getContainingFile().getContainingDirectory())) {
                        return owner;
                    }
                    if (fallback == null) {
                        fallback = owner;
                    }
                }
            }
        }
        return fallback;
    }

    private static @Nullable PsiClass createGlueClass(Project project, PsiFile featureFile) {
        PsiDirectory dir = featureFile.getOriginalFile().getContainingDirectory();
        if (dir == null) {
            return null;
        }
        String baseName = featureFile.getName();
        int dot = baseName.indexOf('.');
        String stem = dot > 0 ? baseName.substring(0, dot) : baseName;
        String className = toPascalCase(stem) + "Steps";
        PsiClass existing = dir.findFile(className + ".java") != null ? null
                : JavaDirectoryService.getInstance().createClass(dir, className);
        return existing;
    }

    private static String toPascalCase(String stem) {
        StringBuilder out = new StringBuilder();
        boolean upper = true;
        for (int i = 0; i < stem.length(); i++) {
            char c = stem.charAt(i);
            if (Character.isLetterOrDigit(c)) {
                out.append(upper ? Character.toUpperCase(c) : c);
                upper = false;
            } else {
                upper = true;
            }
        }
        return out.isEmpty() ? "Feature" : out.toString();
    }

    private static String uniqueMethodName(PsiClass target, String base) {
        String candidate = base;
        int suffix = 2;
        while (target.findMethodsByName(candidate, false).length > 0) {
            candidate = base + suffix++;
        }
        return candidate;
    }

    private static String buildMethodSource(StepSnippets.Skeleton skeleton, String methodName) {
        String annotationFqn = switch (skeleton.kind()) {
            case WHEN -> When.class.getName();
            case THEN -> Then.class.getName();
            case GIVEN, ANY -> Given.class.getName();
        };
        StringBuilder out = new StringBuilder();
        out.append('@').append(annotationFqn)
                .append("(\"")
                .append(StringUtil.escapeStringCharacters(skeleton.pattern()))
                .append("\")\npublic void ")
                .append(methodName)
                .append('(');
        for (int i = 0; i < skeleton.parameters().size(); i++) {
            if (i > 0) {
                out.append(", ");
            }
            StepSnippets.Parameter param = skeleton.parameters().get(i);
            out.append(javaType(param.kind())).append(' ').append(param.name());
        }
        out.append(") {\n    // TODO: implement step\n}");
        return out.toString();
    }

    private static String javaType(StepSnippets.ParameterKind kind) {
        return switch (kind) {
            case INT -> "int";
            case DECIMAL -> "double";
            case STRING -> "String";
            case DATA_TABLE -> DataTable.class.getName();
            case DOC_STRING -> DocString.class.getName();
        };
    }
}
