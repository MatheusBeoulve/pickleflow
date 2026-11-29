package io.pickleflow.processor;

import com.palantir.javapoet.ClassName;
import com.palantir.javapoet.TypeName;
import io.pickleflow.gherkin.model.step.StepType;
import io.pickleflow.gherkin.model.tag.TagType;
import io.pickleflow.processor.api.Group;
import io.pickleflow.processor.api.Around;
import org.jspecify.annotations.Nullable;

import javax.lang.model.element.Element;
import java.util.List;

/**
 * Compile-time extracted metadata model used by JavaPoet code generators in {@code pickleflow-processor}.
 */
final class ProcessorModel {

    private ProcessorModel() {}

    record GroupConfig(String name, Group.Strategy strategy, int concurrency) {}

    enum AttrKind {
        STRING,
        BOOLEAN,
        CHAR,
        INT,
        LONG,
        DOUBLE,
        FLOAT,
        SHORT,
        BYTE,
        ENUM,
        NESTED_ANNOTATION,
        STRING_ARRAY,
        BOOLEAN_ARRAY,
        CHAR_ARRAY,
        INT_ARRAY,
        LONG_ARRAY,
        DOUBLE_ARRAY,
        FLOAT_ARRAY,
        SHORT_ARRAY,
        BYTE_ARRAY,
        ENUM_ARRAY,
        NESTED_ANNOTATION_ARRAY
    }

    record MetaAttrDecl(
            String name,
            TypeName type,
            TypeName componentType,
            AttrKind kind,
            @Nullable String nestedMetaQualifiedName
    ) {}

    record MetaTagDecl(
            ClassName annotationClass,
            ClassName converterClass,
            TagType tagType,
            boolean isTag,
            List<MetaAttrDecl> attributes,
            @Nullable GroupConfig groupConfig,
            boolean fromCurrentCompilation,
            @Nullable Element originatingElement
    ) {
        String tagName() {
            return tagType.name();
        }

        List<String> aliases() {
            return tagType.aliases();
        }

        String qualifiedName() {
            return annotationClass.canonicalName();
        }

        String simpleName() {
            return annotationClass.simpleName();
        }
    }

    enum ParamKind {
        CAPTURE,
        DATA_TABLE,
        DOC_STRING,
        CONTEXT,
        INVOCATION,
        EVENT,
        STEP_NODE,
        SCENARIO,
        FEATURE,
        META_TAG,
        OBJECT_FACTORY
    }

    record ParamDecl(
            String name,
            String typeQualifiedName,
            String typeKey,
            TypeName typeName,
            boolean isEnum,
            ParamKind kind,
            int captureIndex,
            @Nullable String captureParamType,
            @Nullable String metaTagQualifiedName
    ) {}

    record GlueClassDecl(
            ClassName className,
            @Nullable List<ClassName> factoryParamTypes,
            @Nullable Element originatingElement) {}

    record StepDecl(
            ClassName ownerClass,
            String methodName,
            boolean isStatic,
            StepType.Kind kind,
            String pattern,
            boolean regexMode,
            String description,
            List<ParamDecl> params,
            @Nullable String whereQuery,
            List<String> requiredMetaTagQualifiedNames
    ) {}

    record AroundDecl(
            ClassName ownerClass,
            String methodName,
            Around.Scope scope,
            int order,
            @Nullable String whereQuery,
            List<String> requiredMetaTagQualifiedNames,
            List<ParamDecl> params
    ) {}

    record OnEventDecl(
            ClassName ownerClass,
            String methodName,
            boolean isStatic,
            ClassName eventTypeClass,
            int order,
            List<ParamDecl> params
    ) {}

    record ParameterConverterDecl(
            String name,
            List<String> regexps,
            String targetTypeQualifiedName,
            String targetTypeKey,
            boolean isClass,
            ClassName ownerClass,
            String methodName,
            boolean isStatic,
            boolean takesContext,
            boolean publicAccessible,
            @Nullable Element originatingElement
    ) {}

    record DataTableConverterDecl(
            String targetTypeQualifiedName,
            String targetTypeKey,
            boolean isClass,
            ClassName ownerClass,
            String methodName,
            boolean isStatic,
            boolean takesContext,
            boolean publicAccessible,
            @Nullable Element originatingElement
    ) {}

    record DocStringConverterDecl(
            List<String> contentTypes,
            String targetTypeQualifiedName,
            String targetTypeKey,
            boolean isClass,
            boolean takesString,
            ClassName ownerClass,
            String methodName,
            boolean isStatic,
            boolean takesContext,
            boolean publicAccessible,
            @Nullable Element originatingElement
    ) {}
}
