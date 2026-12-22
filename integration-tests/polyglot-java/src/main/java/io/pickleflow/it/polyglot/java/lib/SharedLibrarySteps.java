package io.pickleflow.it.polyglot.java.lib;

import io.pickleflow.glue.annotation.api.Given;
import io.pickleflow.glue.annotation.api.Glue;
import io.pickleflow.glue.annotation.api.ParameterType;
import io.pickleflow.glue.annotation.api.Then;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Reusable library glue indexed into {@code META-INF/jandex.idx} without {@code javac} annotation processing.
 */
@Glue(visibility = Glue.Visibility.LIBRARY)
public class SharedLibrarySteps {

    private static final List<String> LOG = Collections.synchronizedList(new ArrayList<>());

    /** Clears and returns recorded library calls. */
    public static List<String> drainLog() {
        synchronized (LOG) {
            List<String> copy = new ArrayList<>(LOG);
            LOG.clear();
            return copy;
        }
    }

    /** Records an event from any language participating in a scenario. */
    public static void record(String entry) {
        LOG.add(entry);
    }

    /** Immutable product SKU parsed by the shared library {@code @ParameterType}. */
    public record Sku(String code) {}

    /** Parses {@code SKU-XXXX} values across modules and JVM languages. */
    @ParameterType(value = "{sku}", regexps = "SKU-([A-Z0-9]+)", valueGroup = 1, example = "SKU-AB12")
    public Sku parseSku(String code) {
        return new Sku(code);
    }

    /** Registers a shared library SKU step usable from Java, Kotlin, and Groovy consumers. */
    @Given("library catalog contains {sku} with stock {int}")
    public void catalogContains(Sku sku, int stock) {
        record("lib:sku=" + sku.code() + ":stock=" + stock);
    }

    /** Verifies a shared library SKU reservation. */
    @Then("library records SKU {sku}")
    public void libraryRecords(Sku sku) {
        if (!LOG.stream().anyMatch(entry -> entry.contains(sku.code()))) {
            throw new AssertionError("Expected library log to contain SKU " + sku.code() + " but was " + LOG);
        }
        record("lib:verified=" + sku.code());
    }
}
