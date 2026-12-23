package io.github.pickleflow.indexer;

import io.github.pickleflow.annotation.api.AnnotationModel;
import io.github.pickleflow.gherkin.jvm.TagTypeReader;
import io.github.pickleflow.gherkin.model.tag.AttributeType;
import io.github.pickleflow.gherkin.model.tag.TagAttribute;
import io.github.pickleflow.gherkin.model.tag.TagType;
import org.jboss.jandex.AnnotationInstance;
import org.jboss.jandex.AnnotationValue;
import org.jboss.jandex.ClassInfo;
import org.jboss.jandex.FieldInfo;
import org.jboss.jandex.IndexView;
import org.jboss.jandex.MethodInfo;
import org.jboss.jandex.Type;
import org.jspecify.annotations.Nullable;

import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;

/**
 * Reads {@link TagType}s from a Jandex {@link IndexView} using the shared {@link TagTypeReader} rules, matching
 * {@code ElementTagTypes} and {@code ClassFileTagTypes} across all JVM languages.
 */
final class JandexTagTypes {

    private final Reader reader;

    JandexTagTypes(IndexView index, JandexAnnotationModel annotations) {
        Objects.requireNonNull(index, "index");
        this.reader = new Reader(Objects.requireNonNull(annotations, "annotations"));
    }

    Optional<TagType> tagType(ClassInfo type) {
        Objects.requireNonNull(type, "type");
        if (!type.isAnnotation() || Modifier.isPrivate(type.flags()) || !TagTypeReader.isMeta(reader, type)) {
            return Optional.empty();
        }
        try {
            return Optional.of(reader.tagType(type));
        } catch (IllegalArgumentException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new IllegalArgumentException(Objects.requireNonNullElse(e.getMessage(), e.toString()), e);
        }
    }

    private static final class Reader implements TagTypeReader.TagAnnotationModel<ClassInfo, AnnotationInstance> {

        private final JandexAnnotationModel annotations;
        private final Map<String, TagType> types = new HashMap<>();

        Reader(JandexAnnotationModel annotations) {
            this.annotations = annotations;
        }

        TagType tagType(ClassInfo type) {
            String name = binaryName(type);
            TagType known = types.get(name);
            if (known != null) {
                return known;
            }
            TagType read = TagTypeReader.read(this, type, this::tagType);
            types.put(name, read);
            return read;
        }

        @Override
        public String binaryName(ClassInfo type) {
            return annotations.binaryName(type);
        }

        @Override
        public String simpleName(ClassInfo type) {
            return annotations.simpleName(type);
        }

        @Override
        public List<AnnotationInstance> directAnnotations(ClassInfo type) {
            return annotations.directAnnotations(type);
        }

        @Override
        public String annotationName(AnnotationInstance usage) {
            return annotations.annotationName(usage);
        }

        @Override
        public @Nullable ClassInfo annotationType(AnnotationInstance usage) {
            return annotations.annotationType(usage);
        }

        @Override
        public Map<String, Object> annotationValues(AnnotationInstance usage) {
            return annotations.annotationValues(usage);
        }

        @Override
        public List<AnnotationModel.Member> attributes(ClassInfo type) {
            return annotations.attributes(type);
        }

        @Override
        public @Nullable Object plainValue(@Nullable Object rawValue) {
            return annotations.plainValue(rawValue);
        }

        @Override
        public List<AnnotationInstance> repeatedAnnotations(AnnotationInstance usage) {
            return annotations.repeatedAnnotations(usage);
        }

        @Override
        public @Nullable AttributeType attributeType(ClassInfo type, AnnotationModel.Member member,
                                                     Function<ClassInfo, @Nullable TagType> nestedTagType) {
            MethodInfo method = type.method(member.name());
            if (method == null) {
                return null;
            }
            Type returnType = method.returnType();
            if (returnType.kind() == Type.Kind.ARRAY) {
                if (returnType.asArrayType().dimensions() != 1) {
                    throw new IllegalArgumentException("unsupported multi-dimensional array attribute: " + returnType);
                }
                return scalarType(returnType.asArrayType().constituent(), nestedTagType).arrayOf();
            }
            return scalarType(returnType, nestedTagType);
        }

        @Override
        public @Nullable Object plainDefaultValue(ClassInfo type, AnnotationModel.Member member,
                                                  AttributeType attributeType) {
            MethodInfo method = type.method(member.name());
            AnnotationValue defaultVal = method == null ? null : method.defaultValue();
            if (defaultVal == null) {
                return null;
            }
            return defaultPlain(defaultVal, attributeType);
        }

        private AttributeType scalarType(Type type, Function<ClassInfo, @Nullable TagType> nestedTagType) {
            if (type.kind() == Type.Kind.PRIMITIVE) {
                return switch (type.asPrimitiveType().primitive()) {
                    case BOOLEAN -> AttributeType.of(AttributeType.Kind.BOOLEAN);
                    case BYTE -> AttributeType.of(AttributeType.Kind.BYTE);
                    case SHORT -> AttributeType.of(AttributeType.Kind.SHORT);
                    case INT -> AttributeType.of(AttributeType.Kind.INT);
                    case LONG -> AttributeType.of(AttributeType.Kind.LONG);
                    case FLOAT -> AttributeType.of(AttributeType.Kind.FLOAT);
                    case DOUBLE -> AttributeType.of(AttributeType.Kind.DOUBLE);
                    case CHAR -> AttributeType.of(AttributeType.Kind.CHAR);
                };
            }
            String name = type.name().toString();
            if (name.equals("java.lang.String")) {
                return AttributeType.of(AttributeType.Kind.STRING);
            }
            if (name.equals("java.lang.Class")) {
                return AttributeType.of(AttributeType.Kind.CLASS);
            }
            ClassInfo info = annotations.resolve(type.name());
            if (info == null) {
                throw new IllegalArgumentException("attribute type not found in index: " + name);
            }
            if (info.isEnum()) {
                List<String> constants = new ArrayList<>();
                for (FieldInfo field : info.fields()) {
                    if (field.isEnumConstant()) {
                        constants.add(field.name());
                    }
                }
                return AttributeType.enumOf(info.simpleName(), constants);
            }
            if (info.isAnnotation()) {
                TagType nested = Objects.requireNonNull(nestedTagType.apply(info),
                        "nested tag type unreadable: " + info.name());
                return AttributeType.tagOf(info.simpleName(), nested);
            }
            throw new IllegalArgumentException("unsupported tag attribute type: " + name);
        }

        private Object defaultPlain(AnnotationValue value, AttributeType attributeType) {
            if (attributeType.array()) {
                if (value.kind() == AnnotationValue.Kind.ARRAY) {
                    List<AnnotationValue> raw = value.asArrayList();
                    List<Object> items = new ArrayList<>(raw.size());
                    for (AnnotationValue item : raw) {
                        items.add(scalarPlain(item, attributeType));
                    }
                    return List.copyOf(items);
                }
                return List.of(scalarPlain(value, attributeType));
            }
            return scalarPlain(value, attributeType);
        }

        private Object scalarPlain(AnnotationValue value, AttributeType attributeType) {
            return switch (value.kind()) {
                case CLASS -> value.asClass().name().toString().replace('$', '.');
                case ENUM -> value.asEnum();
                case CHARACTER -> value.asChar();
                case BYTE -> value.asByte();
                case SHORT -> value.asShort();
                case INTEGER -> value.asInt();
                case LONG -> value.asLong();
                case FLOAT -> value.asFloat();
                case DOUBLE -> value.asDouble();
                case BOOLEAN -> value.asBoolean();
                case STRING -> value.asString();
                case NESTED -> {
                    TagType nestedType = attributeType.nested();
                    Map<String, Object> entries = new LinkedHashMap<>();
                    for (AnnotationValue entry : annotations.rawValuesWithDefaults(value.asNested())) {
                        String entryName = entry.name();
                        AttributeType entryAttr = nestedType == null ? null
                                : nestedType.attribute(entryName).map(TagAttribute::type).orElse(null);
                        entries.put(entryName, entryAttr != null ? defaultPlain(entry, entryAttr)
                                : JandexAnnotationModel.plain(entry));
                    }
                    yield entries;
                }
                case ARRAY -> JandexAnnotationModel.plain(value);
                case UNKNOWN -> value.toString();
            };
        }
    }
}
