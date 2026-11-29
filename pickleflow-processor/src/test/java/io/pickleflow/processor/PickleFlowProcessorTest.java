package io.pickleflow.processor;

import io.pickleflow.config.api.Configuration;
import io.pickleflow.expression.api.ExpressionContext;
import io.pickleflow.expression.api.ExpressionEngine;
import io.pickleflow.gherkin.model.DataTable;
import io.pickleflow.gherkin.model.DocString;
import io.pickleflow.gherkin.model.Feature;
import io.pickleflow.gherkin.model.Rule;
import io.pickleflow.gherkin.model.Scenario;
import io.pickleflow.gherkin.model.StepNode;
import io.pickleflow.gherkin.model.Tag;
import io.pickleflow.gherkin.model.query.QueryExpression;
import io.pickleflow.gherkin.model.step.StepType;
import io.pickleflow.injection.api.ObjectFactory;
import io.pickleflow.platform.api.Context;
import io.pickleflow.platform.api.Event;
import io.pickleflow.platform.api.EventPublisher;
import io.pickleflow.platform.api.EventSource;
import io.pickleflow.platform.api.Invocation;
import io.pickleflow.platform.api.Middleware;
import io.pickleflow.platform.api.Status;
import io.pickleflow.platform.api.Suite;
import io.pickleflow.platform.api.Node;
import io.pickleflow.processor.CompilationHarness.SourceFile;
import io.pickleflow.processor.api.Around;
import io.pickleflow.processor.api.GlueDefinition;
import io.pickleflow.processor.api.GlueProvider;
import io.pickleflow.processor.api.ScopeTarget;
import io.pickleflow.processor.api.StepCall;
import io.pickleflow.processor.api.TagConverter;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.lang.annotation.Annotation;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;
import java.util.function.Function;

import static org.assertj.core.api.Assertions.assertThat;

class PickleFlowProcessorTest {

    @TempDir
    Path tempDir;

    @Test
    void generatesThinZeroReflectionGlueProviderAndMetaConverter() throws Throwable {
        SourceFile specAndGlue = new SourceFile(
                "com.example.CheckoutGlue",
                """
                package com.example;

                import io.pickleflow.gherkin.model.DataTable;
                import io.pickleflow.gherkin.model.DocString;
                import io.pickleflow.gherkin.model.step.StepType;
                import io.pickleflow.gherkin.model.tag.Meta;
                import io.pickleflow.gherkin.model.tag.MetaTarget;
                import io.pickleflow.platform.api.Context;
                import io.pickleflow.platform.api.Invocation;
                import io.pickleflow.processor.api.*;

                import java.lang.annotation.ElementType;
                import java.lang.annotation.Retention;
                import java.lang.annotation.RetentionPolicy;
                import java.lang.annotation.Target;
                import java.time.Instant;
                import java.util.List;
                import java.util.Map;

                @Retention(RetentionPolicy.RUNTIME)
                @Target(ElementType.METHOD)
                @Step(kind = StepType.Kind.GIVEN)
                @interface Given {
                    String value();
                }

                @Retention(RetentionPolicy.RUNTIME)
                @Target(ElementType.METHOD)
                @Step(kind = StepType.Kind.WHEN)
                @interface When {
                    String value();
                }

                @Retention(RetentionPolicy.RUNTIME)
                @Target(ElementType.METHOD)
                @Step(kind = StepType.Kind.THEN)
                @interface Then {
                    String value();
                }

                @Meta(targets = {MetaTarget.FEATURE, MetaTarget.SCENARIO})
                @Group(strategy = Group.Strategy.POOL, concurrency = 2)
                @Retention(RetentionPolicy.RUNTIME)
                @interface Browser {
                    String value();
                }

                @Meta(targets = {MetaTarget.SCENARIO})
                @Retention(RetentionPolicy.RUNTIME)
                @interface Retry {
                    int maxAttempts() default 2;
                }

                record StepNote(Instant timestamp, String text) implements io.pickleflow.platform.api.Event {}

                @Glue
                public class CheckoutGlue {

                    final List<String> trace;
                    final String workerBrowser;

                    public CheckoutGlue(List<String> trace, String workerBrowser) {
                        this.trace = trace;
                        this.workerBrowser = workerBrowser;
                    }

                    @Around(scope = Around.Scope.SUITE, order = 0)
                    void suiteMw(Context ctx, Invocation next) throws Throwable {
                        trace.add("suite+");
                        next.proceed(ctx);
                    }

                    @Around(scope = Around.Scope.FEATURE, order = 0)
                    void featureMw(Context ctx, Invocation next) throws Throwable {
                        trace.add("feature+");
                        next.proceed(ctx);
                    }

                    @Browser("")
                    @Around(scope = Around.Scope.GROUP, order = 0)
                    void groupMw(Browser browser, Context ctx, Invocation next) throws Throwable {
                        trace.add("group:" + browser.value());
                        next.proceed(ctx);
                    }

                    @Browser("")
                    @Around(scope = Around.Scope.WORKER, order = 0)
                    void workerMw(Browser browser, Context ctx, Invocation next) throws Throwable {
                        trace.add("worker:" + browser.value());
                        next.proceed(ctx);
                    }

                    @Around(scope = Around.Scope.SCENARIO, order = 0)
                    @Where("@Retry")
                    void retryMw(Retry retry, Context ctx, Invocation next) throws Throwable {
                        trace.add("retry:" + retry.maxAttempts());
                        next.proceed(ctx);
                    }

                    @Around(scope = Around.Scope.STEP, order = 0)
                    void stepMw(Context ctx, Invocation next) throws Throwable {
                        next.proceed(ctx);
                        ctx.events().publish(new StepNote(Instant.now(), ctx.name()));
                    }

                    @OnEvent(order = 10)
                    void onNote(StepNote note, io.pickleflow.injection.api.ObjectFactory objects) {
                        trace.add("event:" + note.text());
                    }

                    @ParameterType(value = "cents", regexps = {"\\\\d+"})
                    static int parseCents(String raw, Context ctx) {
                        int mult = ctx.configuration().get("cents.multiplier", Integer.class).orElse(1);
                        return Integer.parseInt(raw) * mult;
                    }

                    @DataTableType
                    static Map<String, String> asMap(DataTable table) {
                        return table.asMap();
                    }

                    @DocStringType("json")
                    static String jsonBody(DocString doc) {
                        return doc.content();
                    }

                    @Given("a cart worth {cents} named {string}")
                    void seedCart(int amount, String label) {
                        trace.add("seed:" + label + "=" + amount + "@" + workerBrowser);
                    }

                    @When("items are added")
                    void addItems(Map<String, String> items) {
                        trace.add("items:" + items);
                    }

                    @Then("the receipt payload matches")
                    void receipt(String body, Retry retry) {
                        trace.add("receipt:" + body.trim() + ":attempts=" + retry.maxAttempts());
                    }
                }
                """);

        try (CompilationHarness.Result result = CompilationHarness.compile(tempDir, specAndGlue)) {
            assertThat(result.errorMessages()).isEmpty();
            assertThat(result.success()).isTrue();
            String serviceFile = result.readServiceFile(GlueProvider.class.getName());
            assertThat(serviceFile)
                    .contains("com.example.$CheckoutGlue_Glue$")
                    .contains("com.example.$Browser_Glue$")
                    .doesNotContain("PickleFlow_Glue");

            String generatedSource = result.readGeneratedSource("com.example.$CheckoutGlue_Glue$");
            assertThat(generatedSource)
                    .doesNotContain("Pattern.compile")
                    .doesNotContain("new CheckoutGlue")
                    .doesNotContain("new com.example.CheckoutGlue")
                    .doesNotContain("io.pickleflow.gherkin.query")
                    .doesNotContain("TAG_CONV_com_example_Retry")
                    .doesNotContain(", null,")
                    .doesNotContain("null,")
                    .contains("import javax.annotation.processing.Generated;")
                    .contains("value = \"io.pickleflow.processor.PickleFlowProcessor\"")
                    .doesNotContain("date =")
                    .contains("comments = \"Generated from com.example.CheckoutGlue\"")
                    .contains("private static final QueryExpression WHERE_1 = Queries.parse(\"@Retry\");")
                    .contains("private static final GlueDefinition DEFINITION = GlueDefinition.builder()")
                    .contains("public GlueDefinition definition() {")
                    .contains("public Suite wire(Around.Scope scope, Suite suite, ScopeTarget target) {")
                    .contains("if (scope == Around.Scope.SCENARIO && target.matches(WHERE_1)) {")
                    .contains("if (scope == Around.Scope.GROUP && target.inGroup(Browser.class)) {")
                    .contains("wired = wired.aroundWorker(0, (ctx, next) ->")
                    .contains("wired = wired.aroundEach(0, (ctx, next) ->")
                    .contains("ctx.objects().register(CheckoutGlue.class);")
                    .contains("public void subscribe(EventSource events, ObjectFactory objects) {")
                    .contains("events.subscribe(StepNote.class, 10, event -> owner.onNote(event, objects));")
                    .contains("StepType.Argument.DATA_TABLE")
                    .contains("StepType.Argument.DOC_STRING")
                    .contains("StepType.Parameter.of(\"amount\", \"cents\")")
                    .contains("CheckoutGlue.class")
                    .contains("RETRY_TAG")
                    .contains("$Retry_TagConverter$")
                    .contains("instance(ctx.objects(), CheckoutGlue.class)")
                    .contains("CheckoutGlue owner = instance(objects, CheckoutGlue.class);");

            String browserSource = result.readGeneratedSource("com.example.$Browser_Glue$");
            assertThat(browserSource)
                    .contains("import javax.annotation.processing.Generated;")
                    .contains("value = \"io.pickleflow.processor.PickleFlowProcessor\"")
                    .doesNotContain("date =")
                    .contains("comments = \"Generated from com.example.Browser\"")
                    .contains("private static final GlueDefinition DEFINITION = GlueDefinition.builder()")
                    .contains("Browser.class")
                    .contains("return suite;")
                    .doesNotContain("import io.pickleflow.gherkin.model.step.StepType;");

            String retryConverterSource = result.readGeneratedSource("com.example.$Retry_TagConverter$");
            assertThat(retryConverterSource)
                    .contains("import javax.annotation.processing.Generated;")
                    .contains("value = \"io.pickleflow.processor.PickleFlowProcessor\"")
                    .doesNotContain("date =")
                    .contains("comments = \"Generated from com.example.Retry\"")
                    .contains("public static final TagType TYPE = new TagType(\"com.example.Retry\", \"Retry\"")
                    .contains("return of(TagValues.values(TYPE, tag));")
                    .contains("(Integer) value(values, \"maxAttempts\")")
                    .doesNotContain("tag.value()")
                    .doesNotContain("raw_maxAttempts")
                    .doesNotContain("attr_maxAttempts");

            try (URLClassLoader loader = result.newClassLoader()) {
                GlueDefinition.Builder merging = GlueDefinition.builder();
                for (String line : serviceFile.lines().map(String::trim).filter(s -> !s.isEmpty()).toList()) {
                    merging.include(provider(loader, line).definition());
                }
                GlueDefinition def = merging.build();
                GlueProvider checkout = provider(loader, "com.example.$CheckoutGlue_Glue$");

                assertThat(def.parameterTypes()).singleElement().extracting(p -> p.name()).isEqualTo("cents");
                assertThat(def.groupTags()).singleElement().extracting(GlueDefinition.GroupTagBinding::tagName)
                        .isEqualTo("Browser");
                assertThat(def.steps()).hasSize(3);

                TagConverter<?> retryConverter = (TagConverter<?>) loader
                        .loadClass("com.example.$Retry_TagConverter$")
                        .getDeclaredConstructor()
                        .newInstance();

                TestEvents events = new TestEvents();
                List<String> trace = new CopyOnWriteArrayList<>();
                TestObjects objects = new TestObjects(null);
                objects.register(List.class, trace);
                Class<?> checkoutGlueClass = loader.loadClass("com.example.CheckoutGlue");
                Object glueInstance = checkoutGlueClass
                        .getDeclaredConstructor(List.class, String.class)
                        .newInstance(trace, "chrome-driver");
                objects.registerRaw(checkoutGlueClass, glueInstance);

                Context root = newContext("root", objects, events);
                Annotation boundRetry = retryConverter.convert(Tag.of("Retry", Map.of("maxAttempts", 5)), root);
                assertThat(boundRetry.toString()).contains("5");

                checkout.subscribe(events, objects);

                Tag browserTag = Tag.of("Browser", "chrome");
                Tag retryTag = Tag.of("Retry", Map.of("maxAttempts", 3));
                List<Wired> wired = wireAll(checkout, stubTarget(browserTag, retryTag));
                assertThat(wired).extracting(Wired::label).containsExactly(
                        "SUITE:around:0",
                        "FEATURE:around:0",
                        "GROUP:around:0",
                        "WORKER:aroundWorker:0",
                        "SCENARIO:around:" + (Integer.MIN_VALUE + 1),
                        "SCENARIO:around:0",
                        "STEP:aroundEach:0");
                for (Wired around : wired) {
                    around.middleware().execute(root, ctx -> {});
                }

                def.steps().get(0).invoker().invoke(root, stubCall(
                        List.of("25", "\"VIP\""), null, null, retryTag));
                def.steps().get(1).invoker().invoke(root, stubCall(
                        List.of(), DataTable.builder().addRow("sku", "qty").addRow("BK-01", "2").build(), null, retryTag));
                def.steps().get(2).invoker().invoke(root, stubCall(
                        List.of(), null, DocString.of("json", "{\"ok\":true}"), retryTag));

                assertThat(trace).containsSubsequence(
                        "suite+",
                        "feature+",
                        "group:chrome",
                        "worker:chrome",
                        "retry:3",
                        "event:root",
                        "seed:VIP=2500@chrome-driver",
                        "items:{sku=qty, BK-01=2}",
                        "receipt:{\"ok\":true}:attempts=3");
            }
        }
    }

    @Test
    void supportsGlueScanPackage() throws Throwable {
        SourceFile pkgInfo = new SourceFile(
                "com.scan.steps.package-info",
                """
                @io.pickleflow.processor.api.GlueScanPackage
                package com.scan.steps;
                """);
        SourceFile scannedSteps = new SourceFile(
                "com.scan.steps.ScannedSteps",
                """
                package com.scan.steps;

                import io.pickleflow.processor.api.Step;
                import io.pickleflow.processor.api.Where;
                import java.util.List;

                public class ScannedSteps {
                    private final List<String> log;

                    public ScannedSteps(List<String> log) {
                        this.log = log;
                    }

                    @Where("@smoke AND NOT @wip")
                    @Step(value = "action {word}", description = "Runs named action")
                    public void act(String name) {
                        log.add("acted:" + name);
                    }

                    @Where("@Retry(maxAttempts >= 2)")
                    @Step("complex action")
                    public void complexAct() {
                        log.add("complex");
                    }
                }
                """);

        try (CompilationHarness.Result result = CompilationHarness.compile(
                tempDir,
                List.of(),
                pkgInfo,
                scannedSteps)) {
            assertThat(result.errorMessages()).isEmpty();
            assertThat(result.success()).isTrue();
            assertThat(result.readServiceFile(GlueProvider.class.getName()))
                    .contains("com.scan.steps.$ScannedSteps_Glue$");
            assertThat(result.readGeneratedSource("com.scan.steps.$ScannedSteps_Glue$"))
                    .contains("value = \"io.pickleflow.processor.PickleFlowProcessor\"")
                    .contains("comments = \"Generated from com.scan.steps.ScannedSteps\"")
                    .contains("Queries.parse(\"@smoke AND NOT @wip\")")
                    .contains("Queries.parse(\"@Retry(maxAttempts >= 2)\")")
                    .contains("\"Runs named action\"")
                    .doesNotContain("date =");

            try (URLClassLoader loader = result.newClassLoader()) {
                GlueProvider provider = (GlueProvider) loader
                        .loadClass("com.scan.steps.$ScannedSteps_Glue$")
                        .getDeclaredConstructor()
                        .newInstance();
                GlueDefinition def = provider.definition();
                assertThat(wireAll(provider, stubTarget(Tag.of("Browser"), Tag.of("Retry"))))
                        .extracting(Wired::label)
                        .containsExactly("SCENARIO:around:" + (Integer.MIN_VALUE + 1));
                assertThat(def.steps()).hasSize(2);
                assertThat(def.steps().get(0).stepType().pattern()).isEqualTo("action {word}");

                List<String> log = new CopyOnWriteArrayList<>();
                TestObjects objects = new TestObjects(null);
                Class<?> scannedClass = loader.loadClass("com.scan.steps.ScannedSteps");
                objects.registerRaw(scannedClass, scannedClass.getDeclaredConstructor(List.class).newInstance(log));

                def.steps().get(0).invoker().invoke(
                        newContext("root", objects, new TestEvents()),
                        stubCall(List.of("alpha"), null, null, null));
                assertThat(log).containsExactly("acted:alpha");
            }
        }
    }

    @Test
    void generatesPerClassGlueAcrossPackagesAndPublicNestedClasses() throws Throwable {
        SourceFile alpha = new SourceFile(
                "com.alpha.AlphaSteps",
                """
                package com.alpha;

                import io.pickleflow.processor.api.Glue;
                import io.pickleflow.processor.api.Step;
                import java.util.List;

                @Glue
                public class AlphaSteps {
                    private final List<String> log;

                    public AlphaSteps(List<String> log) {
                        this.log = log;
                    }

                    @Step("alpha runs")
                    void runAlpha() {
                        log.add("alpha");
                    }
                }
                """);
        SourceFile beta = new SourceFile(
                "com.beta.BetaSteps",
                """
                package com.beta;

                import io.pickleflow.processor.api.Glue;
                import io.pickleflow.processor.api.Step;
                import java.util.List;

                @Glue
                public class BetaSteps {
                    private final List<String> log;

                    public BetaSteps(List<String> log) {
                        this.log = log;
                    }

                    @Step("beta runs")
                    void runBeta() {
                        log.add("beta");
                    }
                }
                """);
        SourceFile outer = new SourceFile(
                "com.beta.Outer",
                """
                package com.beta;

                import io.pickleflow.processor.api.Glue;
                import io.pickleflow.processor.api.Step;
                import java.util.List;

                public class Outer {
                    @Glue
                    public static class NestedSteps {
                        private final List<String> log;

                        public NestedSteps(List<String> log) {
                            this.log = log;
                        }

                        @Step("nested runs")
                        void runNested() {
                            log.add("nested");
                        }
                    }
                }
                """);

        try (CompilationHarness.Result result = CompilationHarness.compile(tempDir, alpha, beta, outer)) {
            assertThat(result.errorMessages()).isEmpty();
            assertThat(result.success()).isTrue();
            String serviceFile = result.readServiceFile(GlueProvider.class.getName());
            assertThat(serviceFile)
                    .contains("com.alpha.$AlphaSteps_Glue$")
                    .contains("com.beta.$BetaSteps_Glue$")
                    .contains("com.beta.$Outer_NestedSteps_Glue$");

            assertThat(result.readGeneratedSource("com.beta.$Outer_NestedSteps_Glue$"))
                    .contains("Outer.NestedSteps.class");

            try (URLClassLoader loader = result.newClassLoader()) {
                GlueDefinition.Builder merging = GlueDefinition.builder();
                for (String line : serviceFile.lines().map(String::trim).filter(s -> !s.isEmpty()).toList()) {
                    merging.include(provider(loader, line).definition());
                }
                GlueDefinition merged = merging.build();
                assertThat(merged.steps()).hasSize(3);

                List<String> log = new CopyOnWriteArrayList<>();
                TestObjects objects = new TestObjects(null);
                for (String clsName : List.of("com.alpha.AlphaSteps", "com.beta.BetaSteps", "com.beta.Outer$NestedSteps")) {
                    Class<?> cls = loader.loadClass(clsName);
                    var ctor = cls.getDeclaredConstructor(List.class);
                    ctor.setAccessible(true);
                    objects.registerRaw(cls, ctor.newInstance(log));
                }

                Context ctx = newContext("root", objects, new TestEvents());
                for (GlueDefinition.StepBinding step : merged.steps()) {
                    step.invoker().invoke(ctx, stubCall(List.of(), null, null, null));
                }
                assertThat(log).containsExactly("alpha", "beta", "nested");
            }
        }
    }

    @Test
    void reportsCompileTimeDiagnosticsForInvalidAnnotations() throws Exception {
        SourceFile broken = new SourceFile(
                "com.broken.BadGlue",
                """
                package com.broken;

                import io.pickleflow.platform.api.Context;
                import io.pickleflow.processor.api.*;

                @Glue
                public class BadGlue {

                    @Step("uses {unknown}")
                    void badStep(int x) {}

                    @Step("private step")
                    private void hiddenStep() {}

                    @Where("@smoke AND")
                    @Step("bad query")
                    void badQueryStep() {}

                    @Around
                    void missingInvocation(Context ctx) {}

                    @Around
                    static void staticMw(io.pickleflow.platform.api.Invocation next) {}

                    @Around
                    void unsupportedMwParam(String bad, io.pickleflow.platform.api.Invocation next) {}

                    @Around(scope = Around.Scope.SUITE)
                    void suiteWithFeature(io.pickleflow.gherkin.model.Feature f, io.pickleflow.platform.api.Invocation next) {}

                    @OnEvent
                    void missingEvent() {}

                    @OnEvent
                    void contextOnEvent(Context ctx) {}

                    @Where("@smoke")
                    @OnEvent
                    void whereOnEvent(StepNote note) {}

                    @OnEvent
                    void badEventParam(StepNote note, String bad) {}
                }
                """);

        SourceFile brokenConverters = new SourceFile(
                "com.broken.BadConverters",
                """
                package com.broken;

                import io.pickleflow.gherkin.model.DataTable;
                import io.pickleflow.platform.api.Context;
                import io.pickleflow.processor.api.*;
                import java.time.LocalDate;
                import java.util.List;
                import java.util.UUID;

                @ParameterType(value = "cents", regexps = {})
                class EmptyRegexParam implements ParameterConverter<Integer> {
                    @Override public Integer convert(String raw, Context ctx) { return 0; }
                }

                @DataTableType
                class PrivateCtorTable implements DataTableConverter<java.math.BigInteger> {
                    private PrivateCtorTable() {}
                    @Override public java.math.BigInteger convert(DataTable t, Context ctx) { return java.math.BigInteger.ZERO; }
                }

                @Glue
                public class BadConverters {
                    @ParameterType(value = "dup", regexps = {"\\\\d+"})
                    static int dupA(String raw) { return 1; }

                    @ParameterType(value = "dup", regexps = {"\\\\w+"})
                    static int dupB(String raw) { return 2; }

                    @DataTableType
                    static List<String> stringListTable(DataTable t) { return List.of(); }

                    @Step("bad capture {word}")
                    void unconvertible(LocalDate date) {}

                    @Step("wrong type {dup}")
                    void mismatchedParam(UUID id) {}

                    @Step("needs int list")
                    void needsIntList(List<Integer> nums) {}
                }
                """);

        SourceFile noteRecord = new SourceFile(
                "com.broken.StepNote",
                """
                package com.broken;
                public record StepNote(java.time.Instant timestamp) implements io.pickleflow.platform.api.Event {}
                """);

        try (CompilationHarness.Result result = CompilationHarness.compile(tempDir, noteRecord, broken, brokenConverters)) {
            assertThat(result.success()).isFalse();
            List<String> errors = result.errorMessages();
            assertThat(errors).anyMatch(msg -> msg.contains("Unknown parameter type '{unknown}'"));
            assertThat(errors).anyMatch(msg -> msg.contains("@Step method must not be private"));
            assertThat(errors).anyMatch(msg -> msg.contains("Invalid @Where query"));
            assertThat(errors).anyMatch(msg -> msg.contains("@Around method must accept a parameter of type io.pickleflow.platform.api.Invocation"));
            assertThat(errors).anyMatch(msg -> msg.contains("@Around method must not be static"));
            assertThat(errors).anyMatch(msg -> msg.contains("Unsupported @Around parameter 'bad'"));
            assertThat(errors).anyMatch(msg -> msg.contains("@Around(scope = SUITE) cannot inject"));
            assertThat(errors).anyMatch(msg -> msg.contains("@OnEvent method must accept exactly one parameter"));
            assertThat(errors).anyMatch(msg -> msg.contains("@Where is not supported on @OnEvent methods"));
            assertThat(errors).anyMatch(msg -> msg.contains("Unsupported @OnEvent parameter 'bad'"));
            assertThat(errors).anyMatch(msg -> msg.contains("must declare at least one non-empty regexp"));
            assertThat(errors).anyMatch(msg -> msg.contains("must declare a non-private no-arg constructor"));
            assertThat(errors).anyMatch(msg -> msg.contains("Duplicate @ParameterType 'dup'"));
            assertThat(errors).anyMatch(msg -> msg.contains("Unsupported @Step capture parameter type 'java.time.LocalDate'"));
            assertThat(errors).anyMatch(msg -> msg.contains("has type java.util.UUID but '{dup}' produces int"));
            assertThat(errors).anyMatch(msg -> msg.contains("no DataTable/DocString converter for java.util.List<java.lang.Integer>"));
            assertThat(Files.exists(result.generatedSourceDir().resolve("com/broken/$BadGlue_Glue$.java"))).isFalse();
            assertThat(Files.exists(result.outputDir().resolve("META-INF/services/" + GlueProvider.class.getName()))).isFalse();
        }
    }

    @Test
    void supportsOverloadedStepsStringDocStringAndCachedClassConverters() throws Throwable {
        SourceFile src = new SourceFile(
                "com.overload.OverloadGlue",
                """
                package com.overload;

                import io.pickleflow.gherkin.model.DataTable;
                import io.pickleflow.platform.api.Context;
                import io.pickleflow.processor.api.*;
                import java.util.List;

                record TableSummary(int rows) {}

                @DataTableType
                class TableSummaryConverter implements DataTableConverter<TableSummary> {
                    @Override
                    public TableSummary convert(DataTable table, Context context) {
                        return new TableSummary(table.rows().size());
                    }
                }

                @Glue
                public class OverloadGlue {
                    private final List<String> log;

                    public OverloadGlue(List<String> log) {
                        this.log = log;
                    }

                    @DocStringType("txt")
                    static String trimBody(String body) {
                        return body.trim();
                    }

                    @Step("pay {int}")
                    void pay(int amount) {
                        log.add("int:" + amount);
                    }

                    @Step("pay {string}")
                    void pay(String amount) {
                        log.add("str:" + amount);
                    }

                    @Step("table")
                    void readTable(TableSummary summary) {
                        log.add("rows:" + summary.rows());
                    }

                    @Step("note")
                    void readNote(String note) {
                        log.add("note:" + note);
                    }
                }
                """);

        try (CompilationHarness.Result result = CompilationHarness.compile(tempDir, src)) {
            assertThat(result.errorMessages()).isEmpty();
            assertThat(result.success()).isTrue();
            String generated = result.readGeneratedSource("com.overload.$OverloadGlue_Glue$");
            assertThat(generated)
                    .contains("OverloadGlue#pay[0]")
                    .contains("OverloadGlue#pay[1]")
                    .contains("_TABLE_CONVERTER = new TableSummaryConverter()")
                    .contains("_TABLE_CONVERTER.convert(call.dataTable(), ctx)")
                    .contains("OverloadGlue.trimBody(call.docString().content())");

            try (URLClassLoader loader = result.newClassLoader()) {
                GlueProvider provider = (GlueProvider) loader
                        .loadClass("com.overload.$OverloadGlue_Glue$")
                        .getDeclaredConstructor()
                        .newInstance();
                GlueDefinition def = provider.definition();
                assertThat(def.steps()).hasSize(4);

                List<String> log = new CopyOnWriteArrayList<>();
                TestObjects objects = new TestObjects(null);
                Class<?> cls = loader.loadClass("com.overload.OverloadGlue");
                objects.registerRaw(cls, cls.getDeclaredConstructor(List.class).newInstance(log));
                Context ctx = newContext("root", objects, new TestEvents());

                def.steps().get(0).invoker().invoke(ctx, stubCall(List.of("42"), null, null, null));
                def.steps().get(1).invoker().invoke(ctx, stubCall(List.of("\"USD\""), null, null, null));
                def.steps().get(2).invoker().invoke(ctx,
                        stubCall(List.of(), DataTable.builder().addRow("a").addRow("b").build(), null, null));
                def.steps().get(3).invoker().invoke(ctx,
                        stubCall(List.of(), null, DocString.of("txt", "  hello  "), null));

                assertThat(log).containsExactly("int:42", "str:USD", "rows:2", "note:hello");
            }
        }
    }

    @Test
    void doesNotRegenerateDependencyMetaTagConvertersOrGroupGlues() throws Throwable {
        SourceFile sharedTag = new SourceFile(
                "com.shared.SharedTag",
                """
                package com.shared;

                import io.pickleflow.gherkin.model.tag.Meta;
                import io.pickleflow.gherkin.model.tag.MetaTarget;
                import io.pickleflow.processor.api.Group;
                import java.lang.annotation.Retention;
                import java.lang.annotation.RetentionPolicy;

                @Meta(targets = {MetaTarget.SCENARIO})
                @Group(strategy = Group.Strategy.SERIAL)
                @Retention(RetentionPolicy.RUNTIME)
                public @interface SharedTag {
                    String value() default "default";
                }
                """);

        try (CompilationHarness.Result depResult = CompilationHarness.compile(tempDir, sharedTag)) {
            assertThat(depResult.success()).isTrue();
            assertThat(depResult.readServiceFile(GlueProvider.class.getName()))
                    .contains("com.shared.$SharedTag_Glue$");

            SourceFile consumer = new SourceFile(
                    "com.consumer.ConsumerSteps",
                    """
                    package com.consumer;

                    import com.shared.SharedTag;
                    import io.pickleflow.platform.api.Context;
                    import io.pickleflow.platform.api.Invocation;
                    import io.pickleflow.processor.api.Glue;
                    import io.pickleflow.processor.api.Around;
                    import java.util.List;

                    @Glue
                    public class ConsumerSteps {
                        private final List<String> log;

                        public ConsumerSteps(List<String> log) {
                            this.log = log;
                        }

                        @SharedTag
                        @Around(scope = Around.Scope.GROUP)
                        void onSharedGroup(SharedTag tag, Context ctx, Invocation next) throws Throwable {
                            log.add(tag.value());
                            next.proceed(ctx);
                        }
                    }
                    """);

            try (CompilationHarness.Result consumerResult = CompilationHarness.compile(
                    tempDir,
                    List.of(depResult.outputDir()),
                    List.of(),
                    consumer)) {
                assertThat(consumerResult.errorMessages()).isEmpty();
                assertThat(consumerResult.success()).isTrue();
                assertThat(Files.exists(
                        consumerResult.generatedSourceDir().resolve("com/shared/$SharedTag_TagConverter$.java")))
                        .isFalse();
                assertThat(Files.exists(
                        consumerResult.generatedSourceDir().resolve("com/shared/$SharedTag_Glue$.java")))
                        .isFalse();

                String consumerService = consumerResult.readServiceFile(GlueProvider.class.getName());
                assertThat(consumerService)
                        .contains("com.consumer.$ConsumerSteps_Glue$")
                        .doesNotContain("SharedTag_Glue");

                try (URLClassLoader combinedLoader = new URLClassLoader(
                        new URL[] {consumerResult.outputDir().toUri().toURL(), depResult.outputDir().toUri().toURL()},
                        PickleFlowProcessorTest.class.getClassLoader())) {
                    GlueProvider provider = (GlueProvider) combinedLoader
                            .loadClass("com.consumer.$ConsumerSteps_Glue$")
                            .getDeclaredConstructor()
                            .newInstance();
                    List<String> log = new CopyOnWriteArrayList<>();
                    TestObjects objects = new TestObjects(null);
                    Class<?> cls = combinedLoader.loadClass("com.consumer.ConsumerSteps");
                    objects.registerRaw(cls, cls.getDeclaredConstructor(List.class).newInstance(log));

                    wired(provider, stubTarget(Tag.of("SharedTag", "dep-val"), Tag.of("Retry")), "GROUP:around:0")
                            .execute(newContext("root", objects, new TestEvents()), ctx -> log.add("next"));
                    assertThat(log).containsExactly("dep-val", "next");
                }
            }
        }
    }

    @Test
    void supportsBuiltInDataTableEnumAndDocStringContentTypeDispatch() throws Throwable {
        SourceFile src = new SourceFile(
                "com.conv.BuiltinConversionsGlue",
                """
                package com.conv;

                import io.pickleflow.gherkin.model.DataTable;
                import io.pickleflow.processor.api.*;
                import java.util.List;
                import java.util.Map;

                @Glue
                public class BuiltinConversionsGlue {
                    public enum Color { RED, GREEN, BLUE }
                    public record Payload(String format, String body) {}

                    private final List<Object> captured;

                    public BuiltinConversionsGlue(List<Object> captured) {
                        this.captured = captured;
                    }

                    @DataTableType
                    static List<String> customListOverride(DataTable table) {
                        return List.of("custom:" + table.asList().size());
                    }

                    @DocStringType("json")
                    static Payload parseJson(String body) {
                        return new Payload("json", body.trim());
                    }

                    @DocStringType("yaml")
                    static Payload parseYaml(String body) {
                        return new Payload("yaml", body.trim());
                    }

                    @DocStringType({})
                    static Payload parseDefault(String body) {
                        return new Payload("text", body.trim());
                    }

                    @Step("maps table")
                    void mapsTable(List<Map<String, String>> rows) {
                        captured.add(rows);
                    }

                    @Step("kv table")
                    void kvTable(Map<String, String> kv) {
                        captured.add(kv);
                    }

                    @Step("list table")
                    void listTable(List<String> items) {
                        captured.add(items);
                    }

                    @Step("grid table")
                    void gridTable(List<List<String>> grid) {
                        captured.add(grid);
                    }

                    @Step("pick {word} and {string}")
                    void pickColors(Color first, Color second) {
                        captured.add(first);
                        captured.add(second);
                    }

                    @Step("payload body")
                    void payloadBody(Payload payload) {
                        captured.add(payload);
                    }
                }
                """);

        try (CompilationHarness.Result result = CompilationHarness.compile(tempDir, src)) {
            assertThat(result.errorMessages()).isEmpty();
            assertThat(result.success()).isTrue();

            try (URLClassLoader loader = result.newClassLoader()) {
                GlueProvider provider = (GlueProvider) loader
                        .loadClass("com.conv.$BuiltinConversionsGlue_Glue$")
                        .getDeclaredConstructor()
                        .newInstance();
                GlueDefinition def = provider.definition();
                List<Object> captured = new CopyOnWriteArrayList<>();
                TestObjects objects = new TestObjects(null);
                Class<?> glueCls = loader.loadClass("com.conv.BuiltinConversionsGlue");
                objects.registerRaw(glueCls, glueCls.getDeclaredConstructor(List.class).newInstance(captured));
                Context ctx = newContext("root", objects, new TestEvents());

                DataTable twoRowTable = DataTable.of(List.of(List.of("k", "v"), List.of("a", "1")));
                def.steps().get(0).invoker().invoke(ctx, stubCall(List.of(), twoRowTable, null, null));
                def.steps().get(1).invoker().invoke(ctx, stubCall(List.of(), twoRowTable, null, null));
                def.steps().get(2).invoker().invoke(ctx, stubCall(List.of(), twoRowTable, null, null));
                def.steps().get(3).invoker().invoke(ctx, stubCall(List.of(), twoRowTable, null, null));
                def.steps().get(4).invoker().invoke(ctx, stubCall(List.of("RED", "\"BLUE\""), null, null, null));
                def.steps().get(5).invoker().invoke(ctx, stubCall(List.of(), null, DocString.of("json", " {} "), null));
                def.steps().get(5).invoker().invoke(ctx, stubCall(List.of(), null, DocString.of("YAML", " a: 1 "), null));
                def.steps().get(5).invoker().invoke(ctx, stubCall(List.of(), null, DocString.of(" plain "), null));

                assertThat(captured.get(0)).isEqualTo(List.of(Map.of("k", "a", "v", "1")));
                assertThat(captured.get(1)).isEqualTo(Map.of("k", "v", "a", "1"));
                assertThat(captured.get(2)).isEqualTo(List.of("custom:2"));
                assertThat(captured.get(3)).isEqualTo(List.of(List.of("k", "v"), List.of("a", "1")));
                assertThat(captured.get(4).toString()).isEqualTo("RED");
                assertThat(captured.get(5).toString()).isEqualTo("BLUE");
                assertThat(captured.get(6).toString()).isEqualTo("Payload[format=json, body={}]");
                assertThat(captured.get(7).toString()).isEqualTo("Payload[format=yaml, body=a: 1]");
                assertThat(captured.get(8).toString()).isEqualTo("Payload[format=text, body=plain]");
            }
        }
    }

    @Test
    void rejectsNonPublicDiGlueAndOverlappingDocStringContentTypesWhileAllowingAllStaticHelpers() throws Exception {
        SourceFile pkgPrivateDi = new SourceFile(
                "com.vis.PackagePrivateGlue",
                """
                package com.vis;

                import io.pickleflow.processor.api.Glue;
                import io.pickleflow.processor.api.Step;

                @Glue
                class PackagePrivateGlue {
                    @Step("non public instance")
                    void instanceStep() {}
                }
                """);
        SourceFile privateCtorDi = new SourceFile(
                "com.vis.PrivateCtorGlue",
                """
                package com.vis;

                import io.pickleflow.processor.api.Glue;
                import io.pickleflow.processor.api.Step;

                @Glue
                public class PrivateCtorGlue {
                    private PrivateCtorGlue() {}

                    @Step("private ctor instance")
                    void instanceStep() {}
                }
                """);
        SourceFile overlappingDocs = new SourceFile(
                "com.vis.OverlappingDocs",
                """
                package com.vis;

                import io.pickleflow.processor.api.DocStringType;
                import io.pickleflow.processor.api.Glue;

                @Glue
                public class OverlappingDocs {
                    @DocStringType("json")
                    static String jsonA(String raw) { return raw; }

                    @DocStringType({"XML", "json"})
                    static String jsonB(String raw) { return raw; }
                }
                """);

        try (CompilationHarness.Result errResult = CompilationHarness.compile(
                tempDir.resolve("err"), pkgPrivateDi, privateCtorDi, overlappingDocs)) {
            assertThat(errResult.success()).isFalse();
            assertThat(errResult.errorMessages())
                    .anyMatch(m -> m.contains("DI-managed @Glue class com.vis.PackagePrivateGlue must be public"))
                    .anyMatch(m -> m.contains("DI-managed @Glue class com.vis.PrivateCtorGlue must be public"))
                    .anyMatch(m -> m.contains("Duplicate @DocStringType converter for java.lang.String"));
        }

        SourceFile staticOnlyHelper = new SourceFile(
                "com.vis.StaticOnlySteps",
                """
                package com.vis;

                import io.pickleflow.processor.api.Glue;
                import io.pickleflow.processor.api.Step;

                @Glue
                class StaticOnlySteps {
                    @Step("static helper step")
                    static void runStatic() {}
                }
                """);

        try (CompilationHarness.Result okResult = CompilationHarness.compile(tempDir.resolve("ok"), staticOnlyHelper)) {
            assertThat(okResult.errorMessages()).isEmpty();
            assertThat(okResult.success()).isTrue();
        }
    }

    @Test
    void fixesTagValueStealingEnumStrictnessNestedAnnotationsAndEqualsHashCode() throws Throwable {
        SourceFile modeSrc = new SourceFile(
                "com.tags.Mode",
                """
                package com.tags;

                public enum Mode { READ, READ_WRITE }
                """);
        SourceFile ownerSrc = new SourceFile(
                "com.tags.Owner",
                """
                package com.tags;

                public @interface Owner {
                    String name() default "core";
                }
                """);
        SourceFile lockSrc = new SourceFile(
                "com.tags.ResourceLock",
                """
                package com.tags;

                import io.pickleflow.gherkin.model.tag.Meta;
                import io.pickleflow.processor.api.Group;
                import java.lang.annotation.Retention;
                import java.lang.annotation.RetentionPolicy;

                @Meta(aliases = {"Cerradura"})
                @Group(strategy = Group.Strategy.SERIAL, concurrency = 1)
                @Retention(RetentionPolicy.RUNTIME)
                public @interface ResourceLock {
                    String value() default "global";
                    Mode mode() default Mode.READ_WRITE;
                }
                """);
        SourceFile richSrc = new SourceFile(
                "com.tags.RichMeta",
                """
                package com.tags;

                import io.pickleflow.gherkin.model.tag.Meta;
                import java.lang.annotation.Retention;
                import java.lang.annotation.RetentionPolicy;

                @Meta
                @Retention(RetentionPolicy.RUNTIME)
                public @interface RichMeta {
                    Mode[] modes() default {Mode.READ};
                    boolean strict() default false;
                    char grade() default 'A';
                    double ratio() default Double.NaN;
                    Owner owner() default @Owner(name = "team");
                }
                """);
        SourceFile retrySrc = new SourceFile(
                "com.tags.RetryMeta",
                """
                package com.tags;

                import io.pickleflow.gherkin.model.tag.Meta;
                import java.lang.annotation.Retention;
                import java.lang.annotation.RetentionPolicy;

                @Meta(aliases = {"Reintento"})
                @Retention(RetentionPolicy.RUNTIME)
                public @interface RetryMeta {
                    int maxAttempts() default 2;
                }
                """);
        SourceFile tagsAndGlue = new SourceFile(
                "com.tags.TagSemantics",
                """
                package com.tags;

                import io.pickleflow.processor.api.*;
                import java.util.List;

                @Glue
                public class TagSemantics {
                    private final List<Object> log;

                    public TagSemantics(List<Object> log) {
                        this.log = log;
                    }

                    @ResourceLock
                    @Around(scope = Around.Scope.GROUP, order = 0)
                    void groupWithSecondTag(
                            ResourceLock lock,
                            RetryMeta retry,
                            io.pickleflow.platform.api.Context ctx,
                            io.pickleflow.platform.api.Invocation next) throws Throwable {
                        log.add("lock=" + lock.value() + ":" + lock.mode());
                        log.add("retry=" + retry.maxAttempts());
                        next.proceed(ctx);
                    }

                    @Around(scope = Around.Scope.SCENARIO, order = 0)
                    void impliedMetaWhere(
                            RetryMeta retry,
                            io.pickleflow.platform.api.Context ctx,
                            io.pickleflow.platform.api.Invocation next) throws Throwable {
                        log.add("implied=" + retry.maxAttempts());
                        next.proceed(ctx);
                    }
                }
                """);

        try (CompilationHarness.Result result = CompilationHarness.compile(
                tempDir, modeSrc, ownerSrc, lockSrc, richSrc, retrySrc, tagsAndGlue)) {
            assertThat(result.errorMessages()).isEmpty();
            assertThat(result.success()).isTrue();
            assertThat(result.readGeneratedSource("com.tags.$RichMeta_TagConverter$"))
                    .doesNotContain("java.lang.reflect.Array")
                    .contains("return of(TagValues.values(TYPE, tag));")
                    .contains("Double.longBitsToDouble(" + Double.doubleToLongBits(Double.NaN) + "L)");

            try (URLClassLoader loader = result.newClassLoader()) {
                @SuppressWarnings("unchecked")
                TagConverter<Annotation> lockConv = (TagConverter<Annotation>) loader
                        .loadClass("com.tags.$ResourceLock_TagConverter$")
                        .getDeclaredConstructor()
                        .newInstance();
                @SuppressWarnings("unchecked")
                TagConverter<Annotation> retryConv = (TagConverter<Annotation>) loader
                        .loadClass("com.tags.$RetryMeta_TagConverter$")
                        .getDeclaredConstructor()
                        .newInstance();
                @SuppressWarnings("unchecked")
                TagConverter<Annotation> richConv = (TagConverter<Annotation>) loader
                        .loadClass("com.tags.$RichMeta_TagConverter$")
                        .getDeclaredConstructor()
                        .newInstance();

                Context ctx = newContext("root", new TestObjects(null), new TestEvents());

                // Multi-attribute @ResourceLock(mode = READ): value() must stay "global", NOT "READ"
                Annotation lockNamedMode = lockConv.convert(Tag.of("ResourceLock", Map.of("mode", "Mode.read")), ctx);
                assertThat(lockNamedMode.annotationType().getMethod("value").invoke(lockNamedMode)).isEqualTo("global");
                assertThat(lockNamedMode.annotationType().getMethod("mode").invoke(lockNamedMode).toString()).isEqualTo("READ");

                // Single-attribute @RetryMeta(typo = 99): never steals 99 for maxAttempts; TagValues rejects the typo
                org.assertj.core.api.Assertions.assertThatThrownBy(() ->
                        retryConv.convert(Tag.of("RetryMeta", Map.of("typo", 99)), ctx))
                        .isInstanceOf(io.pickleflow.gherkin.model.tag.MetaTagException.class)
                        .hasMessageContaining("has no attribute typo");

                // Qualified/case-insensitive enum array, char, NaN, nested annotation, and equals/hashCode
                Annotation richA = richConv.convert(Tag.of("RichMeta", Map.of(
                        "modes", List.of("Mode.read_write", "READ"),
                        "strict", "true",
                        "grade", "B",
                        "owner", Map.of("name", "platform"))), ctx);
                Annotation richB = richConv.convert(Tag.of("RichMeta", Map.of(
                        "modes", List.of("READ_WRITE", "read"),
                        "strict", true,
                        "grade", 'B',
                        "owner", Map.of("name", "platform"))), ctx);
                assertThat(richA).isEqualTo(richB);
                assertThat(richA.hashCode()).isEqualTo(richB.hashCode());
                assertThat(Double.isNaN((double) richA.annotationType().getMethod("ratio").invoke(richA))).isTrue();
                Annotation nestedOwner = (Annotation) richA.annotationType().getMethod("owner").invoke(richA);
                assertThat(nestedOwner.annotationType().getMethod("name").invoke(nestedOwner)).isEqualTo("platform");

                // Strict validation rejects invalid booleans and fractional integers
                org.assertj.core.api.Assertions.assertThatThrownBy(() ->
                        richConv.convert(Tag.of("RichMeta", Map.of("strict", "maybe")), ctx))
                        .isInstanceOf(io.pickleflow.gherkin.model.tag.MetaTagException.class)
                        .hasMessageContaining("'strict'");
                org.assertj.core.api.Assertions.assertThatThrownBy(() ->
                        retryConv.convert(Tag.of("RetryMeta", Map.of("maxAttempts", "2.5")), ctx))
                        .isInstanceOf(io.pickleflow.gherkin.model.tag.MetaTagException.class)
                        .hasMessageContaining("'maxAttempts'");

                // Glue check: aliases, implied @Meta where, and distinct bucket vs secondary tag resolution
                GlueProvider lockProvider = (GlueProvider) loader
                        .loadClass("com.tags.$ResourceLock_Glue$")
                        .getDeclaredConstructor()
                        .newInstance();
                assertThat(lockProvider.definition().groupTags().get(0).aliases()).containsExactly("Cerradura");

                GlueProvider provider = (GlueProvider) loader
                        .loadClass("com.tags.$TagSemantics_Glue$")
                        .getDeclaredConstructor()
                        .newInstance();
                assertThat(result.readGeneratedSource("com.tags.$TagSemantics_Glue$").lines()
                        .filter(line -> line.contains("WHERE_2 = Queries.parse(")))
                        .singleElement(org.assertj.core.api.InstanceOfAssertFactories.STRING)
                        .contains("RetryMeta")
                        .contains("Reintento");
                assertThat(result.readGeneratedSource("com.tags.$TagSemantics_Glue$"))
                        .contains("if (scope == Around.Scope.SCENARIO && target.matches(WHERE_2)) {");

                List<Object> log = new CopyOnWriteArrayList<>();
                TestObjects objects = new TestObjects(null);
                Class<?> glueCls = loader.loadClass("com.tags.TagSemantics");
                objects.registerRaw(glueCls, glueCls.getDeclaredConstructor(List.class).newInstance(log));

                wired(provider, stubTarget(Tag.of("ResourceLock", "inventory"), Tag.of("RetryMeta", Map.of("value", 5))),
                        "GROUP:around:0")
                        .execute(newContext("group", objects, new TestEvents()), c -> log.add("done"));
                assertThat(log).containsExactly("lock=inventory:READ_WRITE", "retry=5", "done");
            }
        }
    }

    @Test
    void enforcesPackageWhereBuiltInCaptureTypesBodyConflictCrossPkgVisibilityAndOnEventExceptions() throws Exception {
        SourceFile pkgInfo = new SourceFile(
                "com.pkgwhere.package-info",
                """
                @io.pickleflow.processor.api.Where("@pkgTag")
                package com.pkgwhere;
                """);
        SourceFile pkgStep = new SourceFile(
                "com.pkgwhere.PkgSteps",
                """
                package com.pkgwhere;

                import io.pickleflow.processor.api.*;

                @Glue
                public class PkgSteps {
                    @Step("pkg scoped")
                    public static void scoped() {}
                }
                """);

        try (CompilationHarness.Result pkgResult = CompilationHarness.compile(tempDir.resolve("pkg"), pkgInfo, pkgStep)) {
            assertThat(pkgResult.errorMessages()).isEmpty();
            assertThat(pkgResult.success()).isTrue();
            assertThat(pkgResult.readGeneratedSource("com.pkgwhere.$PkgSteps_Glue$"))
                    .contains("Queries.parse(\"@pkgTag\")");
        }

        SourceFile pkgPrivateConv = new SourceFile(
                "com.conva.SecretConverter",
                """
                package com.conva;

                import io.pickleflow.processor.api.Glue;
                import io.pickleflow.processor.api.ParameterType;

                @Glue
                public class SecretConverter {
                    @ParameterType(value = "token", regexps = {"\\\\w+"})
                    static String parseToken(String raw) { return raw; }
                }
                """);
        SourceFile crossPkgErrors = new SourceFile(
                "com.stepsb.BrokenSteps",
                """
                package com.stepsb;

                import io.pickleflow.gherkin.model.DataTable;
                import io.pickleflow.gherkin.model.DocString;
                import io.pickleflow.platform.api.Event;
                import io.pickleflow.processor.api.*;
                import java.io.IOException;

                record PingEvent(java.time.Instant timestamp) implements Event {}

                @Glue
                public class BrokenSteps {
                    @Step("bad string int {string}")
                    public void badStringInt(int n) {}

                    @Step("bad string bool {string}")
                    public void badStringBool(boolean flag) {}

                    @Step("bad double int {double}")
                    public void badDoubleInt(int n) {}

                    @Step("both body args")
                    public void bothBodyArgs(DataTable table, DocString doc) {}

                    @Step("uses secret {token}")
                    public void usesSecret(String tok) {}

                    @OnEvent
                    public void checkedListener(PingEvent e) throws IOException {}
                }
                """);

        try (CompilationHarness.Result errResult = CompilationHarness.compile(
                tempDir.resolve("errs"), pkgPrivateConv, crossPkgErrors)) {
            assertThat(errResult.success()).isFalse();
            assertThat(errResult.errorMessages())
                    .anyMatch(m -> m.contains("incompatible with '{string}'"))
                    .anyMatch(m -> m.contains("incompatible with '{double}'"))
                    .anyMatch(m -> m.contains("at most one DataTable or DocString"))
                    .anyMatch(m -> m.contains("must be public"))
                    .anyMatch(m -> m.contains("must not declare checked exception"));
        }
    }

    @Test
    void emitsZeroReflectionGlueFactoriesAndRespectsInjectAndGenerics() throws Throwable {
        SourceFile injectAnn = new SourceFile(
                "jakarta.inject.Inject",
                """
                package jakarta.inject;

                import java.lang.annotation.Retention;
                import java.lang.annotation.RetentionPolicy;

                @Retention(RetentionPolicy.RUNTIME)
                public @interface Inject {}
                """);
        SourceFile state = new SourceFile(
                "com.factory.CartState",
                """
                package com.factory;

                public class CartState {
                    public String label = "init";
                }
                """);
        SourceFile simpleGlue = new SourceFile(
                "com.factory.SimpleGlue",
                """
                package com.factory;

                import io.pickleflow.processor.api.Step;

                public class SimpleGlue {
                    @Step("simple step")
                    public void go() {}
                }
                """);
        SourceFile concreteDepGlue = new SourceFile(
                "com.factory.ConcreteDepGlue",
                """
                package com.factory;

                import io.pickleflow.processor.api.Step;
                import jakarta.inject.Inject;

                public class ConcreteDepGlue {
                    private final CartState state;

                    public ConcreteDepGlue() {
                        throw new AssertionError("No-arg constructor must not be chosen over @Inject");
                    }

                    @Inject
                    public ConcreteDepGlue(CartState state) {
                        this.state = state;
                    }

                    @Step("concrete step")
                    public void check() {
                        state.label = "wired";
                    }
                }
                """);
        SourceFile genericGlue = new SourceFile(
                "com.factory.GenericGlue",
                """
                package com.factory;

                import io.pickleflow.processor.api.Step;
                import java.util.List;

                public class GenericGlue {
                    public GenericGlue(List<String> items) {}

                    @Step("generic step")
                    public void work() {}
                }
                """);

        try (CompilationHarness.Result result = CompilationHarness.compile(
                tempDir, injectAnn, state, simpleGlue, concreteDepGlue, genericGlue)) {
            assertThat(result.success())
                    .as("errors=%s", result.errorMessages())
                    .isTrue();

            String simpleGenerated = result.readGeneratedSource("com.factory.$SimpleGlue_Glue$");
            assertThat(simpleGenerated)
                    .contains("ctx.objects().registerFactory(SimpleGlue.class, $SimpleGlue_Glue$::create);")
                    .contains("public static SimpleGlue create(ObjectFactory objects)")
                    .contains("return new SimpleGlue();");

            String depGenerated = result.readGeneratedSource("com.factory.$ConcreteDepGlue_Glue$");
            assertThat(depGenerated)
                    .contains("ctx.objects().registerFactory(ConcreteDepGlue.class, $ConcreteDepGlue_Glue$::create);")
                    .contains("return new ConcreteDepGlue(instance(objects, CartState.class));");

            String genericGenerated = result.readGeneratedSource("com.factory.$GenericGlue_Glue$");
            assertThat(genericGenerated).contains("ctx.objects().register(GenericGlue.class);");
            assertThat(genericGenerated).doesNotContain("new GenericGlue");

            try (URLClassLoader loader = result.newClassLoader()) {
                Class<?> stateClass = loader.loadClass("com.factory.CartState");

                GlueProvider depProvider = (GlueProvider) loader
                        .loadClass("com.factory.$ConcreteDepGlue_Glue$")
                        .getDeclaredConstructor()
                        .newInstance();

                Object stateInstance = stateClass.getDeclaredConstructor().newInstance();
                TestObjects objects = new TestObjects(null);
                objects.registerRaw(stateClass, stateInstance);

                depProvider.definition().steps().get(0).invoker().invoke(
                        newContext("dep", objects, new TestEvents()),
                        stubCall(List.of(), null, null, null));
                assertThat(stateClass.getField("label").get(stateInstance)).isEqualTo("wired");
            }
        }
    }

    private static GlueProvider provider(ClassLoader loader, String className) throws ReflectiveOperationException {
        return (GlueProvider) loader.loadClass(className).getDeclaredConstructor().newInstance();
    }

    /** A middleware a provider wired, labelled {@code SCOPE:suiteMethod:order}. */
    private record Wired(String label, Middleware middleware) {}

    /** Every middleware {@code provider} wires onto a node of each scope, in wiring order. */
    private static List<Wired> wireAll(GlueProvider provider, ScopeTarget target) {
        List<Wired> wired = new java.util.ArrayList<>();
        for (Around.Scope scope : Around.Scope.values()) {
            RecordingSuite node = new RecordingSuite(scope, wired);
            assertThat(provider.wire(scope, node, target)).isSameAs(node);
        }
        return wired;
    }

    /** The one middleware {@code provider} wires as {@code label}. */
    private static Middleware wired(GlueProvider provider, ScopeTarget target, String label) {
        return wireAll(provider, target).stream()
                .filter(around -> around.label().equals(label))
                .map(Wired::middleware)
                .reduce((first, second) -> {
                    throw new AssertionError("Wired twice: " + label);
                })
                .orElseThrow(() -> new AssertionError("Not wired: " + label));
    }

    /** A tree node that only records what is wired onto it. */
    private static final class RecordingSuite implements Suite {
        private final Around.Scope scope;
        private final List<Wired> wired;

        private RecordingSuite(Around.Scope scope, List<Wired> wired) {
            this.scope = scope;
            this.wired = wired;
        }

        private Suite record(String method, int order, Middleware middleware) {
            wired.add(new Wired(scope + ":" + method + ":" + order, middleware));
            return this;
        }

        @Override public Suite around(int order, Middleware middleware) { return record("around", order, middleware); }
        @Override public Suite aroundWorker(int order, Middleware middleware) { return record("aroundWorker", order, middleware); }
        @Override public Suite aroundEach(int order, Middleware middleware) { return record("aroundEach", order, middleware); }
        @Override public Suite add(Node child) { throw new UnsupportedOperationException(); }
        @Override public Suite add(String name, Invocation action) { throw new UnsupportedOperationException(); }
        @Override public String name() { return scope.name(); }
        @Override public Status run(Context context) { throw new UnsupportedOperationException(); }
        @Override public void proceed(Context context) { throw new UnsupportedOperationException(); }
    }

    private static ScopeTarget stubTarget(Tag groupTag, Tag retryTag) {
        return new ScopeTarget() {
            @Override public Feature feature() { return null; }
            @Override public Rule rule() { return null; }
            @Override public Scenario scenario() { return null; }
            @Override public Tag groupTag() { return groupTag; }
            @Override public Tag requireTag(String name, String... aliases) {
                return name.equals(retryTag.nameWithoutPrefix()) ? retryTag : groupTag;
            }
            @Override public boolean matches(QueryExpression where) { return true; }
            @Override public boolean inGroup(Class<? extends Annotation> groupTagType) { return true; }
        };
    }

    private static StepCall stubCall(
            List<String> captures,
            DataTable table,
            DocString doc,
            Tag retryTag) {
        return new StepCall() {
            @Override public Feature feature() { return null; }
            @Override public Rule rule() { return null; }
            @Override public Scenario scenario() { return null; }
            @Override public StepNode step() { return null; }
            @Override public String capture(int index) { return captures.get(index); }
            @Override public String unquotedCapture(int index) {
                String raw = captures.get(index);
                return raw.length() >= 2 && raw.startsWith("\"") && raw.endsWith("\"")
                        ? raw.substring(1, raw.length() - 1)
                        : raw;
            }
            @Override public DataTable dataTable() { return table; }
            @Override public DocString docString() { return doc; }
            @Override public Tag requireTag(String name, String... aliases) { return retryTag; }
        };
    }

    private static Context newContext(String name, ObjectFactory objects, EventPublisher events) {
        Configuration config = new Configuration() {
            @Override
            public <T> Optional<T> get(String key, Class<T> clazz) {
                return "cents.multiplier".equals(key) ? Optional.of(clazz.cast(100)) : Optional.empty();
            }

            @Override
            public <T> List<T> getList(String key, Class<T> elementType) {
                return List.of();
            }
        };
        ExpressionEngine engine = new ExpressionEngine() {
            @Override
            public <T> Optional<T> evaluate(String expr, ExpressionContext ctx, Class<T> clazz) {
                return Optional.empty();
            }
        };
        return new Context() {
            @Override public String name() { return name; }
            @Override public Configuration configuration() { return config; }
            @Override public ObjectFactory objects() { return objects; }
            @Override public ExpressionEngine expressions() { return engine; }
            @Override public EventPublisher events() { return events; }
        };
    }

    private static final class TestEvents implements EventPublisher, EventSource {
        private record Sub<T extends Event>(Class<T> type, int order, long seq, Consumer<T> listener) {}

        private final List<Sub<?>> subs = new CopyOnWriteArrayList<>();
        private long seq;

        @Override
        public void publish(Event event) {
            subs.stream()
                    .filter(s -> s.type().isInstance(event))
                    .sorted(Comparator.<Sub<?>>comparingInt(Sub::order).thenComparingLong(Sub::seq))
                    .forEach(s -> notifySub(s, event));
        }

        private static <T extends Event> void notifySub(Sub<T> sub, Event event) {
            sub.listener().accept(sub.type().cast(event));
        }

        @Override
        public synchronized <T extends Event> void subscribe(Class<T> type, int order, Consumer<T> listener) {
            subs.add(new Sub<>(type, order, seq++, listener));
        }
    }

    private static final class TestObjects implements ObjectFactory {
        private final TestObjects parent;
        private final Map<Class<?>, Object> byType = new ConcurrentHashMap<>();

        private TestObjects(TestObjects parent) {
            this.parent = parent;
        }

        void registerRaw(Class<?> type, Object instance) {
            byType.put(type, instance);
        }

        @Override
        public <T> Optional<T> get(Class<T> type) {
            Object v = byType.get(type);
            if (v != null) {
                return Optional.of(type.cast(v));
            }
            return parent != null ? parent.get(type) : Optional.empty();
        }

        @Override
        public <T> Optional<T> get(Class<T> type, String name) {
            return Optional.empty();
        }

        @Override
        public void register(Class<?> type) {}

        @Override
        public <T> void register(Class<T> type, T instance) {
            byType.put(type, type.cast(instance));
        }

        @Override
        public <T> void register(Class<T> type, String name, T instance) {}

        @Override
        public <T> void registerFactory(Class<T> type, Function<? super ObjectFactory, ? extends T> factory) {
            register(type, factory.apply(this));
        }

        @Override
        public ObjectFactory openScope() {
            return new TestObjects(this);
        }

        @Override
        public void close() {}
    }
}
