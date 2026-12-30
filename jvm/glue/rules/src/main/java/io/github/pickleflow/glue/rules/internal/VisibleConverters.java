package io.github.pickleflow.glue.rules.internal;

import io.github.pickleflow.gherkin.model.step.ParameterTypeSchema;
import io.github.pickleflow.gherkin.model.step.StepMatcher;
import io.github.pickleflow.glue.model.api.Converter;
import io.github.pickleflow.glue.model.api.DefaultKind;
import io.github.pickleflow.glue.model.api.Reach;
import io.github.pickleflow.glue.rules.JvmTypes;
import io.github.pickleflow.glue.rules.Reaches;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

/**
 * The converters a step may be bound to, looked up as binding does: the first of each kind wins.
 *
 * @param visibleConverters every one of them
 * @param byPlaceholder     the parameter types, by placeholder
 * @param tableByReturn     the table converters, by the erased type they make
 * @param docsByReturn      the DocString converters, by the erased type they make
 * @param parameterTypes    the built-in parameter types, then these, a placeholder declared once
 * @param defaults          the default converters
 * @param notation          how step patterns are read with these parameter types
 * @param <C>               what stands for a class
 * @param <M>               what stands for a method
 */
record VisibleConverters<C, M>(List<Converter<C, M>> visibleConverters,
                               Map<String, Converter<C, M>> byPlaceholder,
                               Map<String, Converter<C, M>> tableByReturn,
                               Map<String, List<Converter<C, M>>> docsByReturn,
                               List<ParameterTypeSchema> parameterTypes, Defaults<C, M> defaults,
                               StepMatcher.Notation notation) {

    /** The first default converter of each kind. */
    record Defaults<C, M>(@Nullable Converter<C, M> any, @Nullable Converter<C, M> parameter,
                          @Nullable Converter<C, M> tableEntry, @Nullable Converter<C, M> tableCell) {

        /**
         * @param anonymous whether the capture is anonymous, which only a default of {@link DefaultKind#PARAMETER}
         *                  converts, as Cucumber's default parameter transformer converts only those
         */
        @Nullable Converter<C, M> forCapture(boolean anonymous) {
            return anonymous && parameter != null ? parameter : any;
        }

        @Nullable Converter<C, M> forDocString() {
            return any;
        }
    }

    /** The converters whose reach covers {@code stepReach}. */
    static <C, M> VisibleConverters<C, M> covering(Reach stepReach, List<Converter<C, M>> allConverters) {
        return of(allConverters, converter -> Reaches.covers(converter.reach(), stepReach));
    }

    /** The converters {@code serves} accepts. */
    static <C, M> VisibleConverters<C, M> of(List<Converter<C, M>> allConverters,
                                             Predicate<Converter<C, M>> serves) {
        List<Converter<C, M>> visibleConverters = new ArrayList<>();
        Map<String, Converter<C, M>> byPlaceholder = new HashMap<>();
        Map<String, Converter<C, M>> tableByReturn = new HashMap<>();
        Map<String, List<Converter<C, M>>> docsByReturn = new HashMap<>();
        Map<String, ParameterTypeSchema> visibleParameterTypes = new LinkedHashMap<>();
        for (ParameterTypeSchema builtIn : ParameterTypeSchema.defaults()) {
            visibleParameterTypes.put(builtIn.placeholder(), builtIn);
        }
        Converter<C, M> anyDefault = null;
        Converter<C, M> parameterDefault = null;
        Converter<C, M> tableEntryDefault = null;
        Converter<C, M> tableCellDefault = null;
        for (Converter<C, M> converter : allConverters) {
            if (!serves.test(converter)) {
                continue;
            }
            visibleConverters.add(converter);
            switch (converter.kind()) {
                case PARAMETER_TYPE -> {
                    ParameterTypeSchema schema = converter.parameterType();
                    if (schema != null) {
                        byPlaceholder.put(schema.placeholder(), converter);
                        visibleParameterTypes.put(schema.placeholder(), schema);
                    }
                }
                case DATA_TABLE_TYPE -> tableByReturn.putIfAbsent(JvmTypes.erased(converter.type()), converter);
                case DOC_STRING_TYPE -> docsByReturn
                        .computeIfAbsent(JvmTypes.erased(converter.type()), k -> new ArrayList<>())
                        .add(converter);
                case DEFAULT -> {
                    switch (converter.defaultKind()) {
                        case ANY -> anyDefault = anyDefault == null ? converter : anyDefault;
                        case PARAMETER -> parameterDefault = parameterDefault == null ? converter : parameterDefault;
                        case TABLE_ENTRY -> tableEntryDefault = tableEntryDefault == null
                                ? converter : tableEntryDefault;
                        case TABLE_CELL -> tableCellDefault = tableCellDefault == null ? converter : tableCellDefault;
                    }
                }
            }
        }
        Defaults<C, M> defaults = new Defaults<>(anyDefault, parameterDefault, tableEntryDefault, tableCellDefault);
        List<ParameterTypeSchema> parameterTypes = List.copyOf(visibleParameterTypes.values());
        return new VisibleConverters<>(List.copyOf(visibleConverters), Map.copyOf(byPlaceholder), tableByReturn,
                docsByReturn, parameterTypes, defaults, StepMatcher.notation(parameterTypes));
    }
}
