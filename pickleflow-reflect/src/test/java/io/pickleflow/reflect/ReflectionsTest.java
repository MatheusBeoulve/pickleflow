package io.pickleflow.reflect;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DisplayName("Reflections Unit Tests")
class ReflectionsTest {

    interface BaseInterface {
        @Step("interface step")
        void handle();
    }

    static class BaseClass implements BaseInterface {
        @Property("base.url")
        @SuppressWarnings("UnusedVariable") // inspected reflectively
        private final String baseUrl = "https://example.org";

        @Override
        public void handle() {}
    }

    static class ConcreteComponent extends BaseClass {
        private final String dependency;

        @Inject
        ConcreteComponent(String dependency) {
            this.dependency = dependency;
        }

        ConcreteComponent() {
            this("default");
        }

        @Override
        public void handle() {}

        String secret() {
            return "ok:" + dependency;
        }

        void failChecked() throws Exception {
            throw new Exception("checked boom");
        }
    }

    static class SingleArgNoAnnotation {
        private final int count;

        SingleArgNoAnnotation(int count) {
            this.count = count;
        }
    }

    static class AmbiguousInjectConstructors {
        @Inject
        AmbiguousInjectConstructors(String a) {}

        @Inject
        AmbiguousInjectConstructors(int b) {}
    }

    abstract static class AbstractType {}

    @Test
    @DisplayName("typeHierarchy and methodHierarchy order classes, superclasses, and interfaces nearest-first")
    void hierarchyTraversal() throws Exception {
        assertThat(Reflections.typeHierarchy(ConcreteComponent.class))
                .containsExactly(ConcreteComponent.class, BaseClass.class, BaseInterface.class);
        assertThat(Reflections.typeHierarchy(null)).isEmpty();

        Method childHandle = ConcreteComponent.class.getDeclaredMethod("handle");
        Method baseHandle = BaseClass.class.getDeclaredMethod("handle");
        Method ifaceHandle = BaseInterface.class.getDeclaredMethod("handle");
        assertThat(Reflections.methodHierarchy(childHandle))
                .containsExactly(childHandle, baseHandle, ifaceHandle);
    }

    @Test
    @DisplayName("isInstantiable and findInjectableConstructor handle @Inject, single-arg, and ambiguity")
    void constructorResolution() throws Exception {
        assertThat(Reflections.isInstantiable(ConcreteComponent.class)).isTrue();
        assertThat(Reflections.isInstantiable(AbstractType.class)).isFalse();
        assertThat(Reflections.isInstantiable(BaseInterface.class)).isFalse();
        assertThat(Reflections.isInstantiable(int.class)).isFalse();
        assertThat(Reflections.isInstantiable(String[].class)).isFalse();

        Constructor<ConcreteComponent> injectCtor = Reflections.findInjectableConstructor(ConcreteComponent.class, Inject.class);
        assertThat(injectCtor.getParameterTypes()).containsExactly(String.class);
        ConcreteComponent instance = Reflections.newInstance(injectCtor, "hello");
        assertThat(instance.secret()).isEqualTo("ok:hello");

        Constructor<SingleArgNoAnnotation> singleCtor =
                Reflections.findInjectableConstructor(SingleArgNoAnnotation.class, Inject.class);
        assertThat(singleCtor.getParameterTypes()).containsExactly(int.class);
        assertThat(Reflections.newInstance(singleCtor, 7).count).isEqualTo(7);

        assertThatThrownBy(() -> Reflections.findInjectableConstructor(AmbiguousInjectConstructors.class, Inject.class))
                .isInstanceOf(ReflectionException.class)
                .hasMessageContaining("multiple @Inject");
        assertThatThrownBy(() -> Reflections.findInjectableConstructor(AbstractType.class, Inject.class))
                .isInstanceOf(ReflectionException.class);
    }

    @Test
    @DisplayName("findAnnotatedMethods and findAnnotatedFields scan class and interface hierarchies")
    void annotatedMemberScanning() {
        List<Method> stepMethods = Reflections.findAnnotatedMethods(ConcreteComponent.class, Step.class);
        assertThat(stepMethods).hasSize(1);
        assertThat(stepMethods.get(0).getDeclaringClass()).isEqualTo(BaseInterface.class);

        List<Field> propertyFields = Reflections.findAnnotatedFields(ConcreteComponent.class, Property.class);
        assertThat(propertyFields).hasSize(1);
        assertThat(propertyFields.get(0).getName()).isEqualTo("baseUrl");
    }

    @Test
    @DisplayName("invoke, getFieldValue, setFieldValue, and unwrapThrowable handle access and exceptions")
    void invocationAndFieldAccess() throws Exception {
        ConcreteComponent target = Reflections.newInstance(ConcreteComponent.class);
        Method secretMethod = ConcreteComponent.class.getDeclaredMethod("secret");
        assertThat(Reflections.invoke(secretMethod, target)).isEqualTo("ok:default");

        Field baseUrlField = Reflections.findAnnotatedFields(ConcreteComponent.class, Property.class).get(0);
        assertThat(Reflections.getFieldValue(baseUrlField, target)).isEqualTo("https://example.org");
        Reflections.setFieldValue(baseUrlField, target, "https://api.pickleflow.io");
        assertThat(Reflections.getFieldValue(baseUrlField, target)).isEqualTo("https://api.pickleflow.io");

        Method failChecked = ConcreteComponent.class.getDeclaredMethod("failChecked");
        assertThatThrownBy(() -> Reflections.invoke(failChecked, target))
                .isInstanceOf(ReflectionException.class)
                .hasCauseInstanceOf(Exception.class);

        IllegalStateException root = new IllegalStateException("root");
        InvocationTargetException wrapped = new InvocationTargetException(new InvocationTargetException(root));
        assertThat(Reflections.unwrapThrowable(wrapped)).isSameAs(root);
        assertThat(Reflections.unwrapThrowable(null)).isNull();
    }

    @Test
    @DisplayName("findDistinctMethods keeps each method once, as its nearest declaration")
    void findDistinctMethodsKeepsNearestDeclarations() {
        List<Method> methods = Reflections.findDistinctMethods(Overriding.class, method -> method.getName().startsWith("m"));
        assertThat(methods).extracting(method -> method.getDeclaringClass().getSimpleName() + "." + method.getName())
                .containsExactly("Overriding.mOverridden", "Overridden.mInherited", "Overridden.mPrivate");
        assertThat(Reflections.findDistinctMethods(Overriding.class, method -> method.isAnnotationPresent(Inject.class)))
                .extracting(Method::getName).containsExactly("mInherited", "mPrivate");
    }

    static class Overridden {
        @Inject
        void mOverridden() {}

        @Inject
        void mInherited() {}

        @Inject
        @SuppressWarnings("UnusedMethod") // inspected reflectively
        private void mPrivate() {}
    }

    static class Overriding extends Overridden {
        @Override
        void mOverridden() {}
    }
}
