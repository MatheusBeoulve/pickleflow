package com.acme.shop;

import com.acme.shop.support.RunRecorder;
import com.acme.shop.support.ShoppingSession;
import com.acme.shop.support.SimpleObjectContainer;
import io.github.pickleflow.platform.api.Completed;
import io.github.pickleflow.platform.api.Descriptor;
import io.github.pickleflow.platform.api.Result;
import io.github.pickleflow.platform.api.Status;
import io.github.pickleflow.platform.runtime.DefaultEngine;
import io.github.pickleflow.platform.runtime.Launcher;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.time.Clock;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Runs features/kinds/input-kinds.feature through the code the indexer generated for its glue: each step records the
 * value its bridge passed it, so every kind of input the bridges convert is checked by what arrives.
 */
class GeneratedInputKindsTest {

    @Test
    void everyKindOfInputArrivesConvertedAsTheGlueDeclaresIt() {
        RunRecorder recorder = new RunRecorder();
        SimpleObjectContainer objects = new SimpleObjectContainer()
                .register("run", RunRecorder.class, () -> recorder)
                .register("scenario", ShoppingSession.class, () -> new ShoppingSession(recorder));

        List<String> failures = new CopyOnWriteArrayList<>();
        Result result = Launcher.builder(new DefaultEngine(1, Clock.systemUTC()), objects)
                .discover(GeneratedInputKindsTest.class.getClassLoader())
                .select(node -> node.descriptor().name().startsWith("Input kind:"))
                .listener(event -> {
                    if (event instanceof Completed completed && completed.result().status() == Status.FAILED
                            && completed.node().descriptor().kind() == Descriptor.Kind.STEP) {
                        failures.add(completed.node().descriptor().name() + ": " + stackTrace(completed.result().failure()));
                    }
                })
                .build()
                .run();

        assertThat(failures).as("steps that failed").isEmpty();
        assertThat(result.status()).isEqualTo(Status.PASSED);
        List<String> kinds = recorder.events().stream()
                .filter(event -> event.startsWith("kinds:") && !event.startsWith("kinds:around"))
                .toList();
        assertThat(kinds).containsExactly(
                "kinds:integers:7|-12|300000|9000000000|123456789012345678901234567890",
                "kinds:boxed-integers:8|-13|400000|9100000000",
                "kinds:widened-integers:9|-14|500000",
                "kinds:decimals:1.5|-2.25|3.14159265358979323846",
                "kinds:boxed-decimals:4.5|-5.75|6.5",
                "kinds:flags:true|false",
                "kinds:text:quoted text|bare-word",
                "kinds:grade:B+",
                "kinds:share:42",
                "kinds:boxed-share:7",
                "kinds:wait:PT30S",
                "kinds:note:null:plain text/on two lines",
                "kinds:markdown:# Title",
                "kinds:payload:{yaml=key: value}",
                "kinds:raw-table:[[a, b], [1, 2]]",
                "kinds:books:[Book[title=Dune, pages=412], Book[title=Emma, pages=474]]",
                "kinds:shelves:[Shelf[name=north, rows=3], Shelf[name=south, rows=5]]",
                "kinds:settings:{level=9, mode=fast}");
        assertThat(recorder.events())
                .as("the package's arounds wrap its own scenarios and each of their steps, and no others")
                .filteredOn(event -> event.startsWith("kinds:around-scenario:"))
                .hasSize(4)
                .allMatch(event -> event.startsWith("kinds:around-scenario:Input kind:"));
        assertThat(recorder.events()).filteredOn("kinds:around-step"::equals).hasSize(18);
    }

    private static String stackTrace(@Nullable Throwable failure) {
        StringWriter trace = new StringWriter();
        if (failure != null) {
            failure.printStackTrace(new PrintWriter(trace));
        }
        return trace.toString();
    }
}
