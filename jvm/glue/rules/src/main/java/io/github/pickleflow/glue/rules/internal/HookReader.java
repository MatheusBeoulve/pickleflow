package io.github.pickleflow.glue.rules.internal;

import io.github.pickleflow.annotation.api.ComposedAnnotations;
import io.github.pickleflow.gherkin.model.query.Queries;
import io.github.pickleflow.gherkin.model.query.QuerySyntaxException;
import io.github.pickleflow.glue.model.api.ClassKind;
import io.github.pickleflow.glue.model.api.Contribution;
import io.github.pickleflow.glue.model.api.GlueBackend;
import io.github.pickleflow.glue.model.api.Hook;
import io.github.pickleflow.glue.model.api.HookParameter;
import io.github.pickleflow.glue.model.api.HookPhase;
import io.github.pickleflow.glue.model.api.JvmProblem;
import io.github.pickleflow.glue.model.api.JvmType;
import io.github.pickleflow.glue.model.api.Observer;
import io.github.pickleflow.glue.rules.JvmTypes;
import io.github.pickleflow.platform.api.GlueFilter;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static io.github.pickleflow.glue.rules.GlueReader.ANNOTATION;
import static io.github.pickleflow.glue.rules.GlueReader.AROUND;
import static io.github.pickleflow.glue.rules.GlueReader.EVENT;
import static io.github.pickleflow.glue.rules.GlueReader.EXECUTION;
import static io.github.pickleflow.glue.rules.GlueReader.OBSERVER;
import static io.github.pickleflow.glue.rules.GlueReader.RUN;
import static io.github.pickleflow.glue.rules.GlueReader.SCOPE;
import static io.github.pickleflow.glue.rules.GlueReader.SCOPES;

/**
 * Reads the glue that wraps or watches a run: {@code @Around} methods and the hooks the dialects declare, and
 * {@code @Observer} methods.
 *
 * @param <C> what stands for a class
 * @param <M> what stands for a method
 * @param <A> what stands for an annotation
 */
public final class HookReader<C, M, A> {

    private final Reading<C, M, A> reading;
    private final GlueMembers<C, M, A> members;
    private final WhereFilters<C, M, A> filters;
    private final GlueBackend<C, M, A> backend;

    public HookReader(Reading<C, M, A> reading, GlueMembers<C, M, A> members, WhereFilters<C, M, A> filters) {
        this.reading = reading;
        this.members = members;
        this.filters = filters;
        this.backend = reading.backend();
    }

    /** The arounds and hooks {@code glueTypes} declare, claiming their methods. */
    public List<Hook<C, M>> readHooks(List<C> glueTypes) {
        List<Hook<C, M>> hooks = new ArrayList<>();
        for (C type : glueTypes) {
            if (!reading.visible(type) || backend.kind(type) == ClassKind.ANNOTATION) {
                continue;
            }
            for (M method : members.declaredMethods(type)) {
                List<Map<String, Object>> collected = new ArrayList<>();
                for (A annotation : backend.annotations(method)) {
                    ComposedAnnotations.collectBindings(backend, annotation, AROUND, collected);
                }
                List<Contribution.HookDeclaration> contributed = reading.contribution(type, method).hooks();
                if ((collected.isEmpty() && contributed.isEmpty())
                        || !members.callable(type, method, "around")
                        || !reading.onlyOneKind(type, method)) {
                    continue;
                }
                reading.claim(method);
                for (Map<String, Object> binding : collected) {
                    if (AnnotationValues.unresolved(binding)) {
                        continue;
                    }
                    Hook<C, M> around = around(type, method, binding);
                    if (around != null) {
                        hooks.add(around);
                    }
                }
                for (Contribution.HookDeclaration declaration : contributed) {
                    Hook<C, M> hook = hook(type, method, declaration);
                    if (hook != null) {
                        hooks.add(hook);
                    }
                }
            }
        }
        return hooks;
    }

    private @Nullable Hook<C, M> around(C owner, M method, Map<String, Object> binding) {
        String scope = binding.get("scope") instanceof String text ? text.strip() : "";
        if (!knownScope(owner, method, scope)) {
            return null;
        }
        List<JvmType> params = backend.parameterTypes(method);
        if (params.size() != 1 || !JvmTypes.is(params.get(0), EXECUTION)) {
            reading.report(JvmProblem.HOOK_PARAMETERS_INVALID, owner, method,
                    "an around method takes the wrapped run, an " + EXECUTION);
            return null;
        }
        int order = binding.get("order") instanceof Integer number ? number : 0;
        return buildHook(owner, method, scope, HookPhase.AROUND, order, "", new HookParameter.ExecutionParameter());
    }

    private @Nullable Hook<C, M> hook(C owner, M method, Contribution.HookDeclaration declaration) {
        String scope = declaration.scope().strip();
        if (!knownScope(owner, method, scope)) {
            return null;
        }
        return buildHook(owner, method, scope, declaration.phase(), declaration.order(), declaration.tagExpression(),
                declaration.parameter());
    }

    /** Whether a node opens {@code scope}, reporting it when none does. */
    private boolean knownScope(C owner, M method, String scope) {
        if (SCOPES.contains(scope)) {
            return true;
        }
        reading.report(JvmProblem.HOOK_SCOPE_UNKNOWN, owner, method,
                "no node opens the scope '" + scope + "'; the scopes are run, feature, rule, scenario and step",
                Map.of(SCOPE, scope));
        return false;
    }

    private @Nullable Hook<C, M> buildHook(C owner, M method, String scope, HookPhase phase, int order,
                                           String tagExpression, HookParameter parameter) {
        if (scope.equals(RUN)) {
            A where = filters.firstWhere(backend.annotations(method));
            if (where != null) {
                reading.report(JvmProblem.FILTER_NOT_APPLICABLE, owner, method,
                        "a run around wraps the whole run: @Where does not apply to it",
                        Map.of(ANNOTATION, backend.annotationName(where)));
                return null;
            }
            if (!tagExpression.isBlank()) {
                reading.report(JvmProblem.FILTER_NOT_APPLICABLE, owner, method,
                        "a run hook wraps the whole run: a tag expression does not apply to it");
                return null;
            }
            return new Hook<>(owner, method, members.isStatic(method), scope, order,
                    members.bridgeName(owner, method), GlueFilter.NONE, reading.reach(owner), phase, parameter);
        }
        WhereFilters.Filter filter = filters.filter(owner, method);
        if (filter.failed()) {
            return null;
        }
        GlueFilter data = filter.data();
        if (!tagExpression.isBlank()) {
            try {
                Queries.parse(tagExpression);
            } catch (QuerySyntaxException e) {
                reading.report(JvmProblem.TAG_EXPRESSION_INVALID, owner, method,
                        "tag expression \"" + tagExpression + "\" cannot be read: " + e.getMessage());
                return null;
            }
            List<String> queries = new ArrayList<>(data.queries());
            queries.add(tagExpression);
            data = new GlueFilter(queries, data.conditions());
        }
        return new Hook<>(owner, method, members.isStatic(method), scope, order, members.bridgeName(owner, method),
                data, reading.reach(owner), phase, parameter);
    }

    /** The observers {@code glueTypes} declare, claiming their methods. */
    public List<Observer<C, M>> readObservers(List<C> glueTypes) {
        List<Observer<C, M>> observers = new ArrayList<>();
        for (C type : glueTypes) {
            if (!reading.visible(type) || backend.kind(type) == ClassKind.ANNOTATION) {
                continue;
            }
            for (M method : members.declaredMethods(type)) {
                A observer = members.annotation(method, OBSERVER);
                if (observer == null || !members.callable(type, method, "observer")
                        || !reading.onlyOneKind(type, method)) {
                    continue;
                }
                reading.claim(method);
                Map<String, Object> values = backend.annotationValues(observer);
                if (AnnotationValues.unresolved(values)) {
                    continue;
                }
                Observer<C, M> read = observer(type, method, values);
                if (read != null) {
                    observers.add(read);
                }
            }
        }
        return observers;
    }

    private @Nullable Observer<C, M> observer(C owner, M method, Map<String, Object> values) {
        List<JvmType> params = backend.parameterTypes(method);
        if (params.size() != 1 || params.get(0).kind() != JvmType.Kind.CLASS) {
            reading.report(JvmProblem.OBSERVER_PARAMETER_INVALID, owner, method,
                    "an observer method takes the event it observes: an " + EVENT + ", or a type of one");
            return null;
        }
        JvmType param = params.get(0);
        if (!members.isAssignableTo(param.name(), EVENT) && !members.isAssignableTo(EVENT, param.name())
                && !param.name().equals("java.lang.Object")) {
            reading.report(JvmProblem.OBSERVER_PARAMETER_INVALID, owner, method,
                    "an observer method takes the event it observes: an " + EVENT + ", or a type of one");
            return null;
        }
        A where = filters.firstWhere(backend.annotations(method));
        if (where != null) {
            reading.report(JvmProblem.FILTER_NOT_APPLICABLE, owner, method,
                    "an observer sees the whole run: @Where does not apply to it",
                    Map.of(ANNOTATION, backend.annotationName(where)));
            return null;
        }
        int order = values.get("order") instanceof Integer number ? number : 0;
        return new Observer<>(owner, method, members.isStatic(method), param, order,
                members.bridgeName(owner, method), reading.reach(owner));
    }
}
