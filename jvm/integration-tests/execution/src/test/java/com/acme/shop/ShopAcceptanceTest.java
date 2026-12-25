package com.acme.shop;

import com.acme.shop.support.RunRecorder;
import com.acme.shop.support.ShoppingSession;
import com.acme.shop.support.SimpleObjectContainer;
import io.github.pickleflow.platform.api.Completed;
import io.github.pickleflow.platform.api.Content;
import io.github.pickleflow.platform.api.Descriptor;
import io.github.pickleflow.platform.api.Event;
import io.github.pickleflow.platform.api.Published;
import io.github.pickleflow.platform.api.Result;
import io.github.pickleflow.platform.api.Status;
import io.github.pickleflow.platform.runtime.DefaultEngine;
import io.github.pickleflow.platform.runtime.Launcher;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

class ShopAcceptanceTest {

    @Test
    void fullRunExercisesLifecycleParallelismRetryConversionsDialectsAndPackageGlue() {
        RunRecorder recorder = new RunRecorder();
        SimpleObjectContainer objects = new SimpleObjectContainer()
                .register("run", RunRecorder.class, () -> recorder)
                .register("scenario", ShoppingSession.class, () -> new ShoppingSession(recorder));
        DefaultEngine engine = new DefaultEngine(4, Clock.systemUTC());
        List<Event> events = new CopyOnWriteArrayList<>();

        Result result = Launcher.builder(engine, objects)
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
        Assertions.assertThat(events).as("a step's glue publishes through the Publisher injected into it")
                .anyMatch(event -> event instanceof Published published
                        && published.node().descriptor().kind() == Descriptor.Kind.STEP
                        && published.type().equals(Published.LOG)
                        && new Content("text/plain", new Content.Text("tenant acme")).equals(published.content()));
    }

    @Test
    void selectRunsOnlyMatchingScenarios() {
        RunRecorder recorder = new RunRecorder();
        SimpleObjectContainer objects = new SimpleObjectContainer()
                .register("run", RunRecorder.class, () -> recorder)
                .register("scenario", ShoppingSession.class, () -> new ShoppingSession(recorder));
        DefaultEngine engine = new DefaultEngine(2, Clock.systemUTC());

        Result result = Launcher.builder(engine, objects)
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
}
