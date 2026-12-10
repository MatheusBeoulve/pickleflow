package io.pickleflow.editor.intellij.java;

import com.intellij.codeInsight.intention.IntentionAction;
import com.intellij.openapi.module.Module;
import com.intellij.openapi.project.Project;
import com.intellij.psi.JavaPsiFacade;
import com.intellij.psi.PsiAnnotation;
import com.intellij.psi.PsiClass;
import com.intellij.psi.PsiConstantEvaluationHelper;
import com.intellij.psi.PsiMethod;
import com.intellij.psi.PsiType;
import com.intellij.psi.search.GlobalSearchScope;
import com.intellij.psi.search.searches.AnnotatedElementsSearch;
import com.intellij.psi.util.CachedValueProvider;
import com.intellij.psi.util.CachedValuesManager;
import io.pickleflow.editor.intellij.gherkin.api.GherkinGlueUnavailability;
import io.pickleflow.editor.intellij.gherkin.api.GherkinUnavailableDocStringType;
import io.pickleflow.gherkin.model.step.ParameterTypeSchema;
import io.pickleflow.glue.annotation.api.Glue;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Predicate;

import static io.pickleflow.editor.intellij.java.JavaPsiStepReader.DATA_TABLE;
import static io.pickleflow.editor.intellij.java.JavaPsiStepReader.DATA_TABLE_TYPE;
import static io.pickleflow.editor.intellij.java.JavaPsiStepReader.DEFAULT_CONVERTER;
import static io.pickleflow.editor.intellij.java.JavaPsiStepReader.DOC_STRING;
import static io.pickleflow.editor.intellij.java.JavaPsiStepReader.DOC_STRING_TYPE;
import static io.pickleflow.editor.intellij.java.JavaPsiStepReader.PARAMETER_TYPE;

/**
 * Reads the converters of Java glue, as the processor reads them: the {@code @ParameterType}, {@code @DataTableType},
 * {@code @DocStringType} and {@code @DefaultConverter} methods, each with its reach, and which of them serve a step
 * or a feature.
 */
final class JavaPsiConverterReader {

    private static final Set<String> IGNORED_RETURN_TYPES = Set.of(
            Void.class.getName(), "void");

    private JavaPsiConverterReader() {}

    /**
     * What converts a step's trailing table or DocString.
     *
     * @param <M>        what stands for a converter method, such as the method or a pointer to it
     * @param dataTable  what converts its table, or {@code null}, such as when it takes the table as it is
     * @param docStrings what converts its DocStrings, by content type in lower case ({@code ""} for none)
     * @param fallback   what converts a table or DocString nothing above does, the default converter, or {@code null}
     */
    record ArgumentConverters<M>(@Nullable M dataTable,
                                 @NotNull Map<String, M> docStrings,
                                 @Nullable M fallback) {

        /**
         * @param contentType a DocString's content type, as written, {@code ""} for none
         * @return what converts a DocString of {@code contentType}, or {@code null}
         */
        @Nullable M docString(@NotNull String contentType) {
            M converter = docStrings.get(contentType.strip().toLowerCase(Locale.ROOT));
            return converter != null ? converter : fallback;
        }

        /** @return what converts a table, or {@code null} */
        @Nullable M table() {
            return dataTable != null ? dataTable : fallback;
        }

        /** @return the same converters, each as {@code mapping} gives it */
        <R> @NotNull ArgumentConverters<R> map(@NotNull Function<? super M, ? extends R> mapping) {
            Map<String, R> mapped = new HashMap<>(docStrings.size());
            docStrings.forEach((contentType, converter) -> mapped.put(contentType, mapping.apply(converter)));
            return new ArgumentConverters<>(dataTable != null ? mapping.apply(dataTable) : null, Map.copyOf(mapped),
                    fallback != null ? mapping.apply(fallback) : null);
        }
    }

    /** What a converter method converts. */
    enum ConverterKind { PARAMETER_TYPE, DATA_TABLE_TYPE, DOC_STRING_TYPE, DEFAULT }

    /**
     * A converter method and its reach.
     *
     * @param parameterType the parameter type a {@code @ParameterType} declares, else {@code null}
     * @param returnType    the canonical type it converts into, empty if none
     * @param contentTypes  the DocString content types a {@code @DocStringType} converts, as written
     */
    record Converter(@NotNull ConverterKind kind,
                     @NotNull PsiMethod method,
                     @NotNull JavaGlueReach reach,
                     @Nullable ParameterTypeSchema parameterType,
                     @NotNull String returnType,
                     @NotNull List<String> contentTypes) {

        /** @return {@code Class.method}, for a person */
        @NotNull String label() {
            return JavaGlueMethods.label(method);
        }
    }

    /**
     * The converters some glue or feature may use: the parameter types step patterns are read with, what converts a
     * trailing table or DocString into which type, and the DocString content types.
     *
     * @param parameterTypeMethods the method declaring each of {@code parameterTypes} that is not built in, by
     *                             placeholder
     * @param dataTableMethods     the method converting tables into each type, by its canonical text
     * @param docStringMethods     the methods converting DocStrings into each type, by its canonical text, then by
     *                             content type in lower case ({@code ""} for none)
     * @param defaultMethod        the default converter, or {@code null}
     */
    record Converters(@NotNull List<ParameterTypeSchema> parameterTypes,
                      @NotNull Map<String, PsiMethod> parameterTypeMethods,
                      @NotNull List<String> contentTypes,
                      @NotNull Map<String, PsiMethod> dataTableMethods,
                      @NotNull Map<String, Map<String, PsiMethod>> docStringMethods,
                      @Nullable PsiMethod defaultMethod) {

        /** @return the types tables convert into */
        @NotNull Set<String> dataTableTypes() {
            return dataTableMethods.keySet();
        }

        /** @return the types DocStrings convert into */
        @NotNull Set<String> docStringTypes() {
            return docStringMethods.keySet();
        }

        /** @return whether a default converter converts what no other converter does */
        boolean defaultConverter() {
            return defaultMethod != null;
        }

        /**
         * @param parameterType the canonical type of a step's trailing parameter
         * @return what converts a table or DocString into it for the steps these converters serve
         */
        @NotNull ArgumentConverters<PsiMethod> argument(@NotNull String parameterType) {
            boolean raw = DATA_TABLE.equals(parameterType) || DOC_STRING.equals(parameterType);
            return new ArgumentConverters<>(dataTableMethods.get(parameterType),
                    docStringMethods.getOrDefault(parameterType, Map.of()), raw ? null : defaultMethod);
        }

        /**
         * @param all    every converter, in declaration order
         * @param usable which of them apply
         * @return the applying ones: the built-in parameter types, replaced by the first declaration of a placeholder
         */
        static @NotNull Converters of(@NotNull List<Converter> all, @NotNull Predicate<Converter> usable) {
            Map<String, ParameterTypeSchema> parameterTypes = new LinkedHashMap<>();
            for (ParameterTypeSchema builtIn : ParameterTypeSchema.defaults()) {
                parameterTypes.put(builtIn.placeholder(), builtIn);
            }
            Map<String, PsiMethod> claimed = new HashMap<>();
            List<String> contentTypes = new ArrayList<>();
            Set<String> contentKeys = new HashSet<>();
            Map<String, PsiMethod> dataTableMethods = new HashMap<>();
            Map<String, Map<String, PsiMethod>> docStringMethods = new HashMap<>();
            PsiMethod defaultMethod = null;
            for (Converter converter : all) {
                if (!usable.test(converter)) {
                    continue;
                }
                switch (converter.kind()) {
                    case PARAMETER_TYPE -> {
                        ParameterTypeSchema schema = Objects.requireNonNull(converter.parameterType());
                        if (claimed.putIfAbsent(schema.placeholder(), converter.method()) == null) {
                            parameterTypes.put(schema.placeholder(), schema);
                        }
                    }
                    case DATA_TABLE_TYPE -> {
                        if (!converter.returnType().isEmpty()) {
                            dataTableMethods.putIfAbsent(converter.returnType(), converter.method());
                        }
                    }
                    case DOC_STRING_TYPE -> {
                        if (!converter.returnType().isEmpty()) {
                            Map<String, PsiMethod> byContentType = docStringMethods.computeIfAbsent(
                                    converter.returnType(), type -> new HashMap<>());
                            List<String> converted = converter.contentTypes().isEmpty()
                                    ? List.of("")
                                    : converter.contentTypes();
                            for (String contentType : converted) {
                                byContentType.putIfAbsent(contentType.toLowerCase(Locale.ROOT), converter.method());
                            }
                        }
                        for (String contentType : converter.contentTypes()) {
                            if (contentKeys.add(contentType.toLowerCase(Locale.ROOT))) {
                                contentTypes.add(contentType);
                            }
                        }
                    }
                    case DEFAULT -> {
                        if (defaultMethod == null) {
                            defaultMethod = converter.method();
                        }
                    }
                }
            }
            Map<String, Map<String, PsiMethod>> docStringsByType = new HashMap<>();
            docStringMethods.forEach((type, methods) -> docStringsByType.put(type, Map.copyOf(methods)));
            return new Converters(List.copyOf(parameterTypes.values()), Map.copyOf(claimed), List.copyOf(contentTypes),
                    Map.copyOf(dataTableMethods), Map.copyOf(docStringsByType), defaultMethod);
        }
    }

    /**
     * The converters {@code module} sees (its own, its dependencies' and its libraries'), cached until Java code, the
     * project's roots, or indexing change.
     */
    static @NotNull List<Converter> readConverters(@NotNull Module module) {
        Project project = module.getProject();
        return CachedValuesManager.getManager(project).getCachedValue(module, () -> {
            JavaPsiFacade facade = JavaPsiFacade.getInstance(project);
            return CachedValueProvider.Result.create(
                    readConverters(facade, GlobalSearchScope.moduleWithDependenciesAndLibrariesScope(module, true),
                            facade.getConstantEvaluationHelper()),
                    JavaPsiGlueContributor.glueTracker(project));
        });
    }

    /**
     * Every converter method {@code scope} holds, each kind in a stable order.
     */
    static @NotNull List<Converter> readConverters(@NotNull JavaPsiFacade facade,
                                                   @NotNull GlobalSearchScope scope,
                                                   @NotNull PsiConstantEvaluationHelper eval) {
        List<Converter> converters = new ArrayList<>();
        Map<ConverterKind, String> annotations = new LinkedHashMap<>();
        annotations.put(ConverterKind.PARAMETER_TYPE, PARAMETER_TYPE);
        annotations.put(ConverterKind.DATA_TABLE_TYPE, DATA_TABLE_TYPE);
        annotations.put(ConverterKind.DOC_STRING_TYPE, DOC_STRING_TYPE);
        annotations.put(ConverterKind.DEFAULT, DEFAULT_CONVERTER);
        for (Map.Entry<ConverterKind, String> entry : annotations.entrySet()) {
            PsiClass annotationClass = facade.findClass(entry.getValue(), scope);
            if (annotationClass == null) {
                continue;
            }
            List<PsiMethod> methods = new ArrayList<>(
                    AnnotatedElementsSearch.searchPsiMethods(annotationClass, scope).findAll());
            methods.sort(Comparator.comparing(JavaGlueMethods::methodKey));
            for (PsiMethod method : methods) {
                Converter converter = converter(entry.getKey(), entry.getValue(), method, facade, eval);
                if (converter != null) {
                    converters.add(converter);
                }
            }
        }
        return List.copyOf(converters);
    }

    private static @Nullable Converter converter(ConverterKind kind,
                                                 String annotationName,
                                                 PsiMethod method,
                                                 JavaPsiFacade facade,
                                                 PsiConstantEvaluationHelper eval) {
        PsiAnnotation annotation = method.getAnnotation(annotationName);
        if (annotation == null) {
            return null;
        }
        PsiType returned = method.getReturnType();
        String returnType = returned != null ? returned.getCanonicalText() : "";
        if (IGNORED_RETURN_TYPES.contains(returnType)) {
            returnType = "";
        }
        JavaGlueReach reach = JavaGlueReach.of(method.getContainingClass(), facade, eval);
        ParameterTypeSchema parameterType = null;
        List<String> contentTypes = List.of();
        if (kind == ConverterKind.PARAMETER_TYPE) {
            Map<String, Object> values = JavaPsiAnnotationHelper.readAnnotationAttributes(annotation, eval);
            String placeholder = JavaPsiAnnotationHelper.stringOrEmpty(values.get("value"));
            List<String> regexps = JavaPsiAnnotationHelper.asStringList(values.get("regexps"));
            if (placeholder.isEmpty() || regexps.isEmpty()) {
                return null;
            }
            String typeName = returned != null ? returned.getPresentableText() : ParameterTypeSchema.ANY;
            parameterType = parameterTypeSchema(placeholder, regexps, values, typeName);
            if (parameterType == null) {
                return null;
            }
        } else if (kind == ConverterKind.DOC_STRING_TYPE) {
            Object raw = JavaPsiAnnotationHelper.evaluate(annotation.findAttributeValue("value"), eval);
            List<String> types = new ArrayList<>();
            for (String contentType : JavaPsiAnnotationHelper.asStringList(raw)) {
                String stripped = contentType.strip();
                if (!stripped.isEmpty()) {
                    types.add(stripped);
                }
            }
            contentTypes = List.copyOf(types);
        }
        return new Converter(kind, method, reach, parameterType, returnType, contentTypes);
    }

    /** @return why {@code converter} cannot serve a step of {@code step}'s reach, as a predicate */
    static @NotNull String cannotServe(@NotNull Converter converter, @NotNull JavaGlueReach step) {
        return "is " + converter.reach().describe() + " and cannot serve " + step.describe();
    }

    static @Nullable Converter firstConverter(List<Converter> all, Predicate<Converter> test) {
        for (Converter converter : all) {
            if (test.test(converter)) {
                return converter;
            }
        }
        return null;
    }

    /**
     * The DocString content types converted only by glue not reaching the feature, each once.
     */
    static List<GherkinUnavailableDocStringType> unavailableContentTypes(List<Converter> converters,
                                                                                 Converters forFeature,
                                                                                 @Nullable Module targetModule,
                                                                                 @Nullable String featurePackage) {
        Set<String> reaching = new HashSet<>();
        for (String contentType : forFeature.contentTypes()) {
            reaching.add(contentType.toLowerCase(Locale.ROOT));
        }
        Map<String, GherkinUnavailableDocStringType> unavailable = new LinkedHashMap<>();
        for (Converter converter : converters) {
            if (converter.kind() != ConverterKind.DOC_STRING_TYPE) {
                continue;
            }
            String notReaching = converter.reach().whyNotReaching(targetModule, featurePackage);
            if (notReaching == null) {
                continue;
            }
            for (String contentType : converter.contentTypes()) {
                String key = contentType.toLowerCase(Locale.ROOT);
                if (reaching.contains(key) || unavailable.containsKey(key)) {
                    continue;
                }
                List<IntentionAction> fixes = new ArrayList<>();
                PsiClass owner = converter.method().getContainingClass();
                Glue.Visibility visibility = converter.reach().visibilityReaching(targetModule);
                if (owner != null && converter.reach().module() != null && visibility != null) {
                    fixes.add(JavaGlueVisibilityFix.of(owner, visibility));
                }
                unavailable.put(key, new GherkinUnavailableDocStringType(contentType,
                        new GherkinGlueUnavailability(GherkinGlueUnavailability.Kind.OUT_OF_REACH,
                                converter.label() + " " + notReaching, fixes)));
            }
        }
        return List.copyOf(unavailable.values());
    }

    /**
     * The parameter type a {@code @ParameterType}'s attributes declare, or {@code null} while they are incomplete or
     * invalid. An example its regular expressions do not match is left out, so the type still serves its steps; the
     * annotator reports the example.
     */
    static @Nullable ParameterTypeSchema parameterTypeSchema(@NotNull String placeholder,
                                                             @NotNull List<String> regexps,
                                                             @NotNull Map<String, Object> values,
                                                             @NotNull String typeName) {
        int valueGroup = JavaPsiAnnotationHelper.asInt(values.get("valueGroup"), 0);
        String escape = JavaPsiAnnotationHelper.stringOrEmpty(values.get("escape"));
        String description = JavaPsiAnnotationHelper.stringOrEmpty(values.get("description"));
        String example = JavaPsiAnnotationHelper.stringOrEmpty(values.get("example"));
        try {
            return new ParameterTypeSchema(placeholder, regexps, valueGroup, escape, typeName, description, example);
        } catch (IllegalArgumentException invalid) {
            try {
                return example.isEmpty() ? null
                        : new ParameterTypeSchema(placeholder, regexps, valueGroup, escape, typeName, description);
            } catch (IllegalArgumentException incomplete) {
                // ignore incomplete placeholder/regexp while editing Java source
                return null;
            }
        }
    }
}
