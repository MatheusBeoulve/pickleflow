package io.pickleflow.editor.intellij.java;

import com.intellij.icons.AllIcons;
import com.intellij.openapi.application.ReadAction;
import com.intellij.openapi.command.WriteCommandAction;
import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.fileEditor.OpenFileDescriptor;
import com.intellij.openapi.progress.ProgressManager;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.roots.PackageIndex;
import com.intellij.openapi.ui.popup.JBPopupFactory;
import com.intellij.openapi.util.text.StringUtil;
import com.intellij.psi.JavaDirectoryService;
import com.intellij.psi.JavaPsiFacade;
import com.intellij.psi.PsiClass;
import com.intellij.psi.PsiCodeBlock;
import com.intellij.psi.PsiDirectory;
import com.intellij.psi.PsiFile;
import com.intellij.psi.PsiJavaFile;
import com.intellij.psi.PsiMethod;
import com.intellij.psi.codeStyle.JavaCodeStyleManager;
import com.intellij.ui.ColoredListCellRenderer;
import com.intellij.ui.SimpleTextAttributes;
import io.pickleflow.editor.intellij.gherkin.api.GherkinStepCreator;
import io.pickleflow.gherkin.model.DataTable;
import io.pickleflow.gherkin.model.DocString;
import io.pickleflow.gherkin.syntax.StepSnippets;
import io.pickleflow.glue.annotation.api.Given;
import io.pickleflow.glue.annotation.api.Step;
import io.pickleflow.glue.annotation.api.Then;
import io.pickleflow.glue.annotation.api.When;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import javax.lang.model.SourceVersion;
import javax.swing.JList;
import java.util.List;

/**
 * Creates a Java step definition for a step no definition matches: a method annotated for the step's keyword
 * ({@code @Given}, {@code @When}, {@code @Then}, or {@code @Step} for {@code *}), with a parameter per value, added to
 * a {@linkplain JavaStepTargets target} the user picks when there is more than one, and then opened.
 */
public final class JavaStepCreator implements GherkinStepCreator {

    /** The runtime's exception for a step not written yet, named as the plugin does not depend on its module. */
    static final String PENDING_EXCEPTION = "io.pickleflow.platform.api.PendingException";

    @Override
    public boolean isAvailable(@NotNull Project project, @NotNull PsiFile file,
                               @NotNull StepSnippets.Skeleton skeleton) {
        return JavaStepTargets.anyFor(file);
    }

    @Override
    public void createStep(@NotNull Project project,
                           @NotNull PsiFile file,
                           @NotNull Editor editor,
                           @NotNull StepSnippets.Skeleton skeleton) {
        List<JavaStepTarget> targets = ProgressManager.getInstance().runProcessWithProgressSynchronously(
                () -> ReadAction.compute(() -> JavaStepTargets.of(file)),
                PickleFlowJavaBundle.message("step.create.searching"), true, project);
        if (targets.isEmpty()) {
            return;
        }
        if (targets.size() == 1) {
            createAndOpen(project, skeleton, targets.get(0));
            return;
        }
        JBPopupFactory.getInstance().createPopupChooserBuilder(targets)
                .setTitle(PickleFlowJavaBundle.message("step.create.chooser.title"))
                .setRenderer(new TargetRenderer())
                .setItemChosenCallback(target -> createAndOpen(project, skeleton, target))
                .createPopup()
                .showInBestPositionFor(editor);
    }

    private static void createAndOpen(Project project, StepSnippets.Skeleton skeleton, JavaStepTarget target) {
        PsiMethod created = createStepMethod(project, skeleton, target);
        PsiCodeBlock body = created != null ? created.getBody() : null;
        PsiFile file = created != null ? created.getContainingFile() : null;
        if (body != null && file != null && file.getVirtualFile() != null) {
            // in the body, where the step's implementation is written
            int offset = body.getLBrace() != null ? body.getLBrace().getTextRange().getEndOffset() : body.getTextOffset();
            new OpenFileDescriptor(project, file.getVirtualFile(), offset).navigate(true);
        }
    }

    /**
     * Adds the step definition to {@code target}, creating the class and its package's directories if needed, as one
     * undoable command.
     *
     * @return the added method, or {@code null} if no class could be had at {@code target}
     */
    static @Nullable PsiMethod createStepMethod(@NotNull Project project,
                                                @NotNull StepSnippets.Skeleton skeleton,
                                                @NotNull JavaStepTarget target) {
        return WriteCommandAction.writeCommandAction(project)
                .withName(PickleFlowJavaBundle.message("step.create.command"))
                .compute(() -> {
                    PsiClass glue = switch (target) {
                        case JavaStepTarget.ExistingClass existing -> existing.psiClass();
                        case JavaStepTarget.NewClass created -> findOrCreate(project, created);
                    };
                    if (glue == null) {
                        return null;
                    }
                    String methodName = uniqueMethodName(glue, methodName(skeleton.words()));
                    boolean pending = JavaPsiFacade.getInstance(project)
                            .findClass(PENDING_EXCEPTION, glue.getResolveScope()) != null;
                    PsiMethod method = JavaPsiFacade.getElementFactory(project)
                            .createMethodFromText(methodSource(skeleton, methodName, pending), glue);
                    PsiMethod added = (PsiMethod) glue.add(method);
                    return (PsiMethod) JavaCodeStyleManager.getInstance(project).shortenClassReferences(added);
                });
    }

    /** The class at {@code target}: the one its file already declares, or a new one. */
    private static @Nullable PsiClass findOrCreate(Project project, JavaStepTarget.NewClass target) {
        PsiDirectory directory = target.sourceRoot();
        String prefix = PackageIndex.getInstance(project).getPackageNameByDirectory(directory.getVirtualFile());
        String relative = prefix == null || prefix.isEmpty()
                ? target.packageName()
                : StringUtil.trimStart(StringUtil.trimStart(target.packageName(), prefix), ".");
        for (String segment : StringUtil.split(relative, ".")) {
            PsiDirectory child = directory.findSubdirectory(segment);
            directory = child != null ? child : directory.createSubdirectory(segment);
        }
        if (directory.findFile(target.className() + ".java") instanceof PsiJavaFile existing) {
            for (PsiClass declared : existing.getClasses()) {
                if (target.className().equals(declared.getName())) {
                    return declared;
                }
            }
            return null;
        }
        return JavaDirectoryService.getInstance().createClass(directory, target.className());
    }

    /**
     * A step's words as a Java method name: camelCase, {@code step} first when it would start with a digit or have no
     * word, and {@code Step} after one Java reserves.
     */
    static String methodName(List<String> words) {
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
        return SourceVersion.isKeyword(candidate) ? candidate + "Step" : candidate;
    }

    /** A parameter's name as Java code names it: the table and doc string as their types read. */
    private static String parameterName(StepSnippets.Parameter parameter) {
        return switch (parameter.kind()) {
            case DATA_TABLE -> "dataTable";
            case DOC_STRING -> "docString";
            default -> parameter.name();
        };
    }

    private static String uniqueMethodName(PsiClass target, String base) {
        String candidate = base;
        int suffix = 2;
        while (target.findMethodsByName(candidate, false).length > 0) {
            candidate = base + suffix++;
        }
        return candidate;
    }

    /**
     * @param pending whether the run's {@code PendingException} can be thrown, which reports the step as pending
     * @return the step definition's source, whose body fails until it is written, so that no scenario passes on it
     */
    private static String methodSource(StepSnippets.Skeleton skeleton, String methodName, boolean pending) {
        String annotation = switch (skeleton.kind()) {
            case GIVEN -> Given.class.getName();
            case WHEN -> When.class.getName();
            case THEN -> Then.class.getName();
            case ANY -> Step.class.getName();
        };
        StringBuilder source = new StringBuilder()
                .append('@').append(annotation)
                .append("(\"").append(StringUtil.escapeStringCharacters(skeleton.pattern())).append("\")\n")
                .append("public void ").append(methodName).append('(');
        for (int i = 0; i < skeleton.parameters().size(); i++) {
            StepSnippets.Parameter parameter = skeleton.parameters().get(i);
            source.append(i > 0 ? ", " : "").append(javaType(parameter.kind())).append(' ')
                    .append(parameterName(parameter));
        }
        String unwritten = pending
                ? "throw new " + PENDING_EXCEPTION + "();"
                : "throw new UnsupportedOperationException(\"" + StringUtil.escapeStringCharacters(
                        PickleFlowJavaBundle.message("step.create.unwritten")) + "\");";
        return source.append(") {\n    ").append(unwritten).append("\n}").toString();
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

    /** A target as {@code CartSteps  com.acme}, or {@code New class CartSteps  com.acme}. */
    @SuppressWarnings("serial") // a Swing renderer, never serialized
    private static final class TargetRenderer extends ColoredListCellRenderer<JavaStepTarget> {

        @Override
        protected void customizeCellRenderer(@NotNull JList<? extends JavaStepTarget> list, JavaStepTarget target,
                                             int index, boolean selected, boolean hasFocus) {
            if (target instanceof JavaStepTarget.NewClass) {
                setIcon(AllIcons.General.Add);
                append(PickleFlowJavaBundle.message("step.create.new.class", target.className()));
            } else {
                setIcon(AllIcons.Nodes.Class);
                append(target.className());
            }
            append("  " + (target.packageName().isEmpty()
                            ? PickleFlowJavaBundle.message("step.create.default.package")
                            : target.packageName()),
                    SimpleTextAttributes.GRAYED_ATTRIBUTES);
        }
    }
}
