package io.github.pickleflow.intellij.java;

import com.intellij.codeInsight.intention.IntentionAction;
import com.intellij.openapi.module.ModuleUtilCore;
import com.intellij.openapi.util.TextRange;
import com.intellij.psi.PsiClass;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiMethod;
import com.intellij.psi.PsiParameter;
import io.github.pickleflow.glue.annotation.api.Around;
import io.github.pickleflow.glue.annotation.api.Where;
import io.github.pickleflow.glue.model.api.GlueProblem;
import io.github.pickleflow.glue.model.api.GlueStep;
import io.github.pickleflow.glue.model.api.JvmProblem;
import io.github.pickleflow.glue.rules.GlueReader;
import io.github.pickleflow.interchange.diagnostic.DiagnosticReport;
import org.jetbrains.uast.UAnnotation;
import org.jetbrains.uast.UClass;
import org.jetbrains.uast.UDeclaration;
import org.jetbrains.uast.UElement;
import org.jetbrains.uast.UExpression;
import org.jetbrains.uast.UField;
import org.jetbrains.uast.UMethod;
import org.jetbrains.uast.UParameter;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * Where what the shared glue rules ({@link GlueReader}) find wrong with a class or method of JVM sources (Java,
 * Kotlin, Groovy, read through UAST) is shown, as the build reports it: on the class or method it is about, at the
 * pattern, parameter, attribute, query or {@code @Around} scope at fault when the rules say which, with the edits
 * fixing it where there are some. A step refused for converters its reach does not cover shows each of them where it
 * is used: on its placeholder, or on its trailing table or DocString parameter, with the edit widening it. The
 * {@link GlueProblemInspection}s show them, each its family's.
 */
final class GlueProblems {

    private static final String WHERE = Where.class.getName();
    private static final String AROUND = Around.class.getName();

    private GlueProblems() {}

    /**
     * A problem as shown.
     *
     * @param problem what the rules found
     * @param element the element it is shown on
     * @param range   where in {@code element}
     * @param message what is shown
     * @param warning whether it is a warning rather than an error
     * @param fixes   the edits offered, the likeliest first
     */
    record Shown(JvmProblem problem, PsiElement element, TextRange range, String message, boolean warning,
                 List<IntentionAction> fixes) {

        Shown {
            fixes = List.copyOf(fixes);
        }
    }

    /**
     * Where in the sources a problem is shown: a part of an element of them.
     *
     * @param element an element of the sources, physical, as a problem cannot be anchored elsewhere
     * @param range   the part of it, relative to its start
     */
    private record At(PsiElement element, TextRange range) {

        /** @return all of {@code element} */
        static At whole(PsiElement element) {
            return new At(element, TextRange.from(0, element.getTextLength()));
        }
    }

    /** Collects problems once per element and message. */
    private static final class Collected {
        private final List<Shown> shown = new ArrayList<>();
        private final Set<String> seen = new HashSet<>();

        void add(JvmProblem problem, PsiElement element, TextRange range, String message, boolean warning,
                 List<IntentionAction> fixes) {
            TextRange absolute = range.shiftRight(element.getTextRange().getStartOffset());
            if (seen.add(absolute + message)) {
                shown.add(new Shown(problem, element, range, message, warning, fixes));
            }
        }

        void add(GlueProblem<PsiClass, PsiMethod> problem, String label, At at) {
            add(problem, label, at, fixes(problem));
        }

        void add(GlueProblem<PsiClass, PsiMethod> problem, String label, At at, List<IntentionAction> fixes) {
            add(problem.problem(), at.element(), at.range(),
                    label.isEmpty() ? problem.message() : label + ": " + problem.message(),
                    problem.problem().severity() == DiagnosticReport.Severity.WARNING, fixes);
        }

        /** The edits fixing what the rules found, where there are some. */
        private static List<IntentionAction> fixes(GlueProblem<PsiClass, PsiMethod> problem) {
            if (problem.problem() == JvmProblem.GLUE_METHOD_NOT_CALLABLE && problem.method() != null) {
                GlueMakePublicFix fix = GlueMakePublicFix.of(problem.method());
                return fix == null ? List.of() : List.of(fix);
            }
            return List.of();
        }
    }

    /**
     * @param method a method of JVM sources
     * @return what the rules find wrong with it, where it is shown
     */
    static List<Shown> of(UMethod method) {
        PsiElement source = method.getSourcePsi();
        PsiElement name = nameOf(method);
        if (source == null || name == null || method.getUAnnotations().isEmpty()) {
            return List.of(); // no glue: nothing to read the module's glue for
        }
        PsiMethod javaMethod = method.getJavaPsi();
        PsiModuleGlue glue = moduleGlue(source);
        String label = JavaGlueMethods.label(javaMethod);
        List<GlueStep<PsiClass, PsiMethod>> broken = glue.brokenSteps(javaMethod);
        Collected collected = new Collected();
        for (GlueProblem<PsiClass, PsiMethod> problem : glue.problems(javaMethod)) {
            String parameter = problem.arguments().get(GlueReader.PARAMETER);
            if (problem.problem() == JvmProblem.STEP_PARAMETER_UNCONVERTIBLE && parameter == null
                    && !broken.isEmpty()) {
                continue; // a refused step: each converter it cannot use is shown where it is used, below
            }
            List<At> at = new ArrayList<>();
            String query = problem.arguments().get(GlueReader.QUERY);
            if (query != null) {
                if (!whereLiterals(method, query).isEmpty()) {
                    continue; // a query shows where it cannot be read itself (AnnotationStringAnnotator)
                }
            }
            String pattern = problem.arguments().get(GlueReader.PATTERN);
            if (pattern != null) {
                patternLiterals(method, pattern).forEach(literal -> at.add(At.whole(literal)));
            }
            if (parameter != null) {
                At type = parameterType(method, parameter);
                if (type != null) {
                    at.add(type);
                }
            }
            String scope = problem.arguments().get(GlueReader.SCOPE);
            if (scope != null) {
                List<PsiElement> literals = scopeLiterals(method, scope);
                for (PsiElement literal : literals) {
                    collected.add(problem, label, At.whole(literal), HookScopeFix.all(literal, scope));
                }
                if (!literals.isEmpty()) {
                    continue;
                }
            }
            List<UAnnotation> annotations = written(method.getUAnnotations(), problem);
            for (UAnnotation annotation : annotations) {
                collected.add(problem, label, At.whole(Objects.requireNonNull(annotation.getSourcePsi())),
                        List.of(removal(annotation)));
            }
            if (!annotations.isEmpty()) {
                continue;
            }
            String attribute = problem.arguments().get(GlueReader.ATTRIBUTE);
            if (attribute != null) {
                PsiElement value = attributeValue(method, attribute);
                if (value != null) {
                    at.add(At.whole(value));
                }
            }
            if (at.isEmpty()) {
                at.add(At.whole(name));
            }
            for (At target : at) {
                collected.add(problem, label, target);
            }
        }
        for (GlueStep<PsiClass, PsiMethod> step : broken) {
            for (PsiModuleGlue.OutOfCover outOfCover : glue.outOfCover(step)) {
                String placeholder = outOfCover.placeholder();
                if (placeholder == null) {
                    At type = lastParameterType(method);
                    At at = type != null ? type : At.whole(name);
                    collected.add(JvmProblem.STEP_PARAMETER_UNCONVERTIBLE, at.element(), at.range(),
                            label + ": " + outOfCover.reason(), false, fixes(outOfCover));
                    continue;
                }
                for (Written written : stepPatterns(method)) {
                    if (!written.value().strip().equals(step.stepType().pattern())) {
                        continue;
                    }
                    // each time it is in the pattern's source text, as a placeholder holds no character a string
                    // literal escapes
                    String text = written.source().getText();
                    for (int i = text.indexOf(placeholder); i >= 0; i = text.indexOf(placeholder, i + 1)) {
                        collected.add(JvmProblem.STEP_PARAMETER_UNCONVERTIBLE, written.source(),
                                TextRange.from(i, placeholder.length()), outOfCover.reason(), false,
                                fixes(outOfCover));
                    }
                }
            }
        }
        return collected.shown;
    }

    /**
     * @param type a class of JVM sources
     * @return what the rules find wrong with it, where it is shown
     */
    static List<Shown> of(UClass type) {
        PsiElement source = type.getSourcePsi();
        PsiElement name = nameOf(type);
        // what is wrong with a class is told by an annotation on it or on one of its fields
        List<UAnnotation> declared = new ArrayList<>(type.getUAnnotations());
        for (UField field : type.getFields()) {
            declared.addAll(field.getUAnnotations());
        }
        if (source == null || name == null || declared.isEmpty()) {
            return List.of();
        }
        PsiClass javaClass = type.getJavaPsi();
        String label = javaClass.getName() != null ? javaClass.getName() : "";
        Collected collected = new Collected();
        for (GlueProblem<PsiClass, PsiMethod> problem : moduleGlue(source).problems(javaClass)) {
            String query = problem.arguments().get(GlueReader.QUERY);
            if (query != null && !whereLiterals(type, query).isEmpty()) {
                continue; // a query shows where it cannot be read itself (AnnotationStringAnnotator)
            }
            List<UAnnotation> annotations = written(declared, problem);
            for (UAnnotation annotation : annotations) {
                collected.add(problem, label, At.whole(Objects.requireNonNull(annotation.getSourcePsi())),
                        List.of(removal(annotation)));
            }
            if (annotations.isEmpty()) {
                collected.add(problem, label, At.whole(name));
            }
        }
        return collected.shown;
    }

    /**
     * The annotations among {@code annotations} that {@code problem} names as written, by its
     * {@link GlueReader#ANNOTATION} argument, which only problems an annotation causes where it does nothing carry.
     */
    private static List<UAnnotation> written(List<UAnnotation> annotations, GlueProblem<PsiClass, PsiMethod> problem) {
        String binaryName = problem.arguments().get(GlueReader.ANNOTATION);
        if (binaryName == null) {
            return List.of();
        }
        String qualifiedName = binaryName.replace('$', '.');
        List<UAnnotation> found = new ArrayList<>();
        for (UAnnotation annotation : annotations) {
            if (qualifiedName.equals(annotation.getQualifiedName()) && annotation.getSourcePsi() != null) {
                found.add(annotation);
            }
        }
        return found;
    }

    private static IntentionAction removal(UAnnotation annotation) {
        return new RemoveAnnotationFix(Objects.requireNonNull(annotation.getSourcePsi()),
                Objects.requireNonNull(annotation.getQualifiedName()));
    }

    private static List<IntentionAction> fixes(PsiModuleGlue.OutOfCover outOfCover) {
        return outOfCover.fix() == null ? List.of() : List.of(outOfCover.fix());
    }

    /**
     * The scopes written on {@code method} by an {@code @Around} of its own whose scope, stripped as the rules strip
     * it, is {@code scope}; not one a composed annotation fixes, which its annotation type writes.
     */
    private static List<PsiElement> scopeLiterals(UMethod method, String scope) {
        List<PsiElement> found = new ArrayList<>();
        for (UAnnotation annotation : method.getUAnnotations()) {
            if (AROUND.equals(annotation.getQualifiedName())) {
                for (Written written : strings(annotation, "scope")) {
                    if (written.value().strip().equals(scope)) {
                        found.add(written.source());
                    }
                }
            }
        }
        return found;
    }

    static PsiModuleGlue moduleGlue(PsiElement element) {
        return JavaPsiGlueContributor.moduleGlue(element.getProject(),
                ModuleUtilCore.findModuleForPsiElement(element));
    }

    /** A string written in an annotation: its value, and the element it is written as. */
    record Written(String value, PsiElement source) {}

    /**
     * The strings the attribute {@code name} of {@code annotation} is written with, one for a string, each of an
     * array's ({@code {...}} in Java, {@code [...]} or {@code arrayOf(...)} in Kotlin, {@code [...]} in Groovy).
     */
    static List<Written> strings(UAnnotation annotation, String name) {
        List<UastAnnotationReader.StringLiteral> literals = UastAnnotationReader.strings(annotation, name);
        List<Written> found = new ArrayList<>(literals.size());
        for (UastAnnotationReader.StringLiteral literal : literals) {
            found.add(new Written(literal.value(), literal.source()));
        }
        return found;
    }

    /** The step patterns written on a method whose pattern, stripped as the rules strip it, is {@code pattern}. */
    private static List<PsiElement> patternLiterals(UMethod method, String pattern) {
        List<PsiElement> found = new ArrayList<>();
        for (Written written : stepPatterns(method)) {
            if (written.value().strip().equals(pattern)) {
                found.add(written.source());
            }
        }
        return found;
    }

    private static List<Written> stepPatterns(UMethod method) {
        List<Written> found = new ArrayList<>();
        for (UAnnotation annotation : method.getUAnnotations()) {
            PsiClass type = annotation.resolve();
            if (type != null && JavaGlueDeclarations.isStepAnnotation(type)) {
                found.addAll(strings(annotation, "value"));
            }
        }
        return found;
    }

    /** The literals of the {@code @Where} annotations written on {@code owner} itself whose query is {@code query}. */
    private static List<PsiElement> whereLiterals(UDeclaration owner, String query) {
        List<PsiElement> found = new ArrayList<>();
        for (UAnnotation annotation : owner.getUAnnotations()) {
            if (WHERE.equals(annotation.getQualifiedName())) {
                for (Written written : strings(annotation, "value")) {
                    if (written.value().equals(query)) {
                        found.add(written.source());
                    }
                }
            }
        }
        return found;
    }

    private static @Nullable At parameterType(UMethod method, String name) {
        for (UParameter parameter : method.getUastParameters()) {
            if (name.equals(parameter.getName())) {
                return typeOf(parameter);
            }
        }
        return null;
    }

    private static @Nullable At lastParameterType(UMethod method) {
        List<UParameter> parameters = method.getUastParameters();
        return parameters.isEmpty() ? null : typeOf(parameters.get(parameters.size() - 1));
    }

    /**
     * Where a parameter's type is written: Groovy's UAST gives no type reference, and its Java PSI a synthetic type
     * element, whose range is the written type's, in the parameter's.
     */
    private static @Nullable At typeOf(UParameter parameter) {
        PsiElement type = parameter.getTypeReference() != null ? parameter.getTypeReference().getSourcePsi() : null;
        if (type != null) {
            return At.whole(type);
        }
        PsiElement source = parameter.getSourcePsi();
        if (source == null) {
            return null;
        }
        if (parameter.getJavaPsi() instanceof PsiParameter written && written.getTypeElement() != null) {
            TextRange range = written.getTypeElement().getTextRange();
            if (range != null && source.getTextRange().contains(range)) {
                return new At(source, range.shiftLeft(source.getTextRange().getStartOffset()));
            }
        }
        return At.whole(source);
    }

    /** The value of the attribute {@code name} in an annotation written on {@code method}. */
    private static @Nullable PsiElement attributeValue(UMethod method, String name) {
        for (UAnnotation annotation : method.getUAnnotations()) {
            UExpression value = annotation.findDeclaredAttributeValue(name);
            if (value != null && value.getSourcePsi() != null) {
                return value.getSourcePsi();
            }
        }
        return null;
    }

    /** Where a declaration's name is written: its identifier, else the declaration. */
    static @Nullable PsiElement nameOf(UDeclaration declaration) {
        UElement anchor = declaration.getUastAnchor();
        PsiElement name = anchor != null ? anchor.getSourcePsi() : null;
        return name != null ? name : declaration.getSourcePsi();
    }
}
