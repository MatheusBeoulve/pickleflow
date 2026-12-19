package io.pickleflow.gherkin.model.vocabulary;

import io.pickleflow.gherkin.model.Location;
import io.pickleflow.gherkin.model.SourceLocation;
import io.pickleflow.gherkin.model.ValueSyntax;
import io.pickleflow.gherkin.model.dialect.GherkinDialect;
import io.pickleflow.gherkin.model.dialect.TestDialects;
import io.pickleflow.gherkin.model.step.ParameterTypeSchema;
import io.pickleflow.gherkin.model.step.StepType;
import io.pickleflow.gherkin.model.tag.AttributeType;
import io.pickleflow.gherkin.model.tag.MetaTarget;
import io.pickleflow.gherkin.model.tag.TagAttribute;
import io.pickleflow.gherkin.model.tag.TagType;
import org.assertj.core.groups.Tuple;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

class VocabulariesTest {

    private static final TagType ISSUE = new TagType("com.acme.Issue", "Issue", List.of(), "",
            List.of(MetaTarget.values()), false, "",
            List.of(TagAttribute.of("value", AttributeType.of(AttributeType.Kind.STRING), null)));

    private static final TagType RETRY = new TagType("com.acme.Retry", "Retry", List.of("Reintentar"),
            "Retries a flaky scenario",
            List.of(MetaTarget.SCENARIO), true, "use @Flaky", List.of(
            TagAttribute.of("grade", AttributeType.of(AttributeType.Kind.CHAR), 'A'),
            TagAttribute.of("issues", AttributeType.tagOf("Issue", ISSUE).arrayOf(), List.of()),
            TagAttribute.of("mode", AttributeType.enumOf("Mode", List.of("READ", "WRITE")), "WRITE"),
            new TagAttribute("value", AttributeType.of(AttributeType.Kind.INT), 3, List.of("maxAttempts")),
            TagAttribute.of("weight", AttributeType.of(AttributeType.Kind.FLOAT), 1.5f)));

    private static final ParameterTypeSchema COLOR = new ParameterTypeSchema("$color",
            List.of("(red)", "(green|blue)ish"), 1, "\\", "Color", "Supported palette color", "blueish",
            new SourceLocation("../src/shop/Colors.java", new Location(12, 5), "shop.Colors#color"));

    private static final GherkinVocabulary.Converter CART_ROWS = new GherkinVocabulary.Converter(
            GherkinVocabulary.Converter.Kind.DATA_TABLE, "", "List", List.of("CartSteps#items"),
            new SourceLocation("../src/shop/Rows.java", new Location(20, 5), "shop.Rows#rows"));

    private static final StepType GIVEN_CART = new StepType("CartSteps#items", StepType.Kind.GIVEN,
            "a cart with {int} $color items", StepType.PatternKind.EXPRESSION,
            List.of(StepType.Parameter.of("count", "int"), StepType.Parameter.of("color", "Color")),
            StepType.Argument.DATA_TABLE, "Seeds the shopping cart", "Use @v2 step instead")
            .withTable(new StepType.TableHeader(List.of("sku", "quantity"), true));

    private static final StepType WHEN_PAY = new StepType("PaySteps#pay", StepType.Kind.WHEN,
            "^I pay (\\d+) dollars$", StepType.PatternKind.REGEX,
            List.of(StepType.Parameter.of("amount", "int")),
            StepType.Argument.NONE, "Submits payment", "")
            .withWhere("@Env(\"prod\")");

    private static final GherkinVocabulary VOCABULARY = GherkinVocabulary.builder()
            .dialects(TestDialects.all().with(GherkinDialect.builder("tlh", "Klingon", "tlhIngan")
                    .featureKeywords("Qap").scenarioKeywords("lut").givenKeywords("ghu'").build(), "klingon"))
            .tagType(RETRY).tagType(ISSUE)
            .stepType(GIVEN_CART).stepType(WHEN_PAY)
            .parameterType(COLOR)
            .docStringTypes(List.of("json", "sql"))
            .converters(List.of(CART_ROWS, new GherkinVocabulary.Converter(GherkinVocabulary.Converter.Kind.DOC_STRING,
                    "json", "", List.of(), null)))
            .valueSyntax(ValueSyntax.builder().placeholder("{{", "}}").placeholderDefault("|").noExpressions().build())
            .variable("gateway.url", "The payment gateway")
            .origin(new GherkinVocabulary.Origin("PickleFlow test", "2026-11-19T10:00:00Z", "abc123")).build();

    @Test
    void readsWhatItWrites() {
        Vocabularies.Reading reading = Vocabularies.read(Vocabularies.write(VOCABULARY));

        assertThat(reading.problems()).isEmpty();
        GherkinVocabulary read = reading.vocabulary();
        assertThat(read.tagTypes()).isEqualTo(VOCABULARY.tagTypes());
        assertThat(read.stepTypes()).isEqualTo(VOCABULARY.stepTypes());
        assertThat(read.parameterTypes()).isEqualTo(VOCABULARY.parameterTypes());
        assertThat(read.stepType("CartSteps#items")).contains(GIVEN_CART);
        assertThat(read.parameterType("$color")).contains(COLOR);
        assertThat(read.dialects().dialects()).containsExactlyInAnyOrderElementsOf(VOCABULARY.dialects().dialects());
        assertThat(read.dialects().find("klingon")).map(GherkinDialect::languageCode).contains("tlh");
        assertThat(read.docStringTypes()).containsExactly("json", "sql");
        assertThat(read.converters()).isEqualTo(VOCABULARY.converters());
        assertThat(read.valueSyntax()).isEqualTo(VOCABULARY.valueSyntax());
        assertThat(read.variables()).isEqualTo(VOCABULARY.variables());
        assertThat(read.origin()).isEqualTo(VOCABULARY.origin());
        assertThat(read.tagType("@reintentar")).contains(RETRY);
    }

    @Test
    @SuppressWarnings("unchecked")
    void leavesOutAConverterOfAKindItDoesNotKnow() {
        Map<String, Object> data = Vocabularies.write(VOCABULARY);
        ((List<Map<String, Object>>) data.get("converters")).get(1).put("kind", "SOMETHING_NEW");

        Vocabularies.Reading reading = Vocabularies.read(data);

        assertThat(reading.vocabulary().converters()).containsExactly(CART_ROWS);
        assertThat(reading.problems()).extracting(VocabularyProblem::path).containsExactly("converters[1].kind");
    }

    @Test
    @SuppressWarnings("unchecked")
    void validatesStepAndParameterTypesAndPreservesBackwardsCompatibility() {
        Map<String, Object> legacy = Vocabularies.write(VOCABULARY);
        legacy.remove("stepTypes");
        legacy.remove("parameterTypes");
        Vocabularies.Reading legacyReading = Vocabularies.read(legacy);
        assertThat(legacyReading.problems()).isEmpty();
        assertThat(legacyReading.vocabulary().stepTypes()).isEmpty();
        assertThat(legacyReading.vocabulary().parameterTypes()).isEqualTo(ParameterTypeSchema.defaults());

        Map<String, Object> invalidAndDup = Vocabularies.write(VOCABULARY);
        List<Object> steps = new ArrayList<>((List<Object>) invalidAndDup.get("stepTypes"));
        steps.add(steps.get(0));
        Map<String, Object> badStep = new LinkedHashMap<>((Map<String, Object>) steps.get(1));
        badStep.put("id", "bad#step");
        badStep.put("kind", "NOT_A_KIND");
        steps.add(badStep);
        invalidAndDup.put("stepTypes", steps);

        List<Object> params = new ArrayList<>((List<Object>) invalidAndDup.get("parameterTypes"));
        int duplicateAt = params.size();
        params.add(params.get(0));
        invalidAndDup.put("parameterTypes", params);

        Vocabularies.Reading reading = Vocabularies.read(invalidAndDup);
        assertThat(reading.vocabulary().stepTypes()).containsExactly(GIVEN_CART, WHEN_PAY);
        assertThat(reading.vocabulary().parameterTypes()).isEqualTo(VOCABULARY.parameterTypes());
        assertThat(reading.problems()).extracting(VocabularyProblem::code, VocabularyProblem::path)
                .containsExactly(
                        Tuple.tuple(VocabularyProblem.Code.DUPLICATE, "stepTypes[2]"),
                        Tuple.tuple(VocabularyProblem.Code.INVALID, "stepTypes[3].kind"),
                        Tuple.tuple(VocabularyProblem.Code.DUPLICATE, "parameterTypes[" + duplicateAt + "]"));
    }

    @Test
    void parameterTypesGivenAreTheWholeSetEachKnownByItsPlaceholder() {
        Vocabularies.Reading reading = Vocabularies.read(Map.of("format", Vocabularies.FORMAT, "parameterTypes", List.of(
                Map.of("placeholder", "{money}", "regexps", List.of("\\d+")),
                Map.of("placeholder", "$cash", "regexps", List.of("\\d+"), "type", "long"),
                Map.of("placeholder", "$cash", "regexps", List.of("\\d"), "type", "long"),
                Map.of("regexps", List.of("\\d")))));

        assertThat(reading.vocabulary().parameterTypes()).containsExactly(
                new ParameterTypeSchema("{money}", List.of("\\d+"), 0, "", ParameterTypeSchema.ANY, ""),
                new ParameterTypeSchema("$cash", List.of("\\d+"), 0, "", "long", ""));
        assertThat(reading.problems()).extracting(VocabularyProblem::code, VocabularyProblem::path, VocabularyProblem::message)
                .containsExactly(
                        Tuple.tuple(VocabularyProblem.Code.DUPLICATE, "parameterTypes[2]",
                                "parameter type $cash repeats an earlier parameter type"),
                        Tuple.tuple(VocabularyProblem.Code.MISSING, "parameterTypes[3].placeholder",
                                "expected text, found nothing"));
        assertThat(Vocabularies.write(reading.vocabulary()).get("parameterTypes")).isEqualTo(List.of(
                Map.of("placeholder", "{money}", "regexps", List.of("\\d+"), "valueGroup", 0, "escape", "",
                        "type", "any", "description", ""),
                Map.of("placeholder", "$cash", "regexps", List.of("\\d+"), "valueGroup", 0, "escape", "",
                        "type", "long", "description", "")));
    }

    @Test
    void aParameterTypeOrStepTypeThatCannotWorkIsLeftOutAndReportedAtItsOwnPath() {
        Map<String, Object> data = new LinkedHashMap<>(Vocabularies.write(VOCABULARY));
        data.put("parameterTypes", List.of(Map.of("placeholder", "{int}", "regexps", List.of("\\d+"), "valueGroup", 1),
                Map.of("placeholder", "{word}", "regexps", List.of("\\w+"), "valueGroup", -1),
                Map.of("placeholder", "{bad}", "regexps", List.of("[oops")),
                Map.of("placeholder", "{code}", "regexps", List.of("\\w+"), "valueGroup", 1.5, "escape", "\\"),
                Map.of("placeholder", "$amount", "regexps", List.of("\\d+"), "escape", "~~")));

        Vocabularies.Reading reading = Vocabularies.read(data);

        assertThat(reading.problems()).extracting(VocabularyProblem::code, VocabularyProblem::path)
                .containsExactly(
                        Tuple.tuple(VocabularyProblem.Code.INVALID, "parameterTypes[0]"),
                        Tuple.tuple(VocabularyProblem.Code.WRONG_TYPE, "parameterTypes[1].valueGroup"),
                        Tuple.tuple(VocabularyProblem.Code.INVALID, "parameterTypes[2]"),
                        Tuple.tuple(VocabularyProblem.Code.WRONG_TYPE, "parameterTypes[3].valueGroup"),
                        Tuple.tuple(VocabularyProblem.Code.INVALID, "parameterTypes[4]"));
        assertThat(reading.problems()).extracting(VocabularyProblem::message).contains(
                "parameter type {int} has no group 1 in its regexp '\\d+'",
                "the escape of parameter type $amount is more than one character");
        assertThat(reading.problems().get(2).message()).startsWith("parameter type {bad} has an invalid regexp '[oops'");
        assertThat(reading.vocabulary().parameterTypes()).isEmpty();
        assertThat(reading.vocabulary().stepTypes()).as("with no parameter types, {int} and $color are plain text")
                .containsExactly(GIVEN_CART, WHEN_PAY);

        data.put("parameterTypes", List.of(Map.of("placeholder", "{int}", "regexps", List.of("\\d+")),
                Map.of("placeholder", "$amount", "regexps", List.of("\\d+"))));
        Vocabularies.Reading typo = Vocabularies.read(data);
        assertThat(typo.problems()).extracting(VocabularyProblem::path, VocabularyProblem::message).containsExactly(
                Tuple.tuple("stepTypes[0].pattern", "Unknown parameter type '$color' in step expression"
                        + " 'a cart with {int} $color items'"));
    }

    @Test
    void readsValuesAsAJsonParserGivesThem() {
        Map<String, Object> data = Vocabularies.write(VOCABULARY);
        Map<String, Object> attribute = attribute(data, 3);
        attribute.put("default", new BigDecimal("3"));
        data.put("format", 1L);

        Vocabularies.Reading reading = Vocabularies.read(data);

        assertThat(reading.problems()).isEmpty();
        assertThat(reading.vocabulary().tagTypes()).isEqualTo(VOCABULARY.tagTypes());
    }

    @Test
    void refusesFormatsItDoesNotKnow() {
        Map<String, Object> data = Vocabularies.write(VOCABULARY);
        data.put("format", 2);

        Vocabularies.Reading reading = Vocabularies.read(data);

        assertThat(reading.vocabulary()).isEqualTo(GherkinVocabulary.standard());
        assertThat(reading.problems()).extracting(VocabularyProblem::code)
                .containsExactly(VocabularyProblem.Code.UNSUPPORTED_FORMAT);
        assertThat(Vocabularies.read("nonsense").problems()).extracting(VocabularyProblem::code)
                .containsExactly(VocabularyProblem.Code.WRONG_TYPE);
        assertThat(Vocabularies.read(null).problems()).isNotEmpty();
    }

    @Test
    void leavesOutWhatIsWrongAndReadsTheRest() {
        Map<String, Object> data = Vocabularies.write(VOCABULARY);
        attribute(data, 3).put("default", "three");
        data.put("unknown", List.of("ignored"));
        data.put("docStringTypes", "json");

        Vocabularies.Reading reading = Vocabularies.read(data);

        assertThat(reading.vocabulary().tagTypes()).containsExactly(ISSUE);
        assertThat(reading.vocabulary().docStringTypes()).isEmpty();
        assertThat(reading.vocabulary().variables()).isEqualTo(VOCABULARY.variables());
        assertThat(reading.problems()).extracting(VocabularyProblem::code, VocabularyProblem::path).containsExactly(
                Tuple.tuple(VocabularyProblem.Code.INVALID, "tagTypes[0].attributes[3].default"),
                Tuple.tuple(VocabularyProblem.Code.WRONG_TYPE, "docStringTypes"));
    }

    @Test
    void writesWhereATagIsRequiredOnlyWhenItIsAndReadsItBack() {
        TagType owner = new TagType("demo.Owner", "Owner", List.of(), "", List.of(MetaTarget.FEATURE), false, "",
                List.of(), List.of(MetaTarget.FEATURE));
        GherkinVocabulary vocabulary = GherkinVocabulary.builder().tagTypes(List.of(RETRY, owner)).build();

        Map<String, Object> data = Vocabularies.write(vocabulary);
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> types = (List<Map<String, Object>>) data.get("tagTypes");

        assertThat(types.get(0)).doesNotContainKey("required");
        assertThat(types.get(1)).containsEntry("required", List.of("FEATURE"));
        Vocabularies.Reading reading = Vocabularies.read(data);
        assertThat(reading.problems()).isEmpty();
        assertThat(reading.vocabulary().tagTypes()).containsExactly(RETRY, owner);
    }

    @Test
    void leavesOutATagTypeRequiredWhereItCannotBe() {
        Map<String, Object> unknown = new LinkedHashMap<>(Map.of("name", "Owner", "required", List.of("EVERYWHERE")));
        Map<String, Object> unreachable = new LinkedHashMap<>(Map.of("name", "Risk", "targets", List.of("EXAMPLES"),
                "required", List.of("SCENARIO")));

        Vocabularies.Reading reading = Vocabularies.read(Map.of("format", Vocabularies.FORMAT,
                "tagTypes", List.of(unknown, unreachable)));

        assertThat(reading.vocabulary().tagTypes()).isEmpty();
        assertThat(reading.problems()).extracting(VocabularyProblem::code, VocabularyProblem::path).containsExactly(
                Tuple.tuple(VocabularyProblem.Code.INVALID, "tagTypes[0].required[0]"),
                Tuple.tuple(VocabularyProblem.Code.INVALID, "tagTypes[1]"));
    }

    @Test
    void reportsTagTypesThatClash() {
        Map<String, Object> data = Vocabularies.write(VOCABULARY);
        @SuppressWarnings("unchecked")
        List<Object> types = new ArrayList<>((List<Object>) data.get("tagTypes"));
        types.add(types.get(1));
        data.put("tagTypes", types);

        Vocabularies.Reading reading = Vocabularies.read(data);

        assertThat(reading.vocabulary().tagTypes()).containsExactly(RETRY, ISSUE);
        assertThat(reading.problems()).extracting(VocabularyProblem::code)
                .containsExactly(VocabularyProblem.Code.DUPLICATE);
    }

    @Test
    void refusesDataTooLargeToBeAVocabulary() {
        Object deep = "bottom";
        for (int i = 0; i < Vocabularies.MAX_DEPTH + 5; i++) {
            deep = List.of(deep);
        }
        Map<String, Object> data = Vocabularies.write(VOCABULARY);
        data.put("unknown", deep);
        assertThat(Vocabularies.read(data).problems()).extracting(VocabularyProblem::code)
                .containsExactly(VocabularyProblem.Code.TOO_LARGE);

        Map<String, Object> longText = Vocabularies.write(VOCABULARY);
        longText.put("docStringTypes", List.of("x".repeat(Vocabularies.MAX_TEXT + 1)));
        assertThat(Vocabularies.read(longText).problems()).extracting(VocabularyProblem::code)
                .containsExactly(VocabularyProblem.Code.TOO_LARGE);

        List<String> full = Collections.nCopies(Vocabularies.MAX_ENTRIES, "x");
        Map<String, Object> many = Vocabularies.write(VOCABULARY);
        many.put("unknown", Collections.nCopies(Vocabularies.MAX_VALUES / Vocabularies.MAX_ENTRIES, full));
        assertThat(Vocabularies.read(many).problems())
                .extracting(VocabularyProblem::code, VocabularyProblem::message)
                .containsExactly(tuple(VocabularyProblem.Code.TOO_LARGE, "the data holds too many values"));
    }

    /** Vocabulary data comes from networks: whatever it holds, reading reports problems and never fails. */
    @Test
    void readsAnyEditOfVocabularyDataWithoutFailing() {
        Random random = new Random(42);
        Object[] replacements = {null, "", "x", 0, -1, 2.5, true, List.of(), Map.of(), List.of(1, "a"),
                Map.of("kind", "ENUM"), new BigDecimal("1e400"), Long.MAX_VALUE};
        for (int round = 0; round < 2000; round++) {
            Object data = Vocabularies.write(VOCABULARY);
            for (int edits = 1 + random.nextInt(4); edits > 0; edits--) {
                data = mutate(data, random, replacements);
            }
            Vocabularies.Reading reading = Vocabularies.read(data);
            assertThat(reading.vocabulary()).isNotNull();
        }
    }

    /** {@code data} with one value somewhere replaced, or one entry removed. */
    private static Object mutate(Object data, Random random, Object[] replacements) {
        if (data instanceof Map<?, ?> map && !map.isEmpty() && random.nextInt(4) != 0) {
            Map<Object, Object> copy = new LinkedHashMap<>(map);
            Object key = new ArrayList<>(copy.keySet()).get(random.nextInt(copy.size()));
            if (random.nextInt(6) == 0) {
                copy.remove(key);
            } else {
                Object value = copy.get(key);
                copy.put(key, value == null ? replacements[random.nextInt(replacements.length)]
                        : mutate(value, random, replacements));
            }
            return copy;
        }
        if (data instanceof List<?> list && !list.isEmpty() && random.nextInt(4) != 0) {
            List<Object> copy = new ArrayList<>(list);
            int index = random.nextInt(copy.size());
            if (random.nextInt(6) == 0) {
                copy.remove(index);
            } else {
                Object value = copy.get(index);
                copy.set(index, value == null ? replacements[random.nextInt(replacements.length)]
                        : mutate(value, random, replacements));
            }
            return copy;
        }
        return replacements[random.nextInt(replacements.length)];
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> attribute(Map<String, Object> data, int index) {
        List<Object> types = new ArrayList<>((List<Object>) data.get("tagTypes"));
        Map<String, Object> retry = new LinkedHashMap<>((Map<String, Object>) types.get(0));
        List<Object> attributes = new ArrayList<>((List<Object>) retry.get("attributes"));
        Map<String, Object> attribute = new LinkedHashMap<>((Map<String, Object>) attributes.get(index));
        attributes.set(index, attribute);
        retry.put("attributes", attributes);
        types.set(0, retry);
        data.put("tagTypes", types);
        return attribute;
    }
}
