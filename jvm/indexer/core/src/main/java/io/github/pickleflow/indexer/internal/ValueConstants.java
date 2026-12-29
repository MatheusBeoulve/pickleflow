package io.github.pickleflow.indexer.internal;

import io.github.pickleflow.gherkin.model.Location;
import io.github.pickleflow.gherkin.model.SourceLocation;
import io.github.pickleflow.gherkin.model.step.ParameterTypeSchema;
import io.github.pickleflow.gherkin.model.step.StepType;
import io.github.pickleflow.gherkin.model.tag.AttributeType;
import io.github.pickleflow.gherkin.model.tag.MetaTarget;
import io.github.pickleflow.gherkin.model.tag.TagAttribute;
import io.github.pickleflow.gherkin.model.tag.TagType;
import io.github.pickleflow.platform.api.GlueFilter;
import org.jspecify.annotations.Nullable;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

import java.util.List;
import java.util.Map;

import static io.github.pickleflow.indexer.internal.BytecodeSpecificationWriter.GLUE_FILTER;
import static io.github.pickleflow.indexer.internal.BytecodeSpecificationWriter.GLUE_FILTER_DESC;
import static io.github.pickleflow.indexer.internal.BytecodeSpecificationWriter.TAG_TYPE;
import static io.github.pickleflow.indexer.internal.BytecodeSpecificationWriter.TAG_TYPE_DESC;

/**
 * Emits the values a specification holds as constants, each built as it was read: step types, parameter types,
 * filters, tag types and their attributes, source locations, strings, lists and maps.
 */
final class ValueConstants {

    private ValueConstants() {}

    static void emitStepType(MethodVisitor mv, StepType step) {
        mv.visitTypeInsn(Opcodes.NEW, "io/github/pickleflow/gherkin/model/step/StepType");
        mv.visitInsn(Opcodes.DUP);
        mv.visitLdcInsn(step.id());
        mv.visitFieldInsn(Opcodes.GETSTATIC, "io/github/pickleflow/gherkin/model/step/StepType$Kind", step.kind().name(),
                "Lio/github/pickleflow/gherkin/model/step/StepType$Kind;");
        mv.visitLdcInsn(step.pattern());
        mv.visitFieldInsn(Opcodes.GETSTATIC, "io/github/pickleflow/gherkin/model/step/StepType$PatternKind",
                step.patternKind().name(), "Lio/github/pickleflow/gherkin/model/step/StepType$PatternKind;");
        if (step.parameters().isEmpty()) {
            mv.visitMethodInsn(Opcodes.INVOKESTATIC, "java/util/List", "of", "()Ljava/util/List;", true);
        } else {
            AsmTypes.emitInt(mv, step.parameters().size());
            mv.visitTypeInsn(Opcodes.ANEWARRAY, "io/github/pickleflow/gherkin/model/step/StepType$Parameter");
            for (int i = 0; i < step.parameters().size(); i++) {
                StepType.Parameter p = step.parameters().get(i);
                mv.visitInsn(Opcodes.DUP);
                AsmTypes.emitInt(mv, i);
                mv.visitTypeInsn(Opcodes.NEW, "io/github/pickleflow/gherkin/model/step/StepType$Parameter");
                mv.visitInsn(Opcodes.DUP);
                mv.visitLdcInsn(p.name());
                mv.visitLdcInsn(p.type());
                mv.visitMethodInsn(Opcodes.INVOKESPECIAL, "io/github/pickleflow/gherkin/model/step/StepType$Parameter",
                        "<init>", "(Ljava/lang/String;Ljava/lang/String;)V", false);
                mv.visitInsn(Opcodes.AASTORE);
            }
            mv.visitMethodInsn(Opcodes.INVOKESTATIC, "java/util/List", "of",
                    "([Ljava/lang/Object;)Ljava/util/List;", true);
        }
        mv.visitFieldInsn(Opcodes.GETSTATIC, "io/github/pickleflow/gherkin/model/step/StepType$Argument",
                step.argument().name(), "Lio/github/pickleflow/gherkin/model/step/StepType$Argument;");
        mv.visitLdcInsn(step.description());
        mv.visitLdcInsn(step.deprecatedReason());
        mv.visitLdcInsn(step.where());
        mv.visitFieldInsn(Opcodes.GETSTATIC, "io/github/pickleflow/gherkin/model/step/StepType$TableHeader", "NONE",
                "Lio/github/pickleflow/gherkin/model/step/StepType$TableHeader;");
        emitSourceLocation(mv, step.source());
        mv.visitMethodInsn(Opcodes.INVOKESPECIAL, "io/github/pickleflow/gherkin/model/step/StepType", "<init>",
                "(Ljava/lang/String;Lio/github/pickleflow/gherkin/model/step/StepType$Kind;Ljava/lang/String;"
                        + "Lio/github/pickleflow/gherkin/model/step/StepType$PatternKind;Ljava/util/List;"
                        + "Lio/github/pickleflow/gherkin/model/step/StepType$Argument;Ljava/lang/String;Ljava/lang/String;"
                        + "Ljava/lang/String;Lio/github/pickleflow/gherkin/model/step/StepType$TableHeader;"
                        + "Lio/github/pickleflow/gherkin/model/SourceLocation;)V", false);
    }

    static void emitParameterTypeSchema(MethodVisitor mv, ParameterTypeSchema schema) {
        mv.visitTypeInsn(Opcodes.NEW, "io/github/pickleflow/gherkin/model/step/ParameterTypeSchema");
        mv.visitInsn(Opcodes.DUP);
        mv.visitLdcInsn(schema.placeholder());
        emitStringList(mv, schema.regexps());
        AsmTypes.emitInt(mv, schema.valueGroup());
        mv.visitLdcInsn(schema.escape());
        mv.visitLdcInsn(schema.type());
        mv.visitLdcInsn(schema.description());
        mv.visitLdcInsn(schema.example());
        emitSourceLocation(mv, schema.source());
        mv.visitMethodInsn(Opcodes.INVOKESPECIAL, "io/github/pickleflow/gherkin/model/step/ParameterTypeSchema", "<init>",
                "(Ljava/lang/String;Ljava/util/List;ILjava/lang/String;Ljava/lang/String;Ljava/lang/String;"
                        + "Ljava/lang/String;Lio/github/pickleflow/gherkin/model/SourceLocation;)V", false);
    }

    static void emitGlueFilter(MethodVisitor mv, GlueFilter filter) {
        if (filter.equals(GlueFilter.NONE)) {
            mv.visitFieldInsn(Opcodes.GETSTATIC, GLUE_FILTER, "NONE", GLUE_FILTER_DESC);
            return;
        }
        mv.visitTypeInsn(Opcodes.NEW, GLUE_FILTER);
        mv.visitInsn(Opcodes.DUP);
        emitStringList(mv, filter.queries());
        if (filter.conditions().isEmpty()) {
            mv.visitMethodInsn(Opcodes.INVOKESTATIC, "java/util/List", "of", "()Ljava/util/List;", true);
        } else {
            AsmTypes.emitInt(mv, filter.conditions().size());
            mv.visitTypeInsn(Opcodes.ANEWARRAY, "io/github/pickleflow/platform/api/GlueFilter$TagCondition");
            for (int i = 0; i < filter.conditions().size(); i++) {
                GlueFilter.TagCondition c = filter.conditions().get(i);
                mv.visitInsn(Opcodes.DUP);
                AsmTypes.emitInt(mv, i);
                mv.visitTypeInsn(Opcodes.NEW, "io/github/pickleflow/platform/api/GlueFilter$TagCondition");
                mv.visitInsn(Opcodes.DUP);
                emitTagType(mv, c.type());
                emitObjectMap(mv, c.attributes());
                mv.visitMethodInsn(Opcodes.INVOKESPECIAL, "io/github/pickleflow/platform/api/GlueFilter$TagCondition",
                        "<init>", "(" + TAG_TYPE_DESC + "Ljava/util/Map;)V", false);
                mv.visitInsn(Opcodes.AASTORE);
            }
            mv.visitMethodInsn(Opcodes.INVOKESTATIC, "java/util/List", "of",
                    "([Ljava/lang/Object;)Ljava/util/List;", true);
        }
        mv.visitMethodInsn(Opcodes.INVOKESPECIAL, GLUE_FILTER, "<init>", "(Ljava/util/List;Ljava/util/List;)V", false);
    }

    static void emitTagType(MethodVisitor mv, TagType tagType) {
        mv.visitTypeInsn(Opcodes.NEW, TAG_TYPE);
        mv.visitInsn(Opcodes.DUP);
        mv.visitLdcInsn(tagType.id());
        mv.visitLdcInsn(tagType.name());
        emitStringList(mv, tagType.aliases());
        mv.visitLdcInsn(tagType.description());
        emitMetaTargetList(mv, tagType.targets());
        mv.visitInsn(tagType.repeatable() ? Opcodes.ICONST_1 : Opcodes.ICONST_0);
        mv.visitLdcInsn(tagType.deprecatedReason());
        if (tagType.attributes().isEmpty()) {
            mv.visitMethodInsn(Opcodes.INVOKESTATIC, "java/util/List", "of", "()Ljava/util/List;", true);
        } else {
            AsmTypes.emitInt(mv, tagType.attributes().size());
            mv.visitTypeInsn(Opcodes.ANEWARRAY, "io/github/pickleflow/gherkin/model/tag/TagAttribute");
            for (int i = 0; i < tagType.attributes().size(); i++) {
                TagAttribute attr = tagType.attributes().get(i);
                mv.visitInsn(Opcodes.DUP);
                AsmTypes.emitInt(mv, i);
                mv.visitTypeInsn(Opcodes.NEW, "io/github/pickleflow/gherkin/model/tag/TagAttribute");
                mv.visitInsn(Opcodes.DUP);
                mv.visitLdcInsn(attr.name());
                emitAttributeType(mv, attr.type());
                emitObject(mv, attr.defaultValue());
                emitStringList(mv, attr.aliases());
                mv.visitMethodInsn(Opcodes.INVOKESPECIAL, "io/github/pickleflow/gherkin/model/tag/TagAttribute", "<init>",
                        "(Ljava/lang/String;Lio/github/pickleflow/gherkin/model/tag/AttributeType;Ljava/lang/Object;"
                                + "Ljava/util/List;)V", false);
                mv.visitInsn(Opcodes.AASTORE);
            }
            mv.visitMethodInsn(Opcodes.INVOKESTATIC, "java/util/List", "of",
                    "([Ljava/lang/Object;)Ljava/util/List;", true);
        }
        emitMetaTargetList(mv, tagType.required());
        emitSourceLocation(mv, tagType.source());
        mv.visitMethodInsn(Opcodes.INVOKESPECIAL, TAG_TYPE, "<init>",
                "(Ljava/lang/String;Ljava/lang/String;Ljava/util/List;Ljava/lang/String;Ljava/util/List;Z"
                        + "Ljava/lang/String;Ljava/util/List;Ljava/util/List;"
                        + "Lio/github/pickleflow/gherkin/model/SourceLocation;)V", false);
    }

    private static void emitMetaTargetList(MethodVisitor mv, List<MetaTarget> targets) {
        if (targets.isEmpty()) {
            mv.visitMethodInsn(Opcodes.INVOKESTATIC, "java/util/List", "of", "()Ljava/util/List;", true);
            return;
        }
        AsmTypes.emitInt(mv, targets.size());
        mv.visitTypeInsn(Opcodes.ANEWARRAY, "io/github/pickleflow/gherkin/model/tag/MetaTarget");
        for (int i = 0; i < targets.size(); i++) {
            mv.visitInsn(Opcodes.DUP);
            AsmTypes.emitInt(mv, i);
            mv.visitFieldInsn(Opcodes.GETSTATIC, "io/github/pickleflow/gherkin/model/tag/MetaTarget",
                    targets.get(i).name(), "Lio/github/pickleflow/gherkin/model/tag/MetaTarget;");
            mv.visitInsn(Opcodes.AASTORE);
        }
        mv.visitMethodInsn(Opcodes.INVOKESTATIC, "java/util/List", "of",
                "([Ljava/lang/Object;)Ljava/util/List;", true);
    }

    private static void emitAttributeType(MethodVisitor mv, AttributeType attrType) {
        mv.visitTypeInsn(Opcodes.NEW, "io/github/pickleflow/gherkin/model/tag/AttributeType");
        mv.visitInsn(Opcodes.DUP);
        mv.visitFieldInsn(Opcodes.GETSTATIC, "io/github/pickleflow/gherkin/model/tag/AttributeType$Kind",
                attrType.kind().name(), "Lio/github/pickleflow/gherkin/model/tag/AttributeType$Kind;");
        mv.visitInsn(attrType.array() ? Opcodes.ICONST_1 : Opcodes.ICONST_0);
        mv.visitLdcInsn(attrType.name());
        emitStringList(mv, attrType.constants());
        if (attrType.nested() == null) {
            mv.visitInsn(Opcodes.ACONST_NULL);
        } else {
            emitTagType(mv, attrType.nested());
        }
        mv.visitMethodInsn(Opcodes.INVOKESPECIAL, "io/github/pickleflow/gherkin/model/tag/AttributeType", "<init>",
                "(Lio/github/pickleflow/gherkin/model/tag/AttributeType$Kind;ZLjava/lang/String;Ljava/util/List;"
                        + TAG_TYPE_DESC + ")V", false);
    }

    private static void emitSourceLocation(MethodVisitor mv, @Nullable SourceLocation loc) {
        if (loc == null) {
            mv.visitInsn(Opcodes.ACONST_NULL);
            return;
        }
        Location at = loc.at();
        mv.visitTypeInsn(Opcodes.NEW, "io/github/pickleflow/gherkin/model/SourceLocation");
        mv.visitInsn(Opcodes.DUP);
        mv.visitLdcInsn(loc.uri());
        mv.visitTypeInsn(Opcodes.NEW, "io/github/pickleflow/gherkin/model/Location");
        mv.visitInsn(Opcodes.DUP);
        AsmTypes.emitInt(mv, at.line());
        AsmTypes.emitInt(mv, at.column());
        mv.visitMethodInsn(Opcodes.INVOKESPECIAL, "io/github/pickleflow/gherkin/model/Location", "<init>", "(II)V", false);
        mv.visitLdcInsn(loc.symbol());
        mv.visitMethodInsn(Opcodes.INVOKESPECIAL, "io/github/pickleflow/gherkin/model/SourceLocation", "<init>",
                "(Ljava/lang/String;Lio/github/pickleflow/gherkin/model/Location;Ljava/lang/String;)V", false);
    }

    static void emitNullableString(MethodVisitor mv, @Nullable String value) {
        if (value == null) {
            mv.visitInsn(Opcodes.ACONST_NULL);
        } else {
            mv.visitLdcInsn(value);
        }
    }

    static void emitNullableStringList(MethodVisitor mv, @Nullable List<String> list) {
        if (list == null) {
            mv.visitInsn(Opcodes.ACONST_NULL);
        } else {
            emitStringList(mv, list);
        }
    }

    static void emitStringList(MethodVisitor mv, List<String> list) {
        if (list.isEmpty()) {
            mv.visitMethodInsn(Opcodes.INVOKESTATIC, "java/util/List", "of", "()Ljava/util/List;", true);
            return;
        }
        AsmTypes.emitInt(mv, list.size());
        mv.visitTypeInsn(Opcodes.ANEWARRAY, "java/lang/String");
        for (int i = 0; i < list.size(); i++) {
            mv.visitInsn(Opcodes.DUP);
            AsmTypes.emitInt(mv, i);
            mv.visitLdcInsn(list.get(i));
            mv.visitInsn(Opcodes.AASTORE);
        }
        mv.visitMethodInsn(Opcodes.INVOKESTATIC, "java/util/List", "of",
                "([Ljava/lang/Object;)Ljava/util/List;", true);
    }

    private static void emitObjectMap(MethodVisitor mv, Map<?, ?> map) {
        if (map.isEmpty()) {
            mv.visitMethodInsn(Opcodes.INVOKESTATIC, "java/util/Map", "of", "()Ljava/util/Map;", true);
            return;
        }
        mv.visitTypeInsn(Opcodes.NEW, "java/util/LinkedHashMap");
        mv.visitInsn(Opcodes.DUP);
        mv.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/util/LinkedHashMap", "<init>", "()V", false);
        map.forEach((k, v) -> {
            mv.visitInsn(Opcodes.DUP);
            emitObject(mv, k);
            emitObject(mv, v);
            mv.visitMethodInsn(Opcodes.INVOKEINTERFACE, "java/util/Map", "put",
                    "(Ljava/lang/Object;Ljava/lang/Object;)Ljava/lang/Object;", true);
            mv.visitInsn(Opcodes.POP);
        });
    }

    private static void emitObject(MethodVisitor mv, @Nullable Object value) {
        switch (value) {
            case null -> mv.visitInsn(Opcodes.ACONST_NULL);
            case String text -> mv.visitLdcInsn(text);
            case Boolean flag -> {
                mv.visitInsn(flag ? Opcodes.ICONST_1 : Opcodes.ICONST_0);
                mv.visitMethodInsn(Opcodes.INVOKESTATIC, "java/lang/Boolean", "valueOf",
                        "(Z)Ljava/lang/Boolean;", false);
            }
            case Byte num -> {
                AsmTypes.emitInt(mv, num);
                mv.visitMethodInsn(Opcodes.INVOKESTATIC, "java/lang/Byte", "valueOf", "(B)Ljava/lang/Byte;", false);
            }
            case Short num -> {
                AsmTypes.emitInt(mv, num);
                mv.visitMethodInsn(Opcodes.INVOKESTATIC, "java/lang/Short", "valueOf", "(S)Ljava/lang/Short;", false);
            }
            case Character character -> {
                AsmTypes.emitInt(mv, character);
                mv.visitMethodInsn(Opcodes.INVOKESTATIC, "java/lang/Character", "valueOf",
                        "(C)Ljava/lang/Character;", false);
            }
            case Integer num -> {
                AsmTypes.emitInt(mv, num);
                mv.visitMethodInsn(Opcodes.INVOKESTATIC, "java/lang/Integer", "valueOf",
                        "(I)Ljava/lang/Integer;", false);
            }
            case Long num -> {
                mv.visitLdcInsn(num);
                mv.visitMethodInsn(Opcodes.INVOKESTATIC, "java/lang/Long", "valueOf", "(J)Ljava/lang/Long;", false);
            }
            case Double num -> {
                mv.visitLdcInsn(num);
                mv.visitMethodInsn(Opcodes.INVOKESTATIC, "java/lang/Double", "valueOf",
                        "(D)Ljava/lang/Double;", false);
            }
            case Float num -> {
                mv.visitLdcInsn(num);
                mv.visitMethodInsn(Opcodes.INVOKESTATIC, "java/lang/Float", "valueOf", "(F)Ljava/lang/Float;", false);
            }
            case List<?> list -> {
                if (list.isEmpty()) {
                    mv.visitMethodInsn(Opcodes.INVOKESTATIC, "java/util/List", "of", "()Ljava/util/List;", true);
                    return;
                }
                AsmTypes.emitInt(mv, list.size());
                mv.visitTypeInsn(Opcodes.ANEWARRAY, "java/lang/Object");
                for (int i = 0; i < list.size(); i++) {
                    mv.visitInsn(Opcodes.DUP);
                    AsmTypes.emitInt(mv, i);
                    emitObject(mv, list.get(i));
                    mv.visitInsn(Opcodes.AASTORE);
                }
                mv.visitMethodInsn(Opcodes.INVOKESTATIC, "java/util/Arrays", "asList",
                        "([Ljava/lang/Object;)Ljava/util/List;", false);
            }
            case Map<?, ?> map -> emitObjectMap(mv, map);
            default -> mv.visitLdcInsn(String.valueOf(value));
        }
    }
}
