package io.github.pickleflow.runner.testng;

import io.github.pickleflow.platform.api.Completed;
import io.github.pickleflow.platform.api.Container;
import io.github.pickleflow.platform.api.Descriptor;
import io.github.pickleflow.platform.api.EventListener;
import io.github.pickleflow.platform.api.ExecutableSpecification;
import io.github.pickleflow.platform.api.Leaf;
import io.github.pickleflow.platform.api.Node;
import io.github.pickleflow.platform.api.Result;
import io.github.pickleflow.platform.api.Status;
import io.github.pickleflow.platform.runtime.Launcher;
import io.github.pickleflow.platform.runtime.NodesFailedError;
import io.github.pickleflow.runner.PickleFlowRuntime;
import org.jspecify.annotations.Nullable;
import org.testng.ITestContext;
import org.testng.SkipException;
import org.testng.annotations.AfterClass;
import org.testng.annotations.BeforeClass;
import org.testng.annotations.DataProvider;
import org.testng.annotations.Test;
import org.testng.xml.XmlTest;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Predicate;

/**
 * Base TestNG test class running PickleFlow {@link ExecutableSpecification}s using a coordinator-bridge model so
 * PickleFlow's engine retains full control over parallelism, {@code run}/{@code feature}/{@code rule}/{@code scenario}
 * lifetime scopes, {@code @Around} hooks, {@code Lock}/{@code Permit} constraints, retries, and reporters.
 *
 * <p>Subclasses may run with default {@link java.util.ServiceLoader} discovery or override
 * {@link #specifications()}, {@link #configurationOverrides()}, or {@link #selection()} to customize the run.</p>
 */
public abstract class AbstractTestNGPickleFlowTests {

    private final List<PickleFlowScenario> scenarios = new ArrayList<>();
    private final Map<String, CompletableFuture<Result>> outcomes = new ConcurrentHashMap<>();
    private final AtomicReference<@Nullable Result> runResult = new AtomicReference<>();
    private final AtomicReference<@Nullable Throwable> runError = new AtomicReference<>();
    private final AtomicBoolean anyChildFailed = new AtomicBoolean();
    private final Set<Throwable> childFailures = Collections.synchronizedSet(Collections.newSetFromMap(new IdentityHashMap<>()));
    private final List<Throwable> containerFailures = Collections.synchronizedList(new ArrayList<>());
    private @Nullable Thread coordinator;

    /** Creates a new TestNG PickleFlow runner base class. */
    protected AbstractTestNGPickleFlowTests() {}

    /**
     * Discovers the execution plan and starts the PickleFlow run on a background coordinator thread.
     *
     * @param context active TestNG test context
     */
    @BeforeClass(alwaysRun = true)
    public void setUpPickleFlowClass(ITestContext context) {
        scenarios.clear();
        outcomes.clear();
        runResult.set(null);
        runError.set(null);
        anyChildFailed.set(false);
        childFailures.clear();
        containerFailures.clear();
        coordinator = null;

        ClassLoader loader = resolveClassLoader();
        Map<String, String> overrides = new LinkedHashMap<>();
        XmlTest xmlTest = context.getCurrentXmlTest();
        if (xmlTest != null) {
            overrides.putAll(xmlTest.getAllParameters());
        }
        overrides.putAll(configurationOverrides());

        EventListener listener = event -> {
            String nodeId = event.node().descriptor().id();
            if (event instanceof Completed completed) {
                Result result = completed.result();
                CompletableFuture<Result> future = outcomes.get(nodeId);
                if (future != null) {
                    if (result.status() == Status.FAILED) {
                        anyChildFailed.set(true);
                        Throwable failure = result.failure();
                        if (failure != null) {
                            childFailures.add(failure);
                        }
                    }
                    future.complete(result);
                } else if (result.status() == Status.FAILED
                        && event.node().descriptor().kind() != Descriptor.Kind.RUN
                        && event.node().descriptor().kind() != Descriptor.Kind.STEP) {
                    Throwable failure = result.failure();
                    if (failure != null && !isReported(failure)) {
                        containerFailures.add(failure);
                    }
                }
            }
        };

        Launcher launcher = buildLauncher(loader, overrides, listener);
        collectScenarios(launcher.plan(), "", scenarios, outcomes);
        if (scenarios.isEmpty()) {
            // nothing runs, so the launcher gives back what assembling it took, such as a booted application context
            launcher.release();
            return;
        }

        Thread thread = new Thread(() -> executeCoordinator(launcher), "pickleflow-testng-coordinator");
        thread.setContextClassLoader(loader);
        thread.setDaemon(true);
        this.coordinator = thread;
        thread.start();
    }

    /**
     * Returns discovered scenarios (and broken feature leaves) as TestNG data-provider rows.
     *
     * @return data-provider array where each row holds one {@link PickleFlowScenario}
     */
    @DataProvider(name = "scenarios")
    public Object[][] scenarios() {
        Object[][] rows = new Object[scenarios.size()][1];
        for (int i = 0; i < scenarios.size(); i++) {
            rows[i][0] = scenarios.get(i);
        }
        return rows;
    }

    /**
     * Awaits and reports the outcome of {@code scenario} executed by PickleFlow's coordinator run.
     *
     * @param scenario scenario descriptor supplied by {@link #scenarios()}
     * @throws Throwable the scenario's failure if it failed, or {@link SkipException} if skipped or pending
     */
    @Test(description = "Runs PickleFlow Scenarios", dataProvider = "scenarios")
    public void runScenario(PickleFlowScenario scenario) throws Throwable {
        CompletableFuture<Result> future = outcomes.get(scenario.id());
        if (future == null) {
            throw new SkipException("No execution outcome registered for " + scenario.id());
        }
        Result result;
        try {
            result = future.get();
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            throw cause != null ? cause : e;
        }
        switch (result.status()) {
            case PASSED -> {
                // Scenario succeeded.
            }
            case FAILED -> {
                Throwable failure = result.failure();
                throw failure != null ? failure : new AssertionError("Scenario failed: " + scenario);
            }
            case PENDING -> {
                Throwable failure = result.failure();
                String message = failure != null && failure.getMessage() != null
                        ? failure.getMessage() : "Pending scenario: " + scenario;
                throw failure != null ? new SkipException(message, failure) : new SkipException(message);
            }
            case SKIPPED -> {
                Throwable failure = result.failure();
                String message = failure != null && failure.getMessage() != null
                        ? failure.getMessage() : "Skipped scenario: " + scenario;
                throw failure != null ? new SkipException(message, failure) : new SkipException(message);
            }
        }
    }

    /**
     * Joins (or cancels if still running) the coordinator thread and surfaces any run-level or reporter-close failure.
     *
     * @throws Throwable run-level or teardown failure not already attributed to a scenario
     */
    @AfterClass(alwaysRun = true)
    public void tearDownPickleFlowClass() throws Throwable {
        Thread thread = coordinator;
        coordinator = null;
        if (thread != null) {
            if (thread.isAlive() && outcomes.values().stream().anyMatch(future -> !future.isDone())) {
                // Cancel the engine cleanly if TestNG stopped or skipped before all scenarios finished.
                thread.interrupt();
            }
            try {
                thread.join();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw e;
            }
        }
        Throwable error = runError.get();
        if (error != null) {
            throw error;
        }
        Result finalResult = runResult.get();
        if (finalResult != null && finalResult.status() == Status.FAILED) {
            Throwable failure = finalResult.failure();
            if (!anyChildFailed.get() || failure == null) {
                throw failure != null ? failure : new AssertionError("PickleFlow run failed");
            }
            if (failure.getSuppressed().length > 0 || !isReported(failure)) {
                throw failure;
            }
        }
        synchronized (containerFailures) {
            for (Throwable containerFailure : containerFailures) {
                if (!isReported(containerFailure)) {
                    throw containerFailure;
                }
            }
        }
    }

    /**
     * Whether a scenario reported {@code failure} already: it is that scenario's failure, which a container failing
     * for it rethrows, or the run's summary of such failures. A failure that only has one as its cause, such as a
     * teardown's, is a failure of its own.
     */
    private boolean isReported(Throwable failure) {
        return childFailures.contains(failure)
                || (failure instanceof NodesFailedError && childFailures.contains(failure.getCause()));
    }

    /**
     * Returns explicit {@link ExecutableSpecification}s to run instead of {@link java.util.ServiceLoader} discovery.
     *
     * @return explicit specifications, or {@code null} (default) to use {@link java.util.ServiceLoader}
     */
    protected @Nullable List<ExecutableSpecification> specifications() {
        return null;
    }

    /**
     * Returns additional configuration overrides merged after TestNG XML parameters.
     *
     * @return configuration override map
     */
    protected Map<String, String> configurationOverrides() {
        return Map.of();
    }

    /**
     * Returns an additional node filter predicate applied alongside {@code pickleflow.select} and
     * {@code pickleflow.query}.
     *
     * @return node predicate
     */
    protected Predicate<Node> selection() {
        return node -> true;
    }

    /**
     * Builds the {@link Launcher} executed by the coordinator thread. Subclasses may override this for programmatic
     * wiring (for example supplying a custom {@link io.github.pickleflow.injection.api.ObjectContainer} or
     * {@link io.github.pickleflow.config.api.Configuration}).
     *
     * @param loader    class loader for discovery
     * @param overrides merged configuration overrides
     * @param listener  coordinator event listener receiving node completion events
     * @return assembled launcher
     */
    protected Launcher buildLauncher(ClassLoader loader, Map<String, String> overrides, EventListener listener) {
        PickleFlowRuntime.Builder builder = PickleFlowRuntime.builder(loader)
                .overrides(overrides)
                .select(selection())
                .listener(listener);
        List<ExecutableSpecification> explicitSpecs = specifications();
        if (explicitSpecs != null) {
            builder.discover(false).specifications(explicitSpecs);
        }
        return builder.build();
    }

    private void executeCoordinator(Launcher launcher) {
        try {
            Result result = launcher.run();
            runResult.set(result);
            Result fallback = new Result(Status.SKIPPED, null, Duration.ZERO);
            for (CompletableFuture<Result> future : outcomes.values()) {
                future.complete(fallback);
            }
        } catch (Throwable t) {
            runError.set(t);
            for (CompletableFuture<Result> future : outcomes.values()) {
                future.completeExceptionally(t);
            }
        }
    }

    private static void collectScenarios(Node node, String currentFeature,
                                         List<PickleFlowScenario> out,
                                         Map<String, CompletableFuture<Result>> outcomes) {
        Descriptor descriptor = node.descriptor();
        Descriptor.Kind kind = descriptor.kind();
        String featureName = kind == Descriptor.Kind.FEATURE
                ? displayName(descriptor)
                : currentFeature;

        boolean isScenario = kind == Descriptor.Kind.SCENARIO
                || (kind == Descriptor.Kind.FEATURE && node instanceof Leaf);
        if (isScenario) {
            out.add(new PickleFlowScenario(descriptor.id(), featureName, displayName(descriptor),
                    descriptor.location().line()));
            outcomes.put(descriptor.id(), new CompletableFuture<>());
            return;
        }
        if (node instanceof Container container) {
            for (Node child : container.children()) {
                collectScenarios(child, featureName, out, outcomes);
            }
        }
    }

    private static String displayName(Descriptor descriptor) {
        return descriptor.name().isBlank() ? descriptor.id() : descriptor.name();
    }

    private ClassLoader resolveClassLoader() {
        ClassLoader context = Thread.currentThread().getContextClassLoader();
        return context != null ? context : getClass().getClassLoader();
    }

    /**
     * Lightweight descriptor passed to TestNG's data provider for a single PickleFlow scenario or broken feature leaf.
     *
     * @param id          unique PickleFlow descriptor id
     * @param featureName owning feature display name
     * @param name        scenario display name
     * @param line        1-based source line number, or {@code 0} if unknown
     */
    public record PickleFlowScenario(String id, String featureName, String name, int line) {

        @Override
        public String toString() {
            String base = featureName.isBlank() ? name : featureName + " > " + name;
            return line > 0 ? base + " (line " + line + ")" : base;
        }
    }
}
