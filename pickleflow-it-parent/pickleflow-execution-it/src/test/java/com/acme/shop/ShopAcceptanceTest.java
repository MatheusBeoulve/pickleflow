package com.acme.shop;

import com.acme.shop.support.RunRecorder;
import com.acme.shop.support.ShoppingSession;
import com.acme.shop.support.SimpleExpressionEngine;
import com.acme.shop.support.SimpleObjectContainer;
import io.pickleflow.expression.api.ExpressionContext;
import io.pickleflow.gherkin.model.ValueSyntax;
import io.pickleflow.gherkin.value.DefaultInterpolator;
import io.pickleflow.platform.api.Completed;
import io.pickleflow.platform.api.Descriptor;
import io.pickleflow.platform.api.Event;
import io.pickleflow.platform.api.Result;
import io.pickleflow.platform.api.Status;
import io.pickleflow.runtime.DefaultEngine;
import io.pickleflow.runtime.InterpolatingResolvers;
import io.pickleflow.runtime.Launcher;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;

class ShopAcceptanceTest {

    @Test
    void fullRunExercisesLifecycleParallelismRetryConversionsDialectsAndPackageGlue() {
        RunRecorder recorder = new RunRecorder();
        SimpleObjectContainer objects = new SimpleObjectContainer()
                .register("run", RunRecorder.class, () -> recorder)
                .register("scenario", ShoppingSession.class, () -> new ShoppingSession(recorder));
        DefaultInterpolator interpolator = DefaultInterpolator.of(ValueSyntax.DEFAULT, new SimpleExpressionEngine());
        InterpolatingResolvers resolvers = new InterpolatingResolvers(interpolator, context(Map.of()));
        DefaultEngine engine = new DefaultEngine(resolvers, 4, Clock.systemUTC());
        List<Event> events = new CopyOnWriteArrayList<>();

        Result result = Launcher.builder(engine, objects, resolvers)
                .discover(ShopAcceptanceTest.class.getClassLoader())
                .parallelism(4)
                .listener(events::add)
                .build()
                .run();

        Assertions.assertThat(result.status()).isEqualTo(Status.PASSED);
        Assertions.assertThat(recorder.runClosed()).isTrue();
        Assertions.assertThat(recorder.closedSessions()).isGreaterThanOrEqualTo(10);

        List<String> recorded = recorder.events();
        Assertions.assertThat(recorded).containsSubsequence(
                "around:run:1:before",
                "around:run:2:before",
                "around:run:2:after",
                "around:run:1:after"
        );
        Assertions.assertThat(recorded).contains(
                "around:feature:Store Checkout Lifecycle",
                "around:rule:Parallel Isolation and Concurrency Rules",
                "around:smoke:Primary shopper cart stays isolated",
                "gateway:attempt:1",
                "gateway:attempt:2",
                "checked-out:acme",
                "env:prod",
                "env:dev",
                "pkg:PAY:$120:usd-settlement:PAY:{\"currency\":\"USD\"}",
                "pkg:REFUND:EUR-75:eur-refund:REFUND:{\"currency\":\"EUR\"}"
        );
        Assertions.assertThat(recorded).doesNotContain("around:smoke:Settle USD payment");
        Assertions.assertThat(recorded).anyMatch(item -> item.startsWith("observer:scenario:") && item.endsWith(":PASSED"));

        Assertions.assertThat(recorder.maxActiveWriters()).isEqualTo(1);
        Assertions.assertThat(recorder.maxActiveBrowsers()).isBetween(1, 2);

        Assertions.assertThat(events).anyMatch(event -> event instanceof Completed completed
                && completed.node().descriptor().kind() == Descriptor.Kind.RUN
                && completed.result().status() == Status.PASSED);
    }

    @Test
    void selectRunsOnlyMatchingScenarios() {
        RunRecorder recorder = new RunRecorder();
        SimpleObjectContainer objects = new SimpleObjectContainer()
                .register("run", RunRecorder.class, () -> recorder)
                .register("scenario", ShoppingSession.class, () -> new ShoppingSession(recorder));
        DefaultInterpolator interpolator = DefaultInterpolator.of(ValueSyntax.DEFAULT, new SimpleExpressionEngine());
        InterpolatingResolvers resolvers = new InterpolatingResolvers(interpolator, context(Map.of()));
        DefaultEngine engine = new DefaultEngine(resolvers, 2, Clock.systemUTC());

        Result result = Launcher.builder(engine, objects, resolvers)
                .discover(ShopAcceptanceTest.class.getClassLoader())
                .select(node -> node.descriptor().name().contains("Settle EUR refund"))
                .build()
                .run();

        Assertions.assertThat(result.status()).isEqualTo(Status.PASSED);
        Assertions.assertThat(recorder.runClosed()).isTrue();
        Assertions.assertThat(recorder.events()).contains("pkg:REFUND:EUR-75:eur-refund:REFUND:{\"currency\":\"EUR\"}");
        Assertions.assertThat(recorder.events()).doesNotContain(
                "env:prod",
                "pkg:PAY:$120:usd-settlement:PAY:{\"currency\":\"USD\"}"
        );
    }

    private static ExpressionContext context(Map<String, Object> variables) {
        return new ExpressionContext() {
            @Override
            public Optional<Object> variable(String name) {
                return Optional.ofNullable(variables.get(name));
            }

            @Override
            public Optional<Object> bean(String name) {
                return Optional.empty();
            }

            @Override
            public boolean restricted() {
                return false;
            }
        };
    }
}
