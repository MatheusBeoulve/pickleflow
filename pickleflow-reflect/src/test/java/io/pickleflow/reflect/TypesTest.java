package io.pickleflow.reflect;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DisplayName("Types & TypeRef Unit Tests")
class TypesTest {

    @SuppressWarnings("unused")
    private List<String>[] genericArrayField;

    @SuppressWarnings("unused")
    private List<? extends Number> wildcardField;

    static class StringList extends ArrayList<String> {
        private static final long serialVersionUID = 1L;
    }

    static class BoxList<T> implements Supplier<List<T>> {
        @Override
        public List<T> get() {
            return List.of();
        }
    }

    @Test
    @DisplayName("TypeRef captures parameterized types and resolves raw types cleanly")
    void typeRefCapturesGenericTypes() {
        TypeRef<List<String>> listRef = new TypeRef<>() {};
        TypeRef<List<String>> secondListRef = new TypeRef<>() {};
        TypeRef<Map<String, Integer>> mapRef = new TypeRef<>() {};

        assertThat(listRef.type()).isInstanceOf(ParameterizedType.class);
        assertThat(listRef.rawType()).isEqualTo(List.class);
        assertThat(listRef).isEqualTo(secondListRef);
        assertThat(listRef.hashCode()).isEqualTo(secondListRef.hashCode());
        assertThat(listRef.toString()).contains("java.util.List<java.lang.String>");
        assertThat(mapRef.rawType()).isEqualTo(Map.class);
    }

    @Test
    @DisplayName("rawClass and typeArguments inspect Class, ParameterizedType, GenericArrayType, and WildcardType")
    void rawClassAndTypeArgumentExtraction() throws NoSuchFieldException {
        Type mapType = new TypeRef<Map<String, Integer>>() {}.type();
        assertThat(Types.rawClass(mapType)).isEqualTo(Map.class);
        assertThat(Types.typeArguments(mapType)).containsExactly(String.class, Integer.class);
        assertThat(Types.typeArgument(mapType, 0)).contains(String.class);
        assertThat(Types.typeArgument(mapType, 1)).contains(Integer.class);
        assertThat(Types.typeArgument(mapType, 2)).isEmpty();
        assertThat(Types.typeArguments(String.class)).isEmpty();
        assertThat(Types.rawClass(null)).isNull();

        Type arrayType = TypesTest.class.getDeclaredField("genericArrayField").getGenericType();
        assertThat(Types.rawClass(arrayType)).isEqualTo(List[].class);

        Type wildcardList = TypesTest.class.getDeclaredField("wildcardField").getGenericType();
        Type wildcard = Types.typeArgument(wildcardList, 0).orElseThrow();
        assertThat(Types.rawClass(wildcard)).isEqualTo(Number.class);
    }

    @Test
    @DisplayName("parameterizedOf produces ParameterizedType equal to compiler-captured TypeRef types")
    void parameterizedOfInteroperatesWithJdk() {
        ParameterizedType constructed = Types.parameterizedOf(List.class, String.class);
        Type jdkCaptured = new TypeRef<List<String>>() {}.type();

        assertThat(constructed).isEqualTo(jdkCaptured);
        assertThat(constructed.hashCode()).isEqualTo(jdkCaptured.hashCode());

        ParameterizedType entryType = Types.parameterizedOf(Map.Entry.class, String.class, Integer.class);
        Type jdkEntry = new TypeRef<Map.Entry<String, Integer>>() {}.type();
        assertThat(entryType).isEqualTo(jdkEntry);
        assertThat(entryType.hashCode()).isEqualTo(jdkEntry.hashCode());

        assertThatThrownBy(() -> Types.parameterizedOf(List.class, String.class, Integer.class))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("box/unbox and isAssignable handle primitives, inheritance, generic supertypes, and wildcards")
    void boxingAndAssignability() throws NoSuchFieldException {
        assertThat(Types.box(int.class)).isEqualTo(Integer.class);
        assertThat(Types.box(String.class)).isEqualTo(String.class);
        assertThat(Types.unbox(Boolean.class)).isEqualTo(boolean.class);
        assertThat(Types.unbox(String.class)).isEqualTo(String.class);

        assertThat(Types.isAssignable(int.class, Integer.class)).isTrue();
        assertThat(Types.isAssignable(Integer.class, int.class)).isTrue();
        assertThat(Types.isAssignable(int.class, Number.class)).isTrue();
        assertThat(Types.isAssignable(String.class, int.class)).isFalse();
        assertThat(Types.isAssignable(void.class, Object.class)).isFalse();

        Type listOfStrings = Types.parameterizedOf(List.class, String.class);
        Type arrayListOfStrings = Types.parameterizedOf(ArrayList.class, String.class);
        Type listOfIntegers = Types.parameterizedOf(List.class, Integer.class);
        Type wildcardNumberList = TypesTest.class.getDeclaredField("wildcardField").getGenericType();

        assertThat(Types.isAssignable(arrayListOfStrings, listOfStrings)).isTrue();
        assertThat(Types.isAssignable(StringList.class, listOfStrings)).isTrue();
        assertThat(Types.isAssignable(StringList.class, listOfIntegers)).isFalse();
        assertThat(Types.isAssignable(listOfIntegers, listOfStrings)).isFalse();
        assertThat(Types.isAssignable(listOfIntegers, wildcardNumberList)).isTrue();
        assertThat(Types.isAssignable(listOfStrings, wildcardNumberList)).isFalse();

        Type boxOfStrings = new TypeRef<BoxList<String>>() {}.type();
        Type supplierOfListOfStrings = new TypeRef<Supplier<List<String>>>() {}.type();
        Type supplierOfListOfIntegers = new TypeRef<Supplier<List<Integer>>>() {}.type();
        assertThat(Types.isAssignable(boxOfStrings, supplierOfListOfStrings)).isTrue();
        assertThat(Types.isAssignable(boxOfStrings, supplierOfListOfIntegers)).isFalse();
    }

    @Test
    @DisplayName("asSupertype views a type as a supertype with the type arguments it binds")
    void asSupertypeBindsTypeArguments() {
        assertThat(Types.asSupertype(StringList.class, List.class))
                .contains(new TypeRef<List<String>>() {}.type());
        Type boxOfStrings = new TypeRef<BoxList<String>>() {}.type();
        assertThat(Types.asSupertype(boxOfStrings, Supplier.class))
                .contains(new TypeRef<Supplier<List<String>>>() {}.type());
        assertThat(Types.asSupertype(BoxList.class, Supplier.class).map(Types::typeArguments).orElseThrow())
                .singleElement().isInstanceOf(ParameterizedType.class);
        assertThat(Types.asSupertype(ArrayList.class, Iterable.class).map(Types::rawClass)).contains(Iterable.class);
        assertThat(Types.asSupertype(String.class, List.class)).isEmpty();
    }

    @Test
    @DisplayName("defaultValue is zero or false for primitives and null otherwise")
    void defaultValues() {
        assertThat(Types.defaultValue(int.class)).isEqualTo(0);
        assertThat(Types.defaultValue(boolean.class)).isEqualTo(false);
        assertThat(Types.defaultValue(char.class)).isEqualTo('\0');
        assertThat(Types.defaultValue(Integer.class)).isNull();
        assertThat(Types.defaultValue(void.class)).isNull();
        assertThat(Types.defaultValue(null)).isNull();
    }
}
