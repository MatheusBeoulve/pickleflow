package io.github.pickleflow.glue.rules;

import io.github.pickleflow.gherkin.model.step.ParameterTypeSchema;
import io.github.pickleflow.glue.model.api.Conversion;
import io.github.pickleflow.glue.model.api.Converter;
import io.github.pickleflow.glue.model.api.ConverterKind;
import io.github.pickleflow.glue.model.api.DocConversion;
import io.github.pickleflow.glue.model.api.Glue;
import io.github.pickleflow.glue.model.api.GlueStep;
import io.github.pickleflow.glue.model.api.TableConversion;
import org.jspecify.annotations.Nullable;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * What follows from read {@link Glue}: the converters a step uses, the parameter and DocString types a feature sees.
 *
 * @since 0.1.0
 */
public final class GlueQueries {

    private GlueQueries() {}

    /**
     * @param <C>  what stands for a class
     * @param <M>  what stands for a method
     * @param step a step definition
     * @return the converters it converts its arguments with, each once, in the order it uses them
     */
    public static <C, M> List<Converter<C, M>> converters(GlueStep<C, M> step) {
        Set<Converter<C, M>> found = new LinkedHashSet<>();
        for (Conversion<C, M> conversion : step.conversions()) {
            if (conversion instanceof Conversion.Converted<C, M> converted) {
                found.add(converted.converter());
            } else if (conversion instanceof Conversion.Defaulted<C, M> defaulted) {
                found.add(defaulted.converter());
            }
        }
        TableConversion<C, M> table = step.table();
        if (table != null) {
            addIfPresent(found, table.converter());
            addIfPresent(found, table.defaultConverter());
        }
        DocConversion<C, M> docString = step.docString();
        if (docString != null) {
            found.addAll(docString.converters());
            addIfPresent(found, docString.defaultConverter());
        }
        return List.copyOf(found);
    }

    /**
     * @param <C>  what stands for a class
     * @param <M>  what stands for a method
     * @param step a step definition
     * @return whether a default converter converts one of its arguments, which then needs its method's generic
     *         parameter types
     */
    public static <C, M> boolean needsParameterTypes(GlueStep<C, M> step) {
        TableConversion<C, M> table = step.table();
        DocConversion<C, M> docString = step.docString();
        return step.conversions().stream().anyMatch(Conversion.Defaulted.class::isInstance)
                || (table != null && table.converter() == null && table.defaultConverter() != null)
                || (docString != null && docString.defaultConverter() != null);
    }

    /**
     * @param <C>  what stands for a class
     * @param <M>  what stands for a method
     * @param step a step definition
     * @return the DocString content types its converters convert, in lower case and empty for a DocString without
     *         one; {@code null} when it takes any DocString
     */
    public static <C, M> @Nullable List<String> docStringTypes(GlueStep<C, M> step) {
        DocConversion<C, M> docString = step.docString();
        if (docString == null || docString.asIs() || docString.adapter() != null
                || docString.defaultConverter() != null) {
            return null;
        }
        Set<String> types = new LinkedHashSet<>();
        for (Converter<C, M> converter : docString.converters()) {
            if (converter.contentTypes().isEmpty()) {
                types.add("");
            } else {
                converter.contentTypes().forEach(type -> types.add(type.toLowerCase(Locale.ROOT)));
            }
        }
        return List.copyOf(types);
    }

    /**
     * @param <C>         what stands for a class
     * @param <M>         what stands for a method
     * @param converter   a DocString converter
     * @param contentType a DocString's content type, or {@code null} for none
     * @return whether it converts DocStrings of that type
     */
    public static <C, M> boolean converts(Converter<C, M> converter, @Nullable String contentType) {
        String normalized = contentType == null ? "" : contentType.strip().toLowerCase(Locale.ROOT);
        return converter.contentTypes().isEmpty() ? normalized.isEmpty()
                : converter.contentTypes().contains(normalized);
    }

    /**
     * @param <C>            what stands for a class
     * @param <M>            what stands for a method
     * @param glue           read glue
     * @param module         the build module of a feature
     * @param featurePackage its package
     * @return the parameter types its steps are matched with: the built-in ones, and those of the glue reaching it
     */
    public static <C, M> List<ParameterTypeSchema> parameterTypes(Glue<C, M> glue, @Nullable String module,
                                                                  String featurePackage) {
        Map<String, ParameterTypeSchema> types = new LinkedHashMap<>();
        for (ParameterTypeSchema builtIn : ParameterTypeSchema.defaults()) {
            types.put(builtIn.placeholder(), builtIn);
        }
        for (Converter<C, M> converter : glue.converters()) {
            ParameterTypeSchema schema = converter.parameterType();
            if (converter.kind() == ConverterKind.PARAMETER_TYPE && schema != null
                    && Reaches.reaches(converter.reach(), module, featurePackage)) {
                types.put(schema.placeholder(), schema);
            }
        }
        return List.copyOf(types.values());
    }

    /**
     * @param <C>            what stands for a class
     * @param <M>            what stands for a method
     * @param glue           read glue
     * @param module         the build module of a feature
     * @param featurePackage its package
     * @return the DocString content types the converters reaching it convert
     */
    public static <C, M> List<String> docStringTypes(Glue<C, M> glue, @Nullable String module,
                                                     String featurePackage) {
        Set<String> types = new LinkedHashSet<>();
        for (Converter<C, M> converter : glue.converters()) {
            if (converter.kind() == ConverterKind.DOC_STRING_TYPE
                    && Reaches.reaches(converter.reach(), module, featurePackage)) {
                types.addAll(converter.contentTypes());
            }
        }
        return List.copyOf(types);
    }

    private static <C, M> void addIfPresent(Set<Converter<C, M>> found, @Nullable Converter<C, M> converter) {
        if (converter != null) {
            found.add(converter);
        }
    }
}
