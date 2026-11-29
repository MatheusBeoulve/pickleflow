package io.pickleflow.platform;

import io.pickleflow.gherkin.model.query.QueryExpression;
import io.pickleflow.gherkin.model.step.ParameterType;
import io.pickleflow.gherkin.model.step.StepType;
import io.pickleflow.injection.api.ObjectFactory;
import io.pickleflow.platform.api.Context;
import io.pickleflow.platform.api.EventSource;
import io.pickleflow.platform.api.Invocation;
import io.pickleflow.platform.api.Middleware;
import io.pickleflow.platform.api.Suite;
import io.pickleflow.processor.api.Around;
import io.pickleflow.processor.api.GlueDefinition;
import io.pickleflow.processor.api.GlueProvider;
import io.pickleflow.processor.api.Group;
import io.pickleflow.processor.api.ScopeTarget;
import org.jspecify.annotations.Nullable;

import java.lang.annotation.Annotation;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * Hand-written glue for tests: {@link GlueDefinition} data plus the wiring generated glue does itself (glue classes
 * registered in each scenario scope, {@code @Around}-like methods applied to the nodes of their scope).
 */
final class TestGlue {

    /** An {@code @Around} method: runs around {@code next} in the scope of {@code target}. */
    @FunctionalInterface
    interface ScopedAround {
        void invoke(Context context, ScopeTarget target, Invocation next) throws Throwable;
    }

    private record Wiring(Around.Scope scope, int order, @Nullable QueryExpression where, ScopedAround around) {}

    private final GlueDefinition.Builder data = GlueDefinition.builder();
    private final Map<Class<?>, @Nullable Function<ObjectFactory, ?>> glueClasses = new LinkedHashMap<>();
    private final List<Wiring> arounds = new ArrayList<>();

    private TestGlue() {}

    static TestGlue builder() {
        return new TestGlue();
    }

    TestGlue parameterType(ParameterType parameterType) {
        data.parameterType(parameterType);
        return this;
    }

    TestGlue groupTag(Class<? extends Annotation> type, String tagName, String groupName, Group.Strategy strategy,
                      int concurrency) {
        data.groupTag(type, tagName, groupName, strategy, concurrency);
        return this;
    }

    TestGlue groupTag(Class<? extends Annotation> type, String tagName, List<String> aliases, String groupName,
                      Group.Strategy strategy, int concurrency) {
        data.groupTag(type, tagName, aliases, groupName, strategy, concurrency);
        return this;
    }

    TestGlue step(StepType stepType, GlueDefinition.StepInvoker invoker) {
        data.step(stepType, invoker);
        return this;
    }

    TestGlue step(StepType stepType, QueryExpression where, GlueDefinition.StepInvoker invoker) {
        data.step(stepType, where, invoker);
        return this;
    }

    TestGlue glue(Class<?>... types) {
        for (Class<?> type : types) {
            glueClasses.put(type, null);
        }
        return this;
    }

    <T> TestGlue glue(Class<T> type, Function<ObjectFactory, T> factory) {
        glueClasses.put(type, factory);
        return this;
    }

    TestGlue around(Around.Scope scope, int order, ScopedAround around) {
        arounds.add(new Wiring(scope, order, null, around));
        return this;
    }

    TestGlue around(Around.Scope scope, int order, QueryExpression where, ScopedAround around) {
        arounds.add(new Wiring(scope, order, where, around));
        return this;
    }

    GlueProvider build() {
        GlueDefinition definition = data.build();
        Map<Class<?>, @Nullable Function<ObjectFactory, ?>> classes = new LinkedHashMap<>(glueClasses);
        List<Wiring> wirings = List.copyOf(arounds);
        return new GlueProvider() {
            @Override
            public GlueDefinition definition() {
                return definition;
            }

            @Override
            public Suite wire(Around.Scope scope, Suite suite, ScopeTarget target) {
                Suite wired = suite;
                if (scope == Around.Scope.SCENARIO && !classes.isEmpty()) {
                    wired = wired.around(Integer.MIN_VALUE + 1, (ctx, next) -> {
                        classes.forEach((type, factory) -> register(ctx.objects(), type, factory));
                        next.proceed(ctx);
                    });
                }
                for (Wiring wiring : wirings) {
                    QueryExpression where = wiring.where();
                    if (wiring.scope() != scope || (where != null && !target.matches(where))) {
                        continue;
                    }
                    Middleware middleware = (ctx, next) -> wiring.around().invoke(ctx, target, next);
                    wired = switch (scope) {
                        case WORKER -> wired.aroundWorker(wiring.order(), middleware);
                        case STEP -> wired.aroundEach(wiring.order(), middleware);
                        case SUITE, FEATURE, GROUP, SCENARIO -> wired.around(wiring.order(), middleware);
                    };
                }
                return wired;
            }

            @Override
            public void subscribe(EventSource events, ObjectFactory objects) {
            }
        };
    }

    private static <T> void register(ObjectFactory objects, Class<T> type, @Nullable Function<ObjectFactory, ?> factory) {
        if (factory == null) {
            objects.register(type);
        } else {
            objects.registerFactory(type, scope -> type.cast(factory.apply(scope)));
        }
    }
}
