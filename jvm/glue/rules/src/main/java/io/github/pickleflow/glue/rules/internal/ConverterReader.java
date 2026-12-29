package io.github.pickleflow.glue.rules.internal;

import io.github.pickleflow.gherkin.model.step.ParameterTypeSchema;
import io.github.pickleflow.glue.model.api.ClassKind;
import io.github.pickleflow.glue.model.api.Contribution;
import io.github.pickleflow.glue.model.api.Converter;
import io.github.pickleflow.glue.model.api.ConverterKind;
import io.github.pickleflow.glue.model.api.DataTableInput;
import io.github.pickleflow.glue.model.api.DefaultKind;
import io.github.pickleflow.glue.model.api.GlueBackend;
import io.github.pickleflow.glue.model.api.JvmProblem;
import io.github.pickleflow.glue.model.api.JvmType;
import io.github.pickleflow.glue.model.api.Reach;
import io.github.pickleflow.glue.model.api.TypeAdapter;
import io.github.pickleflow.glue.rules.JvmTypes;
import io.github.pickleflow.glue.rules.Reaches;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static io.github.pickleflow.glue.rules.GlueReader.ATTRIBUTE;
import static io.github.pickleflow.glue.rules.GlueReader.DATA_TABLE;
import static io.github.pickleflow.glue.rules.GlueReader.DATA_TABLE_TYPE;
import static io.github.pickleflow.glue.rules.GlueReader.DEFAULT_CONVERTER;
import static io.github.pickleflow.glue.rules.GlueReader.DOC_STRING_TYPE;
import static io.github.pickleflow.glue.rules.GlueReader.PARAMETER_TYPE;

/**
 * Reads the converters: {@code @ParameterType}, {@code @DataTableType}, {@code @DocStringType} and
 * {@code @DefaultConverter} methods, and those the dialects declare; refusing one that converts the same as another
 * whose reach overlaps its own.
 *
 * @param <C> what stands for a class
 * @param <M> what stands for a method
 * @param <A> what stands for an annotation
 */
public final class ConverterReader<C, M, A> {

    private final Reading<C, M, A> reading;
    private final GlueMembers<C, M, A> members;
    private final GlueBackend<C, M, A> backend;
    private final Map<String, List<Converter<C, M>>> parameterTypesByPlaceholder = new HashMap<>();
    private final Map<String, List<Converter<C, M>>> dataTableTypesByReturn = new HashMap<>();
    private final Map<String, List<Converter<C, M>>> docStringTypesByContentType = new HashMap<>();
    private final Map<DefaultKind, List<Converter<C, M>>> defaultsByKind = new EnumMap<>(DefaultKind.class);

    public ConverterReader(Reading<C, M, A> reading, GlueMembers<C, M, A> members) {
        this.reading = reading;
        this.members = members;
        this.backend = reading.backend();
    }

    /** The converters {@code glueTypes} declare, claiming their methods. */
    public List<Converter<C, M>> read(List<C> glueTypes) {
        List<Converter<C, M>> read = new ArrayList<>();
        for (C type : glueTypes) {
            if (!reading.visible(type) || backend.kind(type) == ClassKind.ANNOTATION) {
                continue;
            }
            for (M method : members.declaredMethods(type)) {
                List<Contribution.ConverterDeclaration> contributed = reading.contribution(type, method).converters();
                boolean declared = hasConverterAnnotation(method);
                if (declared) {
                    if (!contributed.isEmpty()) {
                        reading.report(JvmProblem.CONVERTER_ROLES, type, method,
                                "a method converts one way: it cannot declare multiple converter annotations");
                        continue;
                    }
                    Converter<C, M> converter = readConverter(type, method);
                    if (converter != null) {
                        read.add(converter);
                        reading.claim(method);
                    }
                } else if (!contributed.isEmpty()) {
                    boolean readAny = false;
                    for (Contribution.ConverterDeclaration declaration : contributed) {
                        Converter<C, M> fromDialect = readContributedConverter(type, method, declaration);
                        if (fromDialect != null) {
                            read.add(fromDialect);
                            readAny = true;
                        }
                    }
                    if (readAny) {
                        reading.claim(method);
                    }
                }
            }
        }
        return read;
    }

    private boolean hasConverterAnnotation(M method) {
        return members.annotation(method, PARAMETER_TYPE) != null
                || members.annotation(method, DATA_TABLE_TYPE) != null
                || members.annotation(method, DOC_STRING_TYPE) != null
                || members.annotation(method, DEFAULT_CONVERTER) != null;
    }

    private @Nullable Converter<C, M> readConverter(C owner, M method) {
        A parameterType = members.annotation(method, PARAMETER_TYPE);
        A dataTableType = members.annotation(method, DATA_TABLE_TYPE);
        A docStringType = members.annotation(method, DOC_STRING_TYPE);
        A defaultConverter = members.annotation(method, DEFAULT_CONVERTER);
        int kinds = (parameterType != null ? 1 : 0) + (dataTableType != null ? 1 : 0)
                + (docStringType != null ? 1 : 0) + (defaultConverter != null ? 1 : 0);
        if (kinds > 1) {
            reading.report(JvmProblem.CONVERTER_ROLES, owner, method,
                    "a method converts one way: it cannot be more than one of @ParameterType, @DataTableType, "
                    + "@DocStringType and @DefaultConverter");
            return null;
        }
        if (!members.callable(owner, method, "converter")) {
            return null;
        }
        JvmType returned = backend.returnType(method);
        if (returned.kind() == JvmType.Kind.VOID) {
            reading.report(JvmProblem.CONVERTER_SIGNATURE_INVALID, owner, method,
                    "a converter returns what it converts into");
            return null;
        }
        Reach reach = reading.reach(owner);
        List<JvmType> params = backend.parameterTypes(method);
        if (parameterType != null) {
            return parameterType(owner, method, parameterType, returned, params, reach);
        }
        if (dataTableType != null) {
            if (params.size() != 1 || !JvmTypes.is(params.get(0), DATA_TABLE)) {
                reading.report(JvmProblem.CONVERTER_SIGNATURE_INVALID, owner, method,
                        "a @DataTableType method takes the DataTable");
                return null;
            }
            if (hasDuplicateDataTableType(owner, method, returned, reach)) {
                return null;
            }
            return indexed(converter(owner, method, ConverterKind.DATA_TABLE_TYPE, returned, List.of(), reach,
                    null, new DataTableInput.PickleFlowTable(), null, DefaultKind.ANY));
        }
        if (docStringType != null) {
            return docStringType(owner, method, docStringType, returned, params, reach);
        }
        if (params.size() != 2 || !JvmTypes.is(params.get(0), "java.lang.Object")
                || !JvmTypes.is(params.get(1), "java.lang.reflect.Type")) {
            reading.report(JvmProblem.CONVERTER_SIGNATURE_INVALID, owner, method,
                    "a @DefaultConverter method takes what it converts, an Object, and the "
                    + "java.lang.reflect.Type wanted");
            return null;
        }
        if (hasDuplicateDefault(owner, method, DefaultKind.ANY, reach)) {
            return null;
        }
        return indexed(converter(owner, method, ConverterKind.DEFAULT, returned, List.of(), reach, null,
                new DataTableInput.PickleFlowTable(), null, DefaultKind.ANY));
    }

    private @Nullable Converter<C, M> parameterType(C owner, M method, A parameterType, JvmType returned,
                                                    List<JvmType> params, Reach reach) {
        if (params.size() != 1 || !JvmTypes.is(params.get(0), "java.lang.String")) {
            reading.report(JvmProblem.CONVERTER_SIGNATURE_INVALID, owner, method,
                    "a @ParameterType method takes the captured value, a String");
            return null;
        }
        Map<String, Object> values = backend.annotationValues(parameterType);
        if (AnnotationValues.unresolved(values)) {
            return null;
        }
        String placeholder = values.get("value") instanceof String text ? text : "";
        if (hasDuplicateParameterType(owner, method, placeholder, reach)) {
            return null;
        }
        ParameterTypeSchema schema;
        String example = values.get("example") instanceof String text ? text : "";
        try {
            schema = new ParameterTypeSchema(placeholder,
                    AnnotationValues.strings(values.get("regexps")),
                    values.get("valueGroup") instanceof Integer group ? group : 0,
                    values.get("escape") instanceof String escape ? escape : "",
                    JvmTypes.simple(returned),
                    values.get("description") instanceof String description ? description : "",
                    "");
        } catch (IllegalArgumentException e) {
            reading.report(JvmProblem.CONVERTER_SIGNATURE_INVALID, owner, method, String.valueOf(e.getMessage()));
            return null;
        }
        if (!example.isEmpty()) {
            try {
                schema = new ParameterTypeSchema(schema.placeholder(), schema.regexps(), schema.valueGroup(),
                        schema.escape(), schema.type(), schema.description(), example);
            } catch (IllegalArgumentException e) {
                // the type still serves its steps, its example left out: what is wrong is the example alone
                reading.report(JvmProblem.CONVERTER_SIGNATURE_INVALID, owner, method,
                        String.valueOf(e.getMessage()), Map.of(ATTRIBUTE, "example"));
            }
        }
        return indexed(converter(owner, method, ConverterKind.PARAMETER_TYPE, returned, List.of(), reach,
                schema, new DataTableInput.PickleFlowTable(), null, DefaultKind.ANY));
    }

    private @Nullable Converter<C, M> docStringType(C owner, M method, A docStringType, JvmType returned,
                                                    List<JvmType> params, Reach reach) {
        if (params.size() != 1 || !JvmTypes.is(params.get(0), "java.lang.String")) {
            reading.report(JvmProblem.CONVERTER_SIGNATURE_INVALID, owner, method,
                    "a @DocStringType method takes the DocString's body, a String");
            return null;
        }
        Map<String, Object> values = backend.annotationValues(docStringType);
        if (AnnotationValues.unresolved(values)) {
            return null;
        }
        List<String> contentTypes = new ArrayList<>();
        for (String contentType : AnnotationValues.strings(values.get("value"))) {
            String normalized = contentType.strip().toLowerCase(Locale.ROOT);
            if (!normalized.isEmpty() && !contentTypes.contains(normalized)) {
                contentTypes.add(normalized);
            }
        }
        if (hasDuplicateDocStringType(owner, method, returned, contentTypes, reach)) {
            return null;
        }
        return indexed(converter(owner, method, ConverterKind.DOC_STRING_TYPE, returned, contentTypes, reach,
                null, new DataTableInput.PickleFlowTable(), null, DefaultKind.ANY));
    }

    private @Nullable Converter<C, M> readContributedConverter(C owner, M method,
                                                               Contribution.ConverterDeclaration declaration) {
        if (!members.callable(owner, method, "converter")) {
            return null;
        }
        JvmType returned = backend.returnType(method);
        if (returned.kind() == JvmType.Kind.VOID) {
            reading.report(JvmProblem.CONVERTER_SIGNATURE_INVALID, owner, method,
                    "a converter returns what it converts into");
            return null;
        }
        Reach reach = reading.reach(owner);
        return switch (declaration) {
            case Contribution.ConverterDeclaration.ParameterType pt ->
                    hasDuplicateParameterType(owner, method, pt.schema().placeholder(), reach) ? null
                            : indexed(converter(owner, method, ConverterKind.PARAMETER_TYPE, pt.targetType(),
                                    List.of(), reach, pt.schema(), new DataTableInput.PickleFlowTable(), null,
                                    DefaultKind.ANY));
            case Contribution.ConverterDeclaration.DataTableType dt ->
                    hasDuplicateDataTableType(owner, method, dt.targetType(), reach) ? null
                            : indexed(converter(owner, method, ConverterKind.DATA_TABLE_TYPE, dt.targetType(),
                                    List.of(), reach, null, dt.input(), null, DefaultKind.ANY));
            case Contribution.ConverterDeclaration.DocStringType ds ->
                    hasDuplicateDocStringType(owner, method, ds.targetType(), ds.contentTypes(), reach) ? null
                            : indexed(converter(owner, method, ConverterKind.DOC_STRING_TYPE, ds.targetType(),
                                    ds.contentTypes(), reach, null, new DataTableInput.PickleFlowTable(), null,
                                    DefaultKind.ANY));
            case Contribution.ConverterDeclaration.DefaultConverter dc ->
                    hasDuplicateDefault(owner, method, dc.kind(), reach) ? null
                            : indexed(converter(owner, method, ConverterKind.DEFAULT, returned, List.of(), reach,
                                    null, new DataTableInput.PickleFlowTable(), dc.adapter(), dc.kind()));
        };
    }

    private Converter<C, M> converter(C owner, M method, ConverterKind kind, JvmType type, List<String> contentTypes,
                                      Reach reach, @Nullable ParameterTypeSchema parameterType,
                                      DataTableInput input, @Nullable TypeAdapter defaultAdapter,
                                      DefaultKind defaultKind) {
        return new Converter<>(owner, method, members.isStatic(method), kind, members.bridgeName(owner, method), type,
                contentTypes, reach, parameterType, input, defaultAdapter, defaultKind);
    }

    /** Keeps a converter read, so the next ones are checked against it. */
    private Converter<C, M> indexed(Converter<C, M> converter) {
        switch (converter.kind()) {
            case PARAMETER_TYPE -> {
                ParameterTypeSchema schema = converter.parameterType();
                if (schema != null) {
                    parameterTypesByPlaceholder.computeIfAbsent(schema.placeholder(), k -> new ArrayList<>())
                            .add(converter);
                }
            }
            case DATA_TABLE_TYPE -> dataTableTypesByReturn
                    .computeIfAbsent(JvmTypes.erased(converter.type()), k -> new ArrayList<>())
                    .add(converter);
            case DOC_STRING_TYPE -> {
                List<String> keys = converter.contentTypes().isEmpty() ? List.of("") : converter.contentTypes();
                for (String key : keys) {
                    docStringTypesByContentType.computeIfAbsent(key, k -> new ArrayList<>()).add(converter);
                }
            }
            case DEFAULT -> defaultsByKind.computeIfAbsent(converter.defaultKind(), k -> new ArrayList<>())
                    .add(converter);
        }
        return converter;
    }

    private boolean hasDuplicateDefault(C owner, M method, DefaultKind kind, Reach reach) {
        for (Converter<C, M> other : defaultsByKind.getOrDefault(kind, List.of())) {
            if (Reaches.overlaps(other.reach(), reach)) {
                reading.report(JvmProblem.CONVERTER_DUPLICATE, owner, method,
                        "there is one @DefaultConverter, " + overlapping(other, reach));
                return true;
            }
        }
        return false;
    }

    private boolean hasDuplicateParameterType(C owner, M method, String placeholder, Reach reach) {
        for (Converter<C, M> other : parameterTypesByPlaceholder.getOrDefault(placeholder, List.of())) {
            if (Reaches.overlaps(other.reach(), reach)) {
                reading.report(JvmProblem.CONVERTER_DUPLICATE, owner, method,
                        "parameter type " + placeholder + " is declared twice, also by " + overlapping(other, reach));
                return true;
            }
        }
        return false;
    }

    private boolean hasDuplicateDataTableType(C owner, M method, JvmType targetType, Reach reach) {
        for (Converter<C, M> other : dataTableTypesByReturn.getOrDefault(JvmTypes.erased(targetType), List.of())) {
            if (other.type().equals(targetType) && Reaches.overlaps(other.reach(), reach)) {
                reading.report(JvmProblem.CONVERTER_DUPLICATE, owner, method,
                        "two @DataTableType methods convert into " + JvmTypes.display(targetType) + ", also "
                        + overlapping(other, reach));
                return true;
            }
        }
        return false;
    }

    private boolean hasDuplicateDocStringType(C owner, M method, JvmType targetType, List<String> contentTypes,
                                              Reach reach) {
        List<String> keys = contentTypes.isEmpty() ? List.of("") : contentTypes;
        for (String key : keys) {
            for (Converter<C, M> other : docStringTypesByContentType.getOrDefault(key, List.of())) {
                if (other.type().equals(targetType) && Reaches.overlaps(other.reach(), reach)) {
                    reading.report(JvmProblem.CONVERTER_DUPLICATE, owner, method,
                            "two @DocStringType methods convert the same content type into "
                            + JvmTypes.display(targetType) + ", also " + overlapping(other, reach));
                    return true;
                }
            }
        }
        return false;
    }

    /** The converter a new one clashes with, and why: their reaches overlap. */
    private String overlapping(Converter<C, M> other, Reach reach) {
        return members.describe(other.owner(), other.method()) + " (" + Reaches.describe(other.reach())
                + "), whose reach overlaps this " + Reaches.describe(reach);
    }
}
