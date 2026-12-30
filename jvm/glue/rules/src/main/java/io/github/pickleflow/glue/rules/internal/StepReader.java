package io.github.pickleflow.glue.rules.internal;

import io.github.pickleflow.annotation.api.ComposedAnnotations;
import io.github.pickleflow.gherkin.model.step.StepType;
import io.github.pickleflow.glue.model.api.Block;
import io.github.pickleflow.glue.model.api.ClassKind;
import io.github.pickleflow.glue.model.api.Contribution;
import io.github.pickleflow.glue.model.api.Conversion;
import io.github.pickleflow.glue.model.api.Converter;
import io.github.pickleflow.glue.model.api.DocConversion;
import io.github.pickleflow.glue.model.api.GlueBackend;
import io.github.pickleflow.glue.model.api.GlueStep;
import io.github.pickleflow.glue.model.api.JvmProblem;
import io.github.pickleflow.glue.model.api.JvmType;
import io.github.pickleflow.glue.model.api.Reach;
import io.github.pickleflow.glue.model.api.TableConversion;
import io.github.pickleflow.glue.model.api.Visibility;
import io.github.pickleflow.glue.rules.GlueQueries;
import io.github.pickleflow.glue.rules.JvmTypes;
import io.github.pickleflow.glue.rules.Reaches;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import static io.github.pickleflow.glue.rules.GlueReader.PARAMETER;
import static io.github.pickleflow.glue.rules.GlueReader.PATTERN;
import static io.github.pickleflow.glue.rules.GlueReader.STEP;

/**
 * Reads the steps: {@code @Step} methods, directly or composed, and those the dialects declare; binding each capture
 * and its block to the converters its reach covers. A step bound only with converters out of its reach is kept as
 * broken, with a problem saying why.
 *
 * @param <C> what stands for a class
 * @param <M> what stands for a method
 * @param <A> what stands for an annotation
 */
public final class StepReader<C, M, A> {

    /** What a step is bound to: how each capture and its block convert. */
    private record Bound<C, M>(List<Conversion<C, M>> conversions, List<StepType.Parameter> parameters, Block block,
                               @Nullable TableConversion<C, M> table, @Nullable DocConversion<C, M> docString,
                               StepType.TableHeader header) {}

    private final Reading<C, M, A> reading;
    private final GlueMembers<C, M, A> members;
    private final WhereFilters<C, M, A> filters;
    private final StepBlocks<C, M, A> blocks;
    private final GlueBackend<C, M, A> backend;
    private final List<Converter<C, M>> allConverters;
    /** Whether a converter is package glue: else every step sees the same converters. */
    private final boolean hasPackageConverters;
    private final Map<Reach, VisibleConverters<C, M>> convertersByReach = new HashMap<>();
    private @Nullable VisibleConverters<C, M> globalConverters;
    private @Nullable VisibleConverters<C, M> everyConverter;
    private final Set<String> stepIds = new HashSet<>();
    /** Steps read with converters their reach does not cover: refused, each with a problem saying why. */
    private final List<GlueStep<C, M>> brokenSteps = new ArrayList<>();

    /**
     * @param allConverters every converter read, which steps are bound with as far as their reach goes
     */
    public StepReader(Reading<C, M, A> reading, GlueMembers<C, M, A> members, WhereFilters<C, M, A> filters,
               List<Converter<C, M>> allConverters) {
        this.reading = reading;
        this.members = members;
        this.filters = filters;
        this.blocks = new StepBlocks<>(reading, members);
        this.backend = reading.backend();
        this.allConverters = allConverters;
        this.hasPackageConverters = allConverters.stream()
                .anyMatch(c -> c.reach().visibility() == Visibility.PACKAGE);
    }

    /** The steps {@code glueTypes} declare, claiming their methods. */
    public List<GlueStep<C, M>> read(List<C> glueTypes) {
        List<GlueStep<C, M>> steps = new ArrayList<>();
        for (C type : glueTypes) {
            if (!reading.visible(type) || backend.kind(type) == ClassKind.ANNOTATION) {
                continue;
            }
            for (M method : members.declaredMethods(type)) {
                List<Map<String, Object>> collected = new ArrayList<>();
                for (A annotation : backend.annotations(method)) {
                    ComposedAnnotations.collectBindings(backend, annotation, STEP, collected);
                }
                List<Contribution.StepDeclaration> contributed = reading.contribution(type, method).steps();
                if ((collected.isEmpty() && contributed.isEmpty())
                        || !members.callable(type, method, "step")
                        || !reading.onlyOneKind(type, method)) {
                    continue;
                }
                reading.claim(method);
                for (Map<String, Object> binding : collected) {
                    if (AnnotationValues.unresolved(binding)) {
                        continue;
                    }
                    GlueStep<C, M> step = step(type, method, binding);
                    if (step != null) {
                        steps.add(step);
                    }
                }
                for (Contribution.StepDeclaration declaration : contributed) {
                    GlueStep<C, M> step = step(type, method, declaration.kind(), declaration.pattern(),
                            declaration.patternKind(), declaration.description(), declaration.deprecatedReason());
                    if (step != null) {
                        steps.add(step);
                    }
                }
            }
        }
        return steps;
    }

    /** The steps refused for converters out of their reach, as read so far. */
    public List<GlueStep<C, M>> brokenSteps() {
        return brokenSteps;
    }

    private @Nullable GlueStep<C, M> step(C owner, M method, Map<String, Object> binding) {
        String pattern = binding.get("value") instanceof String text ? text.strip() : "";
        StepType.Kind kind = AnnotationValues.enumValue(StepType.Kind.class, binding.get("kind"), StepType.Kind.ANY);
        StepType.PatternKind patternKind = AnnotationValues.enumValue(StepType.PatternKind.class,
                binding.get("patternKind"), StepType.PatternKind.EXPRESSION);
        String deprecated = binding.get("deprecated") instanceof String text ? text : "";
        String description = binding.get("description") instanceof String text ? text : "";
        return step(owner, method, kind, pattern, patternKind, description, deprecated);
    }

    private @Nullable GlueStep<C, M> step(C owner, M method, StepType.Kind kind, String rawPattern,
                                          StepType.PatternKind patternKind, String description,
                                          String rawDeprecated) {
        Reach stepReach = reading.reach(owner);
        VisibleConverters<C, M> visible = visibleConverters(stepReach);
        String pattern = rawPattern.strip();
        Bound<C, M> bound = reading.quietly(() -> bind(owner, method, kind, pattern, patternKind, visible));
        if (bound == null && hasPackageConverters) {
            // converters the step's reach does not cover may be what it needs: it is read with them, to be shown
            // for what it is, and refused
            VisibleConverters<C, M> every = everyConverter();
            Bound<C, M> outOfReach = reading.quietly(() -> bind(owner, method, kind, pattern, patternKind, every));
            if (outOfReach != null) {
                GlueStep<C, M> broken = finish(owner, method, kind, pattern, patternKind, description,
                        rawDeprecated, outOfReach, stepReach);
                if (broken != null) {
                    brokenSteps.add(broken);
                    reading.report(JvmProblem.STEP_PARAMETER_UNCONVERTIBLE, owner, method,
                            "it needs " + outOfReachConverters(broken) + ", which reaches none of the features it "
                            + "reaches");
                }
                return null;
            }
        }
        if (bound == null) {
            // read again, to report why it cannot be bound
            bind(owner, method, kind, pattern, patternKind, visible);
            return null;
        }
        return finish(owner, method, kind, pattern, patternKind, description, rawDeprecated, bound, stepReach);
    }

    /**
     * Binds a step's captures and block with the converters given, reporting why it cannot be; changes nothing
     * else, so it can be tried quietly.
     */
    private @Nullable Bound<C, M> bind(C owner, M method, StepType.Kind kind, String pattern,
                                       StepType.PatternKind patternKind, VisibleConverters<C, M> visible) {
        if (pattern.isEmpty()) {
            reading.report(JvmProblem.STEP_PATTERN_MISSING, owner, method, "a step definition needs a pattern",
                    Map.of(PATTERN, pattern));
            return null;
        }
        List<String> captures;
        try {
            captures = visible.notation().captures(new StepType("probe", kind, pattern, patternKind, List.of(),
                    StepType.Argument.ANY, "", ""));
        } catch (IllegalArgumentException e) {
            reading.report(JvmProblem.STEP_PATTERN_INVALID, owner, method,
                    "the pattern \"" + pattern + "\" cannot be read: " + e.getMessage(), Map.of(PATTERN, pattern));
            return null;
        }
        List<JvmType> params = backend.parameterTypes(method);
        if (params.size() != captures.size() && params.size() != captures.size() + 1) {
            reading.report(JvmProblem.STEP_PARAMETER_COUNT, owner, method,
                    "it takes " + params.size() + (params.size() == 1 ? " parameter" : " parameters") + ", but \""
                    + pattern + "\" captures " + captures.size() + ": it should take " + captures.size() + ", or "
                    + (captures.size() + 1) + " with a table or DocString", Map.of(PATTERN, pattern));
            return null;
        }
        List<Conversion<C, M>> conversions = new ArrayList<>(captures.size());
        List<StepType.Parameter> stepParameters = new ArrayList<>(params.size());
        for (int i = 0; i < captures.size(); i++) {
            JvmType paramType = params.get(i);
            String paramName = members.parameterName(method, i);
            Conversion<C, M> conversion = CaptureConversions.of(captures.get(i), paramType, i, visible);
            if (conversion == null) {
                reading.report(JvmProblem.STEP_PARAMETER_UNCONVERTIBLE, owner, method,
                        "parameter '" + paramName + "' is " + JvmTypes.display(paramType) + ", which "
                        + (captures.get(i).isEmpty() ? "a regular expression group (a String)" : captures.get(i))
                        + " cannot become without a @DefaultConverter"
                        + (visible.defaults().parameter() != null
                                ? ": a default converter of step captures converts only anonymous ones, such as {}"
                                : ""), Map.of(PARAMETER, paramName));
                return null;
            }
            conversions.add(conversion);
            stepParameters.add(StepType.Parameter.of(paramName, JvmTypes.simple(paramType)));
        }
        Block block = Block.NONE;
        TableConversion<C, M> table = null;
        DocConversion<C, M> docString = null;
        StepType.TableHeader header = StepType.TableHeader.NONE;
        if (params.size() == captures.size() + 1) {
            int last = params.size() - 1;
            StepBlocks.Resolution<C, M> resolved = blocks.resolve(owner, method, last, pattern, visible);
            if (resolved == null) {
                return null;
            }
            block = resolved.block();
            table = resolved.table();
            docString = resolved.docString();
            stepParameters.add(StepType.Parameter.of(members.parameterName(method, last),
                    JvmTypes.simple(params.get(last))));
            // a header names what a converter makes records of; a DataTable or an adapted table has none
            if (table != null && (table.converter() != null || table.defaultConverter() != null)) {
                header = blocks.tableHeader(params.get(last), table.transpose());
            }
        }
        return new Bound<>(conversions, stepParameters, block, table, docString, header);
    }

    /** Makes a bound step: its filter, bridge and id. */
    private @Nullable GlueStep<C, M> finish(C owner, M method, StepType.Kind kind, String pattern,
                                            StepType.PatternKind patternKind, String description,
                                            String rawDeprecated, Bound<C, M> bound, Reach stepReach) {
        String deprecated = rawDeprecated;
        if (deprecated.isEmpty() && members.annotation(method, ComposedAnnotations.DEPRECATED) != null) {
            deprecated = "Deprecated";
        }
        StepType.Argument argument = switch (bound.block()) {
            case NONE -> StepType.Argument.NONE;
            case DATA_TABLE -> StepType.Argument.DATA_TABLE;
            case DOC_STRING -> StepType.Argument.DOC_STRING;
            case ANY -> StepType.Argument.ANY;
        };
        WhereFilters.Filter filter = filters.filter(owner, method);
        if (filter.failed()) {
            return null;
        }
        String bridgeMethod = members.bridgeName(owner, method);
        try {
            StepType stepType = new StepType(stepId(owner, method), kind, pattern, patternKind, bound.parameters(),
                    argument, description, deprecated, filter.where(), bound.header());
            return new GlueStep<>(owner, method, members.isStatic(method), stepType, bound.conversions(),
                    bound.block(), bound.table(), bound.docString(), bridgeMethod, filter.data(), stepReach);
        } catch (IllegalArgumentException e) {
            reading.report(JvmProblem.STEP_DEFINITION_INVALID, owner, method, String.valueOf(e.getMessage()));
            return null;
        }
    }

    /** The converters a step of {@code stepReach} may be bound to: all of them unless some is package glue. */
    private VisibleConverters<C, M> visibleConverters(Reach stepReach) {
        if (!hasPackageConverters) {
            VisibleConverters<C, M> global = globalConverters;
            if (global == null) {
                global = VisibleConverters.covering(stepReach, allConverters);
                globalConverters = global;
            }
            return global;
        }
        return convertersByReach.computeIfAbsent(stepReach,
                reach -> VisibleConverters.covering(reach, allConverters));
    }

    /** Every converter, whatever its reach: what a step could be bound to if its glue reached further. */
    private VisibleConverters<C, M> everyConverter() {
        VisibleConverters<C, M> every = everyConverter;
        if (every == null) {
            every = VisibleConverters.of(allConverters, converter -> true);
            everyConverter = every;
        }
        return every;
    }

    /** The converters a step is bound to that do not cover its reach, as {@code Owner.method}s. */
    private String outOfReachConverters(GlueStep<C, M> step) {
        Set<String> names = new LinkedHashSet<>();
        for (Converter<C, M> converter : GlueQueries.converters(step)) {
            if (!Reaches.covers(converter.reach(), step.reach())) {
                names.add(members.describe(converter.owner(), converter.method()) + " ("
                        + converter.reach().visibility().name().toLowerCase(Locale.ROOT)
                        + " glue of " + converter.reach().packageName() + ")");
            }
        }
        return String.join(" and ", names);
    }

    /** {@code owner#method}, then {@code owner#method#2} and on for the next bindings of the name in the class. */
    private String stepId(C owner, M method) {
        String base = backend.binaryName(owner) + "#" + backend.name(method);
        String id = base;
        for (int suffix = 2; !stepIds.add(id); suffix++) {
            id = base + "#" + suffix;
        }
        return id;
    }
}
