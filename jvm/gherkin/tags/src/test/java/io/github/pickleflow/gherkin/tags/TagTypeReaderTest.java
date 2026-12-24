package io.github.pickleflow.gherkin.tags;

import io.github.pickleflow.annotation.api.AnnotationModel;
import io.github.pickleflow.annotation.api.ComposedAnnotations;
import io.github.pickleflow.gherkin.model.tag.AttributeType;
import io.github.pickleflow.gherkin.model.tag.MetaTarget;
import io.github.pickleflow.gherkin.model.tag.TagType;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

import static org.assertj.core.api.Assertions.assertThat;

class TagTypeReaderTest {

    private record FakeType(String fqn, String simple, List<FakeUsage> annotations,
                            List<AnnotationModel.Member> members,
                            Map<String, AttributeType> memberTypes) {}

    private record FakeUsage(String fqn, @Nullable FakeType type, Map<String, Object> values,
                             List<FakeUsage> repeated) {

        FakeUsage(String fqn, @Nullable FakeType type, Map<String, Object> values) {
            this(fqn, type, values, List.of());
        }
    }

    private static final class FakeModel implements TagTypeReader.TagAnnotationModel<FakeType, FakeUsage> {

        private final Map<String, FakeType> types = new HashMap<>();

        void register(FakeType type) {
            types.put(type.fqn(), type);
        }

        @Override
        public String binaryName(FakeType type) {
            return type.fqn();
        }

        @Override
        public String simpleName(FakeType type) {
            return type.simple();
        }

        @Override
        public List<FakeUsage> directAnnotations(FakeType type) {
            return type.annotations();
        }

        @Override
        public String annotationName(FakeUsage usage) {
            return usage.fqn();
        }

        @Override
        public @Nullable FakeType annotationType(FakeUsage usage) {
            return usage.type() != null ? usage.type() : types.get(usage.fqn());
        }

        @Override
        public Map<String, Object> annotationValues(FakeUsage usage) {
            return usage.values();
        }

        @Override
        public List<AnnotationModel.Member> attributes(FakeType type) {
            return type.members();
        }

        @Override
        public @Nullable Object plainValue(@Nullable Object rawValue) {
            return rawValue;
        }

        @Override
        public List<FakeUsage> repeatedAnnotations(FakeUsage usage) {
            return usage.repeated();
        }

        @Override
        public @Nullable AttributeType attributeType(FakeType type, AnnotationModel.Member member,
                                                      Function<FakeType, @Nullable TagType> nestedTagType) {
            return type.memberTypes().get(member.name());
        }
    }

    @Test
    void collectsComposedAndRepeatedBindingsAndTargetAnnotations() {
        FakeModel model = new FakeModel();
        String stepFqn = "io.github.pickleflow.glue.annotation.api.Step";
        String whereFqn = "io.github.pickleflow.glue.annotation.api.Where";

        FakeType givenType = new FakeType(
                "io.github.pickleflow.glue.annotation.api.Given",
                "Given",
                List.of(new FakeUsage(stepFqn, null, Map.of("value", "", "kind", "GIVEN"))),
                List.of(new AnnotationModel.Member("value", "Given.value()", "", true,
                        new AnnotationModel.AliasMeta(stepFqn, "value"))),
                Map.of());
        model.register(givenType);

        FakeType customWhere = new FakeType(
                "tags.Billing",
                "Billing",
                List.of(new FakeUsage(whereFqn, null, Map.of("value", "@billing"))),
                List.of(),
                Map.of());
        model.register(customWhere);

        FakeUsage direct = new FakeUsage(givenType.fqn(), givenType, Map.of("value", "user logs in"));
        FakeUsage repeated = new FakeUsage(stepFqn + "$List", null, Map.of(), List.of(
                new FakeUsage(givenType.fqn(), givenType, Map.of("value", "a")),
                new FakeUsage(stepFqn, null, Map.of("value", "b", "kind", "WHEN"))));

        List<Map<String, Object>> bindings = new ArrayList<>();
        ComposedAnnotations.collectBindings(model, direct, stepFqn, bindings);
        ComposedAnnotations.collectBindings(model, repeated, stepFqn, bindings);

        assertThat(bindings).containsExactly(
                Map.of("value", "user logs in", "kind", "GIVEN"),
                Map.of("value", "a", "kind", "GIVEN"),
                Map.of("value", "b", "kind", "WHEN"));

        List<FakeUsage> whereUsages = new ArrayList<>();
        ComposedAnnotations.collectTargetAnnotations(model, new FakeUsage(customWhere.fqn(), customWhere, Map.of()),
                whereFqn, whereUsages);
        assertThat(whereUsages).singleElement()
                .extracting(usage -> usage.values().get("value")).isEqualTo("@billing");
    }

    @Test
    void readsMetaTagStrictlyAndLenientlyWithSingleElementArrayDefault() {
        FakeModel model = new FakeModel();
        FakeType tag = new FakeType(
                "tags.Env",
                "Env",
                List.of(new FakeUsage(TagTypeReader.META, null, Map.of(
                        "aliases", "Environment",
                        "targets", List.of("SCENARIO", "UNKNOWN_WHILE_TYPING"),
                        "required", "SCENARIO"))),
                List.of(
                        new AnnotationModel.Member("regions", "Env.regions()", "us-east", true, null),
                        new AnnotationModel.Member("incomplete", "Env.incomplete()", null, false, null)),
                Map.of("regions", AttributeType.of(AttributeType.Kind.STRING).arrayOf()));
        model.register(tag);

        TagType lenient = TagTypeReader.readLenient(model, tag, nested -> null);
        assertThat(lenient).isNotNull();
        assertThat(lenient.aliases()).containsExactly("Environment");
        assertThat(lenient.targets()).containsExactly(MetaTarget.SCENARIO);
        assertThat(lenient.required()).containsExactly(MetaTarget.SCENARIO);
        assertThat(lenient.attributes()).singleElement().satisfies(attr -> {
            assertThat(attr.name()).isEqualTo("regions");
            assertThat(attr.defaultValue()).isEqualTo(List.of("us-east"));
        });

        FakeType broken = new FakeType("tags.Blank", "", List.of(new FakeUsage(TagTypeReader.META, null, Map.of())),
                List.of(), Map.of());
        assertThat(TagTypeReader.readLenient(model, broken, nested -> null)).isNull();
    }
}
