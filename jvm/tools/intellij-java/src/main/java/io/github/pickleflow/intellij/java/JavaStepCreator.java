package io.github.pickleflow.intellij.java;

import com.intellij.icons.AllIcons;
import com.intellij.openapi.editor.Document;
import com.intellij.openapi.editor.RangeMarker;
import com.intellij.openapi.fileTypes.FileTypeManager;
import com.intellij.openapi.util.TextRange;
import com.intellij.psi.PsiClassOwner;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFileFactory;
import com.intellij.psi.SmartPointerManager;
import com.intellij.psi.SmartPsiElementPointer;
import com.intellij.psi.codeStyle.CodeStyleManager;
import org.jetbrains.uast.UClass;
import org.jetbrains.uast.UMethod;
import org.jetbrains.uast.UastContextKt;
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
import io.github.pickleflow.gherkin.model.DataTable;
import io.github.pickleflow.gherkin.model.DocString;
import io.github.pickleflow.gherkin.syntax.StepSnippets;
import io.github.pickleflow.glue.annotation.api.Given;
import io.github.pickleflow.glue.annotation.api.Step;
import io.github.pickleflow.glue.annotation.api.Then;
import io.github.pickleflow.glue.annotation.api.When;
import io.github.pickleflow.intellij.gherkin.api.GherkinStepCreator;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import javax.swing.JList;

/**
 * Creates a step definition for a step no definition matches, in Java, Kotlin or Groovy, as the target class is
 * written (a new class in the language the module's glue is written in): a method annotated for the step's keyword
 * ({@code @Given}, {@code @When}, {@code @Then}, or {@code @Step} for {@code *}), with a parameter per value, added to
 * a {@linkplain JavaStepTargets target} the user picks when there is more than one, and then opened.
 */
public final class JavaStepCreator implements GherkinStepCreator {

    /** The runtime's exception for a step not written yet, named as the plugin does not depend on its module. */
    static final String PENDING_EXCEPTION = "io.github.pickleflow.platform.api.PendingException";

    @Override
    public boolean isAvailable(Project project, PsiFile file,
                               StepSnippets.Skeleton skeleton) {
        return JavaStepTargets.anyFor(file);
    }

    @Override
    public void createStep(Project project,
                           PsiFile file,
                           Editor editor,
                           StepSnippets.Skeleton skeleton) {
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
        if (created == null) {
            return;
        }
        PsiFile file = created.getNavigationElement().getContainingFile();
        if (file != null && file.getVirtualFile() != null) {
            // in the body, where the step's implementation is written
            new OpenFileDescriptor(project, file.getVirtualFile(), bodyOffset(created)).navigate(true);
        }
    }

    /** @return the offset just inside the body of {@code method}, in Java, Kotlin or Groovy */
    static int bodyOffset(PsiMethod method) {
        PsiCodeBlock body = method.getBody();
        if (body != null && body.getLBrace() != null && method.getContainingFile() instanceof PsiJavaFile) {
            return body.getLBrace().getTextRange().getEndOffset();
        }
        PsiElement written = method.getNavigationElement() != null ? method.getNavigationElement() : method;
        String text = written.getText();
        int name = text.indexOf(method.getName() + "(");
        int parametersEnd = name < 0 ? -1 : text.indexOf(')', name);
        int brace = parametersEnd < 0 ? -1 : text.indexOf('{', parametersEnd);
        return written.getTextRange().getStartOffset() + (brace < 0 ? 0 : brace + 1);
    }

    /**
     * Adds the step definition to {@code target}, creating the class and its package's directories if needed, as one
     * undoable command.
     *
     * @return the added method, or {@code null} if no class could be had at {@code target}
     */
    static @Nullable PsiMethod createStepMethod(Project project,
                                                StepSnippets.Skeleton skeleton,
                                                JavaStepTarget target) {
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
                    GlueSourceText.Language language = JavaStepTargets.language(glue);
                    if (language != null && language != GlueSourceText.Language.JAVA) {
                        return addStepMethod(project, skeleton, glue, language);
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

    /**
     * Adds the step definition to a Kotlin or Groovy class, on its text, as this plugin depends on neither language's
     * plugin: the method written in the class's language, before the class's closing brace (or in a body it gets),
     * then the imports it needs, then the method reformatted as the language's code style says.
     *
     * @return the added method, as a {@code PsiMethod} (Kotlin's light method), or {@code null} if it cannot be read back
     */
    private static @Nullable PsiMethod addStepMethod(Project project, StepSnippets.Skeleton skeleton, PsiClass glue,
                                                     GlueSourceText.Language language) {
        PsiElement written = glue.getNavigationElement() != null ? glue.getNavigationElement() : glue;
        PsiFile file = written.getContainingFile();
        Document document = file != null ? GlueSourceText.editableDocument(file) : null;
        if (document == null) {
            return null;
        }
        String methodName = uniqueMethodName(glue, methodName(skeleton.words(), language));
        boolean pending = JavaPsiFacade.getInstance(project)
                .findClass(PENDING_EXCEPTION, written.getResolveScope()) != null;
        List<String> imports = new ArrayList<>();
        String method = methodSource(skeleton, methodName, pending, language, imports);
        SmartPsiElementPointer<PsiElement> classPointer = SmartPointerManager.createPointer(written);

        TextRange classRange = written.getTextRange();
        boolean hasBody = document.getText(classRange).stripTrailing().endsWith("}");
        int at = hasBody ? classRange.getStartOffset() + document.getText(classRange).lastIndexOf('}')
                : classRange.getEndOffset();
        String inserted = hasBody ? "\n" + method + "\n" : " {\n" + method + "\n}";
        document.insertString(at, inserted);
        RangeMarker added = document.createRangeMarker(at, at + inserted.length());
        GlueSourceText.addImports(document, JavaStepTargets.packageName(glue), imports);
        GlueSourceText.commit(file);
        CodeStyleManager.getInstance(project).reformatText(file, added.getStartOffset(), added.getEndOffset());
        GlueSourceText.commit(file);
        added.dispose();

        UClass type = UastContextKt.toUElement(classPointer.getElement(), UClass.class);
        if (type == null) {
            return null;
        }
        for (UMethod declared : type.getMethods()) {
            if (declared.getName().equals(methodName)) {
                return declared.getJavaPsi();
            }
        }
        return null;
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
        String fileName = target.className() + "." + target.language().extension();
        if (directory.findFile(fileName) instanceof PsiClassOwner existing) {
            for (PsiClass declared : existing.getClasses()) {
                if (target.className().equals(declared.getName())) {
                    return declared;
                }
            }
            return null;
        }
        if (target.language() == GlueSourceText.Language.JAVA) {
            return JavaDirectoryService.getInstance().createClass(directory, target.className());
        }
        // Kotlin and Groovy declare a class alike
        String text = (target.packageName().isEmpty() ? "" : "package " + target.packageName() + "\n\n")
                + "class " + target.className() + " {\n}\n";
        PsiFile created = PsiFileFactory.getInstance(project).createFileFromText(fileName,
                FileTypeManager.getInstance().getFileTypeByExtension(target.language().extension()), text);
        if (!(directory.add(created) instanceof PsiClassOwner added)) {
            return null;
        }
        for (PsiClass declared : added.getClasses()) {
            if (target.className().equals(declared.getName())) {
                return declared;
            }
        }
        return null;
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

    /**
     * @param imports where the classes the source names by their simple names are added, to be imported
     * @return the step definition's source in Kotlin or Groovy, as the Java one: failing until it is written
     */
    private static String methodSource(StepSnippets.Skeleton skeleton, String methodName, boolean pending,
                                       GlueSourceText.Language language, List<String> imports) {
        String annotation = switch (skeleton.kind()) {
            case GIVEN -> Given.class.getName();
            case WHEN -> When.class.getName();
            case THEN -> Then.class.getName();
            case ANY -> Step.class.getName();
        };
        imports.add(annotation);
        boolean kotlin = language == GlueSourceText.Language.KOTLIN;
        StringBuilder source = new StringBuilder()
                .append('@').append(GlueSourceText.simpleName(annotation))
                .append('(').append(language.literal(skeleton.pattern())).append(")\n")
                .append(kotlin ? "fun " : "void ").append(methodName).append('(');
        for (int i = 0; i < skeleton.parameters().size(); i++) {
            StepSnippets.Parameter parameter = skeleton.parameters().get(i);
            String type = type(parameter.kind(), language);
            if (type.indexOf('.') >= 0) {
                imports.add(type);
                type = GlueSourceText.simpleName(type);
            }
            source.append(i > 0 ? ", " : "");
            if (kotlin) {
                source.append(parameterName(parameter)).append(": ").append(type);
            } else {
                source.append(type).append(' ').append(parameterName(parameter));
            }
        }
        String create = kotlin ? "" : "new ";
        String unwritten;
        if (pending) {
            imports.add(PENDING_EXCEPTION);
            unwritten = "throw " + create + GlueSourceText.simpleName(PENDING_EXCEPTION) + "()";
        } else {
            unwritten = "throw " + create + "UnsupportedOperationException("
                    + language.literal(PickleFlowJavaBundle.message("step.create.unwritten")) + ")";
        }
        return source.append(") {\n").append(unwritten).append("\n}").toString();
    }

    /** A parameter's type in Kotlin or Groovy, qualified when it is to be imported. */
    private static String type(StepSnippets.ParameterKind kind, GlueSourceText.Language language) {
        boolean kotlin = language == GlueSourceText.Language.KOTLIN;
        return switch (kind) {
            case INT -> kotlin ? "Int" : "int";
            case DECIMAL -> kotlin ? "Double" : "double";
            case STRING -> "String";
            case DATA_TABLE -> DataTable.class.getName();
            case DOC_STRING -> DocString.class.getName();
        };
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
        protected void customizeCellRenderer(JList<? extends JavaStepTarget> list, JavaStepTarget target,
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
