package io.pickleflow.editor.intellij.java;

import com.intellij.codeInsight.intention.IntentionAction;
import com.intellij.lang.annotation.AnnotationBuilder;
import com.intellij.lang.annotation.AnnotationHolder;
import com.intellij.lang.annotation.Annotator;
import com.intellij.lang.annotation.HighlightSeverity;
import com.intellij.openapi.module.Module;
import com.intellij.openapi.module.ModuleManager;
import com.intellij.openapi.module.ModuleUtilCore;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.roots.ProjectRootManager;
import com.intellij.openapi.util.TextRange;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.openapi.vfs.VirtualFileManager;
import com.intellij.psi.JavaPsiFacade;
import com.intellij.psi.PsiAnnotation;
import com.intellij.psi.PsiAnonymousClass;
import com.intellij.psi.PsiClass;
import com.intellij.psi.PsiClassOwner;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import com.intellij.psi.PsiLiteralExpression;
import com.intellij.psi.PsiManager;
import com.intellij.psi.PsiMethod;
import com.intellij.psi.PsiModifierList;
import com.intellij.psi.PsiModifierListOwner;
import com.intellij.psi.PsiNameValuePair;
import com.intellij.psi.PsiPackageStatement;
import com.intellij.psi.PsiParameter;
import com.intellij.psi.PsiTypeElement;
import com.intellij.psi.PsiTypeParameter;
import com.intellij.psi.search.GlobalSearchScope;
import com.intellij.psi.util.CachedValueProvider;
import com.intellij.psi.util.CachedValuesManager;
import com.intellij.psi.util.PsiTreeUtil;
import io.pickleflow.editor.intellij.gherkin.api.GherkinFeatureUsages;
import io.pickleflow.gherkin.syntax.StepExpressionAnalysis;
import io.pickleflow.glue.annotation.api.Glue;
import io.pickleflow.glue.annotation.api.Where;
import io.pickleflow.glue.model.api.GlueProblem;
import io.pickleflow.glue.model.api.GlueStep;
import io.pickleflow.glue.model.api.JvmProblem;
import io.pickleflow.glue.rules.GlueReader;
import io.pickleflow.interchange.diagnostic.DiagnosticReport;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Shows in Java sources what the shared glue rules ({@link GlueReader}) find wrong with glue, as the build reports
 * it: on the class or method it is about, at the pattern, parameter, attribute or placeholder at fault when the rules
 * say which. A step refused for converters its reach does not cover shows each of them where it is used: on its
 * placeholder, or on the trailing table or DocString parameter, with the edit widening it.
 *
 * <p>It also warns of {@code @Glue(visibility = PACKAGE)} in a package where its build module has no feature, which
 * the glue therefore reaches none of: an editor's advice, which the build, reading no features with the glue, does
 * not give.</p>
 */
public final class JavaGlueProblemAnnotator implements Annotator {

    private static final String GLUE = Glue.class.getName();
    private static final String WHERE = Where.class.getName();

    @Override
    public void annotate(PsiElement element, AnnotationHolder holder) {
        if (element instanceof PsiMethod method) {
            annotateMethod(method, holder);
        } else if (element instanceof PsiClass type && !(type instanceof PsiAnonymousClass)
                && !(type instanceof PsiTypeParameter)) {
            annotateClass(type, holder);
        } else if (element instanceof PsiAnnotation annotation && GLUE.equals(annotation.getQualifiedName())) {
            annotateGlue(annotation, holder);
        }
    }

    private static void annotateMethod(PsiMethod method, AnnotationHolder holder) {
        if (method.getModifierList().getAnnotations().length == 0) {
            return; // no glue: nothing to read the module's glue for
        }
        PsiModuleGlue glue = moduleGlue(method);
        String label = JavaGlueMethods.label(method);
        List<GlueStep<PsiClass, PsiMethod>> broken = glue.brokenSteps(method);
        Set<String> shown = new HashSet<>();
        for (GlueProblem<PsiClass, PsiMethod> problem : glue.problems(method)) {
            String parameter = problem.arguments().get(GlueReader.PARAMETER);
            if (problem.problem() == JvmProblem.STEP_PARAMETER_UNCONVERTIBLE && parameter == null
                    && !broken.isEmpty()) {
                continue; // a refused step: each converter it cannot use is shown where it is used, below
            }
            String query = problem.arguments().get(GlueReader.QUERY);
            if (query != null && whereLiteral(method, query) != null) {
                continue; // the query's own literal shows why it cannot be read, where it cannot
            }
            List<PsiElement> at = new ArrayList<>();
            String pattern = problem.arguments().get(GlueReader.PATTERN);
            if (pattern != null) {
                at.addAll(patternLiterals(method, pattern));
            }
            if (parameter != null) {
                PsiElement type = parameterType(method, parameter);
                if (type != null) {
                    at.add(type);
                }
            }
            String attribute = problem.arguments().get(GlueReader.ATTRIBUTE);
            if (attribute != null) {
                PsiElement value = attributeValue(method, attribute);
                if (value != null) {
                    at.add(value);
                }
            }
            if (at.isEmpty()) {
                at.add(nameOf(method));
            }
            for (PsiElement target : at) {
                show(holder, problem, label, target.getTextRange(), shown);
            }
        }
        for (GlueStep<PsiClass, PsiMethod> step : broken) {
            for (PsiModuleGlue.OutOfCover outOfCover : glue.outOfCover(step)) {
                String placeholder = outOfCover.placeholder();
                if (placeholder == null) {
                    PsiElement type = lastParameterType(method);
                    showOutOfCover(holder, label + ": " + outOfCover.reason(),
                            (type != null ? type : nameOf(method)).getTextRange(), outOfCover.fix(), shown);
                    continue;
                }
                for (TextRange range : placeholderRanges(method, placeholder)) {
                    showOutOfCover(holder, outOfCover.reason(), range, outOfCover.fix(), shown);
                }
            }
        }
    }

    private static void annotateClass(PsiClass type, AnnotationHolder holder) {
        if (type.getModifierList() == null || type.getModifierList().getAnnotations().length == 0) {
            return;
        }
        String label = type.getName() != null ? type.getName() : "";
        Set<String> shown = new HashSet<>();
        for (GlueProblem<PsiClass, PsiMethod> problem : moduleGlue(type).problems(type)) {
            String query = problem.arguments().get(GlueReader.QUERY);
            if (query != null && whereLiteral(type, query) != null) {
                continue;
            }
            show(holder, problem, label, nameOf(type).getTextRange(), shown);
        }
    }

    private static PsiModuleGlue moduleGlue(PsiElement element) {
        return JavaPsiGlueContributor.moduleGlue(element.getProject(),
                ModuleUtilCore.findModuleForPsiElement(element));
    }

    private static void show(AnnotationHolder holder, GlueProblem<PsiClass, PsiMethod> problem, String label,
                             TextRange range, Set<String> shown) {
        String message = label.isEmpty() ? problem.message() : label + ": " + problem.message();
        if (!shown.add(range + message)) {
            return;
        }
        HighlightSeverity severity = problem.problem().severity() == DiagnosticReport.Severity.WARNING
                ? HighlightSeverity.WARNING
                : HighlightSeverity.ERROR;
        holder.newAnnotation(severity, message).range(range).create();
    }

    private static void showOutOfCover(AnnotationHolder holder, String message, TextRange range,
                                       @Nullable IntentionAction fix, Set<String> shown) {
        if (!shown.add(range + message)) {
            return;
        }
        AnnotationBuilder builder = holder.newAnnotation(HighlightSeverity.ERROR, message).range(range);
        if (fix != null) {
            builder = builder.withFix(fix);
        }
        builder.create();
    }

    /** The step pattern literals of a method whose pattern, stripped as the rules strip it, is {@code pattern}. */
    private static List<PsiLiteralExpression> patternLiterals(PsiMethod method, String pattern) {
        List<PsiLiteralExpression> found = new ArrayList<>();
        for (PsiLiteralExpression literal : literals(method)) {
            String text = JavaAnnotationStrings.stepPatternText(literal);
            if (text != null && text.strip().equals(pattern)) {
                found.add(literal);
            }
        }
        return found;
    }

    /** Where in a method's step patterns {@code placeholder} is written. */
    private static List<TextRange> placeholderRanges(PsiMethod method, String placeholder) {
        List<TextRange> ranges = new ArrayList<>();
        for (PsiLiteralExpression literal : literals(method)) {
            JavaAnnotationStrings.StepPatternTarget target = JavaAnnotationStrings.resolveStepPattern(literal);
            if (target == null) {
                continue;
            }
            for (StepExpressionAnalysis.Highlight highlight : StepExpressionAnalysis.highlights(target.pattern(),
                    target.patternKind(), target.readWith())) {
                if (!target.pattern().substring(highlight.offset(), highlight.end()).equals(placeholder)) {
                    continue;
                }
                TextRange inLiteral = JavaAnnotationStrings.mapRangeInLiteral(literal.getText(), highlight.offset(),
                        highlight.end());
                ranges.add(inLiteral != null
                        ? inLiteral.shiftRight(literal.getTextRange().getStartOffset())
                        : literal.getTextRange());
            }
        }
        return ranges;
    }

    /** The string literals in the annotations written on {@code owner} itself. */
    private static List<PsiLiteralExpression> literals(PsiModifierListOwner owner) {
        List<PsiLiteralExpression> found = new ArrayList<>();
        PsiModifierList modifiers = owner.getModifierList();
        if (modifiers != null) {
            for (PsiAnnotation annotation : modifiers.getAnnotations()) {
                found.addAll(PsiTreeUtil.findChildrenOfType(annotation, PsiLiteralExpression.class));
            }
        }
        return found;
    }

    /** The literal of a {@code @Where} written on {@code owner} itself whose query is {@code query}. */
    private static @Nullable PsiLiteralExpression whereLiteral(PsiModifierListOwner owner, String query) {
        for (PsiLiteralExpression literal : literals(owner)) {
            PsiAnnotation annotation = PsiTreeUtil.getParentOfType(literal, PsiAnnotation.class);
            if (annotation != null && WHERE.equals(annotation.getQualifiedName())
                    && query.equals(literal.getValue())) {
                return literal;
            }
        }
        return null;
    }

    private static @Nullable PsiElement parameterType(PsiMethod method, String name) {
        for (PsiParameter parameter : method.getParameterList().getParameters()) {
            if (name.equals(parameter.getName())) {
                PsiTypeElement type = parameter.getTypeElement();
                return type != null ? type : parameter;
            }
        }
        return null;
    }

    private static @Nullable PsiElement lastParameterType(PsiMethod method) {
        PsiParameter[] parameters = method.getParameterList().getParameters();
        if (parameters.length == 0) {
            return null;
        }
        PsiParameter last = parameters[parameters.length - 1];
        PsiTypeElement type = last.getTypeElement();
        return type != null ? type : last;
    }

    /** The value of the attribute {@code name} in an annotation written on {@code method}. */
    private static @Nullable PsiElement attributeValue(PsiMethod method, String name) {
        for (PsiAnnotation annotation : method.getModifierList().getAnnotations()) {
            for (PsiNameValuePair pair : annotation.getParameterList().getAttributes()) {
                if (name.equals(pair.getName()) && pair.getValue() != null) {
                    return pair.getValue();
                }
            }
        }
        return null;
    }

    private static PsiElement nameOf(PsiMethod method) {
        PsiElement name = method.getNameIdentifier();
        return name != null ? name : method;
    }

    private static PsiElement nameOf(PsiClass type) {
        PsiElement name = type.getNameIdentifier();
        return name != null ? name : type;
    }

    /** Warns of {@code @Glue(visibility = PACKAGE)} in a package where no feature of its build module is. */
    private static void annotateGlue(PsiAnnotation annotation, AnnotationHolder holder) {
        JavaPsiFacade facade = JavaPsiFacade.getInstance(annotation.getProject());
        Object value = JavaPsiAnnotationHelper.evaluate(annotation.findAttributeValue("visibility"),
                facade.getConstantEvaluationHelper());
        if (!Glue.Visibility.PACKAGE.name().equals(value)) {
            return;
        }
        Module module = ModuleUtilCore.findModuleForPsiElement(annotation);
        String packageName = annotatedPackage(annotation);
        if (module == null || packageName == null || featurePackages(module).contains(packageName)) {
            return;
        }
        holder.newAnnotation(HighlightSeverity.WARNING, packageName.isEmpty()
                        ? PickleFlowJavaBundle.message("glue.package.without.features.default")
                        : PickleFlowJavaBundle.message("glue.package.without.features", packageName))
                .range(annotation)
                .create();
    }

    private static @Nullable String annotatedPackage(PsiAnnotation annotation) {
        PsiElement owner = annotation.getParent() instanceof PsiModifierList list ? list.getParent() : null;
        if (owner instanceof PsiPackageStatement statement) {
            return statement.getPackageName();
        }
        if (owner instanceof PsiClass && annotation.getContainingFile() instanceof PsiClassOwner file) {
            return file.getPackageName();
        }
        return null;
    }

    /**
     * The packages of the features of {@code module}'s build module, kept until a file is created, moved or deleted,
     * or the project's roots change.
     */
    private static Set<String> featurePackages(Module module) {
        Project project = module.getProject();
        return CachedValuesManager.getManager(project).getCachedValue(module, () -> CachedValueProvider.Result.create(
                readFeaturePackages(module),
                VirtualFileManager.VFS_STRUCTURE_MODIFICATIONS, ProjectRootManager.getInstance(project)));
    }

    private static Set<String> readFeaturePackages(Module module) {
        Project project = module.getProject();
        GherkinFeatureUsages features = project.getService(GherkinFeatureUsages.class);
        PsiManager psiManager = PsiManager.getInstance(project);
        Set<String> packages = new HashSet<>();
        for (Module candidate : ModuleManager.getInstance(project).getModules()) {
            if (!JavaGlueReach.sameBuildModule(candidate, module)) {
                continue;
            }
            for (VirtualFile file : features.featureFiles(GlobalSearchScope.moduleScope(candidate))) {
                PsiFile feature = psiManager.findFile(file);
                if (feature != null) {
                    packages.add(JavaPsiGlueContributor.resolveFeaturePackage(project, feature));
                }
            }
        }
        return Set.copyOf(packages);
    }
}
