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
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.openapi.vfs.VirtualFileManager;
import com.intellij.psi.JavaPsiFacade;
import com.intellij.psi.PsiAnnotation;
import com.intellij.psi.PsiClass;
import com.intellij.psi.PsiClassOwner;
import com.intellij.psi.PsiConstantEvaluationHelper;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import com.intellij.psi.PsiManager;
import com.intellij.psi.PsiMethod;
import com.intellij.psi.PsiModifierList;
import com.intellij.psi.PsiPackageStatement;
import com.intellij.psi.PsiTypeElement;
import com.intellij.psi.search.GlobalSearchScope;
import com.intellij.psi.util.CachedValueProvider;
import com.intellij.psi.util.CachedValuesManager;
import io.pickleflow.editor.intellij.gherkin.api.GherkinFeatureUsages;
import io.pickleflow.gherkin.model.step.ParameterTypeSchema;
import io.pickleflow.gherkin.model.step.StepType;
import io.pickleflow.glue.annotation.api.Glue;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Reports in Java sources what the processor refuses about {@code @Glue} visibility, and what is likely a mistake:
 * <ul>
 *   <li>a converter declaring what another converter whose reach overlaps already declares;</li>
 *   <li>a step's trailing table or DocString parameter only a converter that cannot serve the step converts (a
 *   placeholder's is reported on the pattern, by {@link JavaGlueAnnotationAnnotator});</li>
 *   <li>{@code PACKAGE} glue in a package where its build module has no feature, which it therefore reaches none of.</li>
 * </ul>
 */
public final class JavaGlueReachAnnotator implements Annotator {

    private static final String GLUE = Glue.class.getName();

    @Override
    public void annotate(@NotNull PsiElement element, @NotNull AnnotationHolder holder) {
        if (element instanceof PsiMethod method) {
            annotateMethod(method, holder);
        } else if (element instanceof PsiAnnotation annotation && GLUE.equals(annotation.getQualifiedName())) {
            annotateGlue(annotation, holder);
        }
    }

    private static void annotateMethod(PsiMethod method, AnnotationHolder holder) {
        List<JavaPsiConverterReader.ConverterKind> kinds = new ArrayList<>();
        for (JavaPsiConverterReader.ConverterKind kind : JavaPsiConverterReader.ConverterKind.values()) {
            if (method.hasAnnotation(annotationOf(kind))) {
                kinds.add(kind);
            }
        }
        JavaPsiFacade facade = JavaPsiFacade.getInstance(method.getProject());
        PsiConstantEvaluationHelper eval = facade.getConstantEvaluationHelper();
        List<Map<String, Object>> bindings =
                JavaPsiStepReader.stepBindings(method, new JavaPsiAnnotationModel(eval));
        Module module = ModuleUtilCore.findModuleForPsiElement(method);
        if ((kinds.isEmpty() && bindings.isEmpty()) || module == null) {
            return; // no glue, or none of a build module: nothing for the module's converters to say of it
        }
        List<JavaPsiConverterReader.Converter> converters = JavaPsiConverterReader.readConverters(module);
        for (JavaPsiConverterReader.ConverterKind kind : kinds) {
            annotateOverlap(method, kind, converters, holder);
        }
        if (bindings.isEmpty()) {
            return;
        }
        JavaGlueReach stepReach = JavaGlueReach.of(method.getContainingClass(), facade, eval);
        JavaPsiConverterReader.Converters serving = JavaPsiConverterReader.Converters.of(converters,
                converter -> converter.reach().covers(stepReach));
        Set<PsiElement> reported = new HashSet<>();
        for (Map<String, Object> binding : bindings) {
            String pattern = JavaPsiAnnotationHelper.stringOrEmpty(binding.get("value")).strip();
            if (pattern.isEmpty()) {
                continue;
            }
            StepType.PatternKind patternKind = JavaPsiStepReader.parsePatternKind(binding.get("patternKind"));
            JavaPsiStepReader.TrailingOutOfCover trailing = JavaPsiStepReader.trailingOutOfCover(method, pattern,
                    patternKind, readWith(pattern, patternKind, serving, converters), serving.dataTableTypes(),
                    serving.docStringTypes(), serving.defaultConverter(), converters, stepReach);
            if (trailing == null) {
                continue;
            }
            PsiTypeElement type = trailing.parameter().getTypeElement();
            PsiElement target = type != null ? type : trailing.parameter();
            if (!reported.add(target)) {
                continue;
            }
            AnnotationBuilder builder = holder.newAnnotation(HighlightSeverity.ERROR,
                    JavaGlueMethods.label(method) + ": " + trailing.reason()).range(target);
            IntentionAction fix = fix(trailing.converter(), stepReach);
            if (fix != null) {
                builder = builder.withFix(fix);
            }
            builder.create();
        }
    }

    /** The parameter types a pattern is read with: those serving the step, then those its author meant. */
    private static List<ParameterTypeSchema> readWith(String pattern,
                                                      StepType.PatternKind patternKind,
                                                      JavaPsiConverterReader.Converters serving,
                                                      List<JavaPsiConverterReader.Converter> converters) {
        List<ParameterTypeSchema> types = new ArrayList<>(serving.parameterTypes());
        if (patternKind != StepType.PatternKind.EXPRESSION) {
            return types;
        }
        for (String placeholder : JavaPsiStepReader.placeholders(pattern, converters)) {
            if (types.stream().anyMatch(type -> type.placeholder().equals(placeholder))) {
                continue;
            }
            for (JavaPsiConverterReader.Converter converter : converters) {
                if (converter.parameterType() != null && converter.parameterType().placeholder().equals(placeholder)) {
                    types.add(converter.parameterType());
                    break;
                }
            }
        }
        return types;
    }

    /**
     * Reports {@code method}'s converter of {@code kind} if a converter earlier in the processor's order declares the
     * same and their reaches overlap: the processor reports the later one.
     */
    private static void annotateOverlap(PsiMethod method,
                                        JavaPsiConverterReader.ConverterKind kind,
                                        List<JavaPsiConverterReader.Converter> converters,
                                        AnnotationHolder holder) {
        JavaPsiConverterReader.Converter self = null;
        int selfIndex = -1;
        for (int i = 0; i < converters.size(); i++) {
            JavaPsiConverterReader.Converter converter = converters.get(i);
            if (converter.kind() == kind && converter.method().isEquivalentTo(method)) {
                self = converter;
                selfIndex = i;
                break;
            }
        }
        if (self == null) {
            return;
        }
        for (int i = 0; i < selfIndex; i++) {
            JavaPsiConverterReader.Converter other = converters.get(i);
            if (other.kind() != kind || !sameDeclaration(self, other) || !self.reach().overlaps(other.reach())) {
                continue;
            }
            PsiAnnotation annotation = method.getAnnotation(annotationOf(kind));
            holder.newAnnotation(HighlightSeverity.ERROR, PickleFlowJavaBundle.message("glue.declared.twice",
                            describe(self), other.label(), other.reach().describe(), self.reach().describe()))
                    .range(annotation != null ? annotation : method)
                    .create();
            return;
        }
    }

    private static boolean sameDeclaration(JavaPsiConverterReader.Converter a, JavaPsiConverterReader.Converter b) {
        return switch (a.kind()) {
            case PARAMETER_TYPE -> Objects.requireNonNull(a.parameterType()).placeholder()
                    .equals(Objects.requireNonNull(b.parameterType()).placeholder());
            case DATA_TABLE_TYPE -> !a.returnType().isEmpty() && a.returnType().equals(b.returnType());
            case DOC_STRING_TYPE -> !a.returnType().isEmpty() && a.returnType().equals(b.returnType())
                    && (a.contentTypes().isEmpty()
                    ? b.contentTypes().isEmpty()
                    : lowerCase(b.contentTypes()).stream().anyMatch(lowerCase(a.contentTypes())::contains));
            case DEFAULT -> true;
        };
    }

    private static List<String> lowerCase(List<String> values) {
        return values.stream().map(value -> value.toLowerCase(Locale.ROOT)).toList();
    }

    private static String describe(JavaPsiConverterReader.Converter converter) {
        return switch (converter.kind()) {
            case PARAMETER_TYPE -> "parameter type " + Objects.requireNonNull(converter.parameterType()).placeholder();
            case DATA_TABLE_TYPE -> "the @DataTableType into " + converter.returnType();
            case DOC_STRING_TYPE -> "the @DocStringType into " + converter.returnType();
            case DEFAULT -> "a @DefaultConverter";
        };
    }

    private static String annotationOf(JavaPsiConverterReader.ConverterKind kind) {
        return switch (kind) {
            case PARAMETER_TYPE -> JavaPsiStepReader.PARAMETER_TYPE;
            case DATA_TABLE_TYPE -> JavaPsiStepReader.DATA_TABLE_TYPE;
            case DOC_STRING_TYPE -> JavaPsiStepReader.DOC_STRING_TYPE;
            case DEFAULT -> JavaPsiStepReader.DEFAULT_CONVERTER;
        };
    }

    private static @Nullable IntentionAction fix(JavaPsiConverterReader.Converter converter, JavaGlueReach step) {
        PsiClass owner = converter.method().getContainingClass();
        return owner != null && converter.reach().module() != null
                ? JavaGlueVisibilityFix.of(owner, converter.reach().visibilityCovering(step))
                : null;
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
                String featurePackage = feature != null
                        ? JavaPsiGlueContributor.resolveFeaturePackage(project, feature)
                        : null;
                if (featurePackage != null) {
                    packages.add(featurePackage);
                }
            }
        }
        return Set.copyOf(packages);
    }
}
