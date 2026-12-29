package io.github.pickleflow.indexer.internal;

import org.jboss.jandex.ArrayType;
import org.jboss.jandex.ClassType;
import org.jboss.jandex.DotName;
import org.jboss.jandex.Index;
import org.jboss.jandex.MethodInfo;
import org.jboss.jandex.ParameterizedType;
import org.jboss.jandex.PrimitiveType;
import org.jboss.jandex.Type;
import org.jboss.jandex.TypeVariable;
import org.jboss.jandex.VoidType;
import org.jboss.jandex.WildcardType;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class AsmTypesTest {

    @Test
    void erasesGenericParameterTypesInMethodName() throws IOException {
        Index index = Index.of(SampleSteps.class);
        var cls = index.getClassByName(DotName.createSimple(SampleSteps.class.getName()));
        assertThat(cls).isNotNull();

        MethodInfo listMethod = cls.methods().stream()
                .filter(m -> m.name().equals("entries"))
                .findFirst().orElseThrow();
        assertThat(AsmTypes.methodName(listMethod))
                .isEqualTo(SampleSteps.class.getName() + ".entries(java.util.List)");

        MethodInfo mixedMethod = cls.methods().stream()
                .filter(m -> m.name().equals("mixed"))
                .findFirst().orElseThrow();
        assertThat(AsmTypes.methodName(mixedMethod))
                .isEqualTo(SampleSteps.class.getName() + ".mixed(int,java.util.Map,java.util.List[])");
    }

    @Test
    void typeNameReturnsErasedNamesForAllTypeKinds() {
        Type stringType = ClassType.create(DotName.createSimple("java.lang.String"));
        Type listOfString = ParameterizedType.create(DotName.createSimple("java.util.List"),
                new Type[]{stringType}, null);
        Type numberType = ClassType.create(DotName.createSimple("java.lang.Number"));

        assertThat(AsmTypes.typeName(VoidType.VOID)).isEqualTo("void");
        assertThat(AsmTypes.typeName(PrimitiveType.INT)).isEqualTo("int");
        assertThat(AsmTypes.typeName(stringType)).isEqualTo("java.lang.String");
        assertThat(AsmTypes.typeName(listOfString)).isEqualTo("java.util.List");
        assertThat(AsmTypes.typeName(ArrayType.create(listOfString, 1))).isEqualTo("java.util.List[]");
        assertThat(AsmTypes.typeName(ArrayType.create(PrimitiveType.INT, 2))).isEqualTo("int[][]");
        assertThat(AsmTypes.typeName(TypeVariable.builder("T").build())).isEqualTo("java.lang.Object");
        assertThat(AsmTypes.typeName(TypeVariable.builder("T").addBound(numberType).build()))
                .isEqualTo("java.lang.Number");
        assertThat(AsmTypes.typeName(WildcardType.UNBOUNDED)).isEqualTo("java.lang.Object");
        assertThat(AsmTypes.typeName(WildcardType.createUpperBound(numberType))).isEqualTo("java.lang.Number");
        assertThat(AsmTypes.typeName(WildcardType.createLowerBound(numberType))).isEqualTo("java.lang.Object");
    }

    static final class SampleSteps {
        void entries(List<String> values) {}

        void mixed(int count, Map<String, List<Integer>> byKey, List<String>[] groups) {}
    }
}
