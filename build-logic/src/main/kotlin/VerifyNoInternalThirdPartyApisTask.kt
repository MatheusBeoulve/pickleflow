import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.Property
import org.gradle.api.provider.SetProperty
import org.gradle.api.tasks.CacheableTask
import org.gradle.api.tasks.CompileClasspath
import org.gradle.api.tasks.IgnoreEmptyDirectories
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.OutputFile
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.objectweb.asm.AnnotationVisitor
import org.objectweb.asm.ClassReader
import org.objectweb.asm.ClassVisitor
import org.objectweb.asm.FieldVisitor
import org.objectweb.asm.Handle
import org.objectweb.asm.Label
import org.objectweb.asm.MethodVisitor
import org.objectweb.asm.Opcodes
import org.objectweb.asm.Type
import org.objectweb.asm.TypePath
import org.objectweb.asm.signature.SignatureReader
import org.objectweb.asm.signature.SignatureVisitor
import java.io.Closeable
import java.io.File
import java.util.ArrayDeque
import java.util.jar.JarFile
import java.util.zip.ZipFile

/**
 * Verifies compiled main classes do not reference third-party internal/implementation packages or internal-annotated APIs.
 */
@CacheableTask
abstract class VerifyNoInternalThirdPartyApisTask : DefaultTask() {

    @get:Input
    abstract val projectPath: Property<String>

    @get:Input
    abstract val allowedImplTypes: SetProperty<String>

    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    @get:IgnoreEmptyDirectories
    abstract val classesDirs: ConfigurableFileCollection

    @get:CompileClasspath
    abstract val compileClasspath: ConfigurableFileCollection

    /**
     * The Java release the classes are compiled for: a multi-release jar on the class path is read as that release
     * sees it, its META-INF/versions entries up to it in place of the root ones, as javac and the JVM read it.
     */
    @get:Input
    abstract val release: Property<Int>

    @get:OutputFile
    abstract val reportFile: RegularFileProperty

    @TaskAction
    fun verify() {
        val allowed = allowedImplTypes.get()
        val typeRefs = linkedMapOf<String, LinkedHashSet<String>>()
        val memberRefs = linkedMapOf<MemberRef, LinkedHashSet<String>>()

        scanModuleBytecode(typeRefs, memberRefs)

        val violations = linkedSetOf<String>()

        typeRefs.forEach { (internalName, locations) ->
            packageViolationReason(internalName, allowed)?.let { reason ->
                val binaryName = toBinaryName(internalName)
                val where = formatLocations(locations)
                violations.add("$binaryName ($reason) referenced at $where")
            }
        }

        ClasspathMetadataLookup(compileClasspath.files, release.get()).use { lookup ->
            typeRefs.forEach { (internalName, locations) ->
                findTypeInternalAnnotations(internalName, lookup).forEach { reason ->
                    val binaryName = toBinaryName(internalName)
                    val where = formatLocations(locations)
                    violations.add("$binaryName ($reason) referenced at $where")
                }
            }

            memberRefs.forEach { (ref, locations) ->
                findMemberInternalAnnotations(ref, lookup).forEach { reason ->
                    val kind = if (ref.isMethod) "method" else "field"
                    val ownerName = toBinaryName(ref.owner)
                    val where = formatLocations(locations)
                    violations.add("$ownerName#${ref.name}${ref.desc} ($kind, $reason) referenced at $where")
                }
            }
        }

        if (violations.isNotEmpty()) {
            val sorted = violations.sorted()
            val details = sorted.joinToString(separator = "\n  - ", prefix = "  - ")
            throw GradleException(
                "Forbidden third-party internal API usage(s) in ${projectPath.get()}:\n$details"
            )
        }

        val outFile = reportFile.get().asFile
        outFile.parentFile.mkdirs()
        outFile.writeText("ok\n", Charsets.UTF_8)
    }

    private fun scanModuleBytecode(
        typeRefs: MutableMap<String, LinkedHashSet<String>>,
        memberRefs: MutableMap<MemberRef, LinkedHashSet<String>>
    ) {
        classesDirs.asFileTree.matching { include("**/*.class") }.files
            .sortedBy(File::getPath)
            .forEach { classFile ->
                if (classFile.name == "module-info.class") {
                    return@forEach
                }
                val bytes = classFile.readBytes()
                val reader = ClassReader(bytes)
                reader.accept(BytecodeReferenceScanner(typeRefs, memberRefs), 0)
            }
    }

    private fun findTypeInternalAnnotations(
        internalName: String,
        lookup: ClasspathMetadataLookup
    ): Set<String> {
        val reasons = linkedSetOf<String>()

        var current: String? = internalName
        while (current != null) {
            val meta = lookup.findClass(current)
            if (meta != null && meta.classAnnotations.isNotEmpty()) {
                val targetName = if (current == internalName) "class" else "enclosing class ${toBinaryName(current)}"
                meta.classAnnotations.forEach { ann ->
                    reasons.add("$ann on $targetName")
                }
            }
            val lastSlash = current.lastIndexOf('/')
            val lastDollar = current.lastIndexOf('$')
            current = if (lastDollar > lastSlash) current.substring(0, lastDollar) else null
        }

        val packagePath = internalName.substringBeforeLast('/', "")
        if (packagePath.isNotEmpty()) {
            lookup.findClass("$packagePath/package-info")?.classAnnotations?.forEach { ann ->
                reasons.add("$ann on package ${packagePath.replace('/', '.')}")
            }
        }

        return reasons
    }

    private fun findMemberInternalAnnotations(
        ref: MemberRef,
        lookup: ClasspathMetadataLookup
    ): Set<String> {
        val reasons = linkedSetOf<String>()
        val key = MemberKey(ref.name, ref.desc)
        val visited = HashSet<String>()
        val queue = ArrayDeque<String>()
        queue.add(ref.owner)

        while (queue.isNotEmpty()) {
            val owner = queue.removeFirst()
            if (!visited.add(owner) || !isThirdPartyType(owner)) {
                continue
            }
            val meta = lookup.findClass(owner) ?: continue
            val ownerName = toBinaryName(owner)
            if (owner != ref.owner) {
                val declaresMember = if (ref.isMethod) {
                    key in meta.declaredMethods
                } else {
                    key in meta.declaredFields
                }
                if (declaresMember) {
                    meta.classAnnotations.forEach { ann ->
                        reasons.add("$ann on declaring class $ownerName")
                    }
                }
            }
            val memberAnns = if (ref.isMethod) meta.methodAnnotations[key] else meta.fieldAnnotations[key]
            memberAnns?.forEach { ann ->
                val declaredOn = if (owner == ref.owner) "" else " inherited from $ownerName"
                reasons.add("$ann$declaredOn")
            }
            meta.superName?.let(queue::add)
            meta.interfaces.forEach(queue::add)
        }

        return reasons
    }

    private data class MemberRef(
        val owner: String,
        val name: String,
        val desc: String,
        val isMethod: Boolean
    )

    private data class MemberKey(
        val name: String,
        val desc: String
    )

    private class ClassMetadata(
        val superName: String?,
        val interfaces: List<String>,
        val classAnnotations: Set<String>,
        val declaredFields: Set<MemberKey>,
        val declaredMethods: Set<MemberKey>,
        val fieldAnnotations: Map<MemberKey, Set<String>>,
        val methodAnnotations: Map<MemberKey, Set<String>>
    )

    private class ClasspathMetadataLookup(classpathFiles: Set<File>, release: Int) : Closeable {
        private val version: Runtime.Version = Runtime.Version.parse(release.toString())
        private val roots: List<ClasspathRoot> = classpathFiles.mapNotNull(::openRoot)
        private val cache = HashMap<String, ClassMetadata?>()

        fun findClass(internalName: String): ClassMetadata? {
            if (!isThirdPartyType(internalName)) {
                return null
            }
            if (cache.containsKey(internalName)) {
                return cache[internalName]
            }
            val entryPath = "$internalName.class"
            var parsed: ClassMetadata? = null
            for (root in roots) {
                val bytes = root.readClassBytes(entryPath)
                if (bytes != null) {
                    parsed = parseClassMetadata(bytes)
                    break
                }
            }
            cache[internalName] = parsed
            return parsed
        }

        override fun close() {
            roots.forEach { it.close() }
        }

        private fun parseClassMetadata(bytes: ByteArray): ClassMetadata {
            var superName: String? = null
            var interfaces: List<String> = emptyList()
            val classAnnotations = linkedSetOf<String>()
            val declaredFields = hashSetOf<MemberKey>()
            val declaredMethods = hashSetOf<MemberKey>()
            val fieldAnnotations = hashMapOf<MemberKey, MutableSet<String>>()
            val methodAnnotations = hashMapOf<MemberKey, MutableSet<String>>()

            ClassReader(bytes).accept(
                object : ClassVisitor(Opcodes.ASM9) {
                    override fun visit(
                        version: Int,
                        access: Int,
                        name: String,
                        signature: String?,
                        superNameArg: String?,
                        interfacesArg: Array<out String>?
                    ) {
                        superName = superNameArg
                        interfaces = interfacesArg?.toList() ?: emptyList()
                    }

                    override fun visitAnnotation(descriptor: String, visible: Boolean): AnnotationVisitor? =
                        internalAnnotationCollector(descriptor) { classAnnotations.add(it) }

                    override fun visitField(
                        access: Int,
                        name: String,
                        descriptor: String,
                        signature: String?,
                        value: Any?
                    ): FieldVisitor {
                        val key = MemberKey(name, descriptor)
                        declaredFields.add(key)
                        return object : FieldVisitor(Opcodes.ASM9) {
                            override fun visitAnnotation(annDesc: String, visible: Boolean): AnnotationVisitor? =
                                internalAnnotationCollector(annDesc) { label ->
                                    fieldAnnotations.getOrPut(key, ::linkedSetOf).add(label)
                                }
                        }
                    }

                    override fun visitMethod(
                        access: Int,
                        name: String,
                        descriptor: String,
                        signature: String?,
                        exceptions: Array<out String>?
                    ): MethodVisitor {
                        val key = MemberKey(name, descriptor)
                        declaredMethods.add(key)
                        return object : MethodVisitor(Opcodes.ASM9) {
                            override fun visitAnnotation(annDesc: String, visible: Boolean): AnnotationVisitor? =
                                internalAnnotationCollector(annDesc) { label ->
                                    methodAnnotations.getOrPut(key, ::linkedSetOf).add(label)
                                }
                        }
                    }
                },
                ClassReader.SKIP_CODE or ClassReader.SKIP_DEBUG or ClassReader.SKIP_FRAMES
            )

            return ClassMetadata(
                superName = superName,
                interfaces = interfaces,
                classAnnotations = classAnnotations,
                declaredFields = declaredFields,
                declaredMethods = declaredMethods,
                fieldAnnotations = fieldAnnotations,
                methodAnnotations = methodAnnotations
            )
        }

        private fun internalAnnotationCollector(
            descriptor: String,
            onMatch: (String) -> Unit
        ): AnnotationVisitor? {
            return when (descriptor) {
                API_STATUS_INTERNAL_DESC -> {
                    onMatch("@ApiStatus.Internal")
                    null
                }
                INTELLIJ_INTERNAL_API_DESC -> {
                    onMatch("@IntellijInternalApi")
                    null
                }
                APIGUARDIAN_API_DESC -> object : AnnotationVisitor(Opcodes.ASM9) {
                    override fun visitEnum(name: String?, desc: String?, value: String?) {
                        if (name == "status" && desc == APIGUARDIAN_STATUS_DESC && value == "INTERNAL") {
                            onMatch("@API(status = INTERNAL)")
                        }
                    }
                }
                else -> null
            }
        }

        private sealed interface ClasspathRoot : Closeable {
            fun readClassBytes(entryPath: String): ByteArray?
        }

        private class DirRoot(private val dir: File) : ClasspathRoot {
            override fun readClassBytes(entryPath: String): ByteArray? {
                val file = File(dir, entryPath)
                return if (file.isFile) file.readBytes() else null
            }

            override fun close() {}
        }

        /** A jar opened at the release: a multi-release jar gives the versioned entry that release reads. */
        private class JarRoot(private val jar: JarFile) : ClasspathRoot {
            override fun readClassBytes(entryPath: String): ByteArray? {
                val entry = jar.getJarEntry(entryPath) ?: return null
                return jar.getInputStream(entry).use { it.readBytes() }
            }

            override fun close() {
                jar.close()
            }
        }

        private fun openRoot(file: File): ClasspathRoot? {
            if (file.isDirectory) {
                return DirRoot(file)
            }
            if (file.isFile && (file.extension.equals("jar", true) || file.extension.equals("zip", true))) {
                return JarRoot(JarFile(file, false, ZipFile.OPEN_READ, version))
            }
            return null
        }
    }

    private class BytecodeReferenceScanner(
        private val typeRefs: MutableMap<String, LinkedHashSet<String>>,
        private val memberRefs: MutableMap<MemberRef, LinkedHashSet<String>>
    ) : ClassVisitor(Opcodes.ASM9) {

        private var classBinaryName: String = "<unknown>"
        private var sourceFile: String? = null

        override fun visit(
            version: Int,
            access: Int,
            name: String,
            signature: String?,
            superName: String?,
            interfaces: Array<out String>?
        ) {
            classBinaryName = toBinaryName(name)
            val loc = classBinaryName
            recordInternalName(superName, loc)
            interfaces?.forEach { recordInternalName(it, loc) }
            recordSignature(signature, loc)
        }

        override fun visitSource(source: String?, debug: String?) {
            sourceFile = source
        }

        override fun visitAnnotation(descriptor: String, visible: Boolean): AnnotationVisitor {
            val loc = classBinaryName
            recordDescriptor(descriptor, loc)
            return AnnotationRefScanner(loc)
        }

        override fun visitTypeAnnotation(
            typeRef: Int,
            typePath: TypePath?,
            descriptor: String,
            visible: Boolean
        ): AnnotationVisitor {
            val loc = classBinaryName
            recordDescriptor(descriptor, loc)
            return AnnotationRefScanner(loc)
        }

        override fun visitField(
            access: Int,
            name: String,
            descriptor: String,
            signature: String?,
            value: Any?
        ): FieldVisitor {
            val loc = "$classBinaryName#$name"
            recordDescriptor(descriptor, loc)
            recordSignature(signature, loc)
            recordConstant(value, loc)
            return object : FieldVisitor(Opcodes.ASM9) {
                override fun visitAnnotation(annDesc: String, visible: Boolean): AnnotationVisitor {
                    recordDescriptor(annDesc, loc)
                    return AnnotationRefScanner(loc)
                }

                override fun visitTypeAnnotation(
                    typeRef: Int,
                    typePath: TypePath?,
                    annDesc: String,
                    visible: Boolean
                ): AnnotationVisitor {
                    recordDescriptor(annDesc, loc)
                    return AnnotationRefScanner(loc)
                }
            }
        }

        override fun visitMethod(
            access: Int,
            name: String,
            descriptor: String,
            signature: String?,
            exceptions: Array<out String>?
        ): MethodVisitor {
            val methodLoc = "$classBinaryName#$name"
            recordMethodDescriptor(descriptor, methodLoc)
            recordSignature(signature, methodLoc)
            exceptions?.forEach { recordInternalName(it, methodLoc) }

            return object : MethodVisitor(Opcodes.ASM9) {
                private var currentLine: Int = -1

                private fun currentLoc(): String {
                    val file = sourceFile
                    return if (file != null && currentLine > 0) {
                        "$file:$currentLine ($classBinaryName#$name)"
                    } else {
                        methodLoc
                    }
                }

                override fun visitLineNumber(line: Int, start: Label?) {
                    currentLine = line
                }

                override fun visitAnnotation(annDesc: String, visible: Boolean): AnnotationVisitor {
                    recordDescriptor(annDesc, methodLoc)
                    return AnnotationRefScanner(methodLoc)
                }

                override fun visitParameterAnnotation(
                    parameter: Int,
                    annDesc: String,
                    visible: Boolean
                ): AnnotationVisitor {
                    recordDescriptor(annDesc, methodLoc)
                    return AnnotationRefScanner(methodLoc)
                }

                override fun visitTypeAnnotation(
                    typeRef: Int,
                    typePath: TypePath?,
                    annDesc: String,
                    visible: Boolean
                ): AnnotationVisitor {
                    recordDescriptor(annDesc, methodLoc)
                    return AnnotationRefScanner(methodLoc)
                }

                override fun visitInsnAnnotation(
                    typeRef: Int,
                    typePath: TypePath?,
                    annDesc: String,
                    visible: Boolean
                ): AnnotationVisitor {
                    val loc = currentLoc()
                    recordDescriptor(annDesc, loc)
                    return AnnotationRefScanner(loc)
                }

                override fun visitTryCatchAnnotation(
                    typeRef: Int,
                    typePath: TypePath?,
                    annDesc: String,
                    visible: Boolean
                ): AnnotationVisitor {
                    val loc = currentLoc()
                    recordDescriptor(annDesc, loc)
                    return AnnotationRefScanner(loc)
                }

                override fun visitLocalVariableAnnotation(
                    typeRef: Int,
                    typePath: TypePath?,
                    start: Array<out Label>?,
                    end: Array<out Label>?,
                    index: IntArray?,
                    annDesc: String,
                    visible: Boolean
                ): AnnotationVisitor {
                    recordDescriptor(annDesc, methodLoc)
                    return AnnotationRefScanner(methodLoc)
                }

                override fun visitTypeInsn(opcode: Int, type: String) {
                    recordInternalOrArrayName(type, currentLoc())
                }

                override fun visitMultiANewArrayInsn(descriptor: String, numDimensions: Int) {
                    recordDescriptor(descriptor, currentLoc())
                }

                override fun visitLdcInsn(value: Any?) {
                    recordConstant(value, currentLoc())
                }

                override fun visitTryCatchBlock(start: Label?, end: Label?, handler: Label?, type: String?) {
                    recordInternalName(type, currentLoc())
                }

                override fun visitFieldInsn(opcode: Int, owner: String, fieldName: String, fieldDesc: String) {
                    val loc = currentLoc()
                    recordInternalOrArrayName(owner, loc)
                    recordDescriptor(fieldDesc, loc)
                    recordMember(owner, fieldName, fieldDesc, isMethod = false, loc = loc)
                }

                override fun visitMethodInsn(
                    opcode: Int,
                    owner: String,
                    targetName: String,
                    targetDesc: String,
                    isInterface: Boolean
                ) {
                    val loc = currentLoc()
                    recordInternalOrArrayName(owner, loc)
                    recordMethodDescriptor(targetDesc, loc)
                    recordMember(owner, targetName, targetDesc, isMethod = true, loc = loc)
                }

                override fun visitInvokeDynamicInsn(
                    indyName: String,
                    indyDesc: String,
                    bootstrapMethodHandle: Handle,
                    vararg bootstrapMethodArguments: Any?
                ) {
                    val loc = currentLoc()
                    recordMethodDescriptor(indyDesc, loc)
                    recordHandle(bootstrapMethodHandle, loc)
                    bootstrapMethodArguments.forEach { recordConstant(it, loc) }
                }

                override fun visitLocalVariable(
                    varName: String,
                    varDesc: String,
                    varSignature: String?,
                    start: Label?,
                    end: Label?,
                    index: Int
                ) {
                    recordDescriptor(varDesc, methodLoc)
                    recordSignature(varSignature, methodLoc)
                }
            }
        }

        private inner class AnnotationRefScanner(private val loc: String) : AnnotationVisitor(Opcodes.ASM9) {
            override fun visit(name: String?, value: Any?) {
                recordConstant(value, loc)
            }

            override fun visitEnum(name: String?, descriptor: String?, value: String?) {
                if (descriptor != null) {
                    recordDescriptor(descriptor, loc)
                }
            }

            override fun visitAnnotation(name: String?, descriptor: String): AnnotationVisitor {
                recordDescriptor(descriptor, loc)
                return AnnotationRefScanner(loc)
            }

            override fun visitArray(name: String?): AnnotationVisitor = AnnotationRefScanner(loc)
        }

        private fun recordConstant(value: Any?, loc: String) {
            when (value) {
                is Type -> recordType(value, loc)
                is Handle -> recordHandle(value, loc)
            }
        }

        private fun recordHandle(handle: Handle, loc: String) {
            recordInternalOrArrayName(handle.owner, loc)
            if (handle.tag <= Opcodes.H_PUTSTATIC) {
                recordDescriptor(handle.desc, loc)
                recordMember(handle.owner, handle.name, handle.desc, isMethod = false, loc = loc)
            } else {
                recordMethodDescriptor(handle.desc, loc)
                recordMember(handle.owner, handle.name, handle.desc, isMethod = true, loc = loc)
            }
        }

        private fun recordMember(
            rawOwner: String,
            name: String,
            desc: String,
            isMethod: Boolean,
            loc: String
        ) {
            val owner = unwrapInternalName(rawOwner) ?: return
            if (!isThirdPartyType(owner)) {
                return
            }
            memberRefs.getOrPut(MemberRef(owner, name, desc, isMethod), ::linkedSetOf).add(loc)
        }

        private fun recordSignature(signature: String?, loc: String) {
            if (signature == null) {
                return
            }
            SignatureReader(signature).accept(object : SignatureVisitor(Opcodes.ASM9) {
                override fun visitClassType(name: String) {
                    recordInternalName(name, loc)
                }
            })
        }

        private fun recordDescriptor(descriptor: String?, loc: String) {
            if (descriptor == null) {
                return
            }
            recordType(Type.getType(descriptor), loc)
        }

        private fun recordMethodDescriptor(descriptor: String?, loc: String) {
            if (descriptor == null) {
                return
            }
            recordType(Type.getMethodType(descriptor), loc)
        }

        private fun recordType(type: Type, loc: String) {
            when (type.sort) {
                Type.OBJECT -> recordInternalName(type.internalName, loc)
                Type.ARRAY -> recordType(type.elementType, loc)
                Type.METHOD -> {
                    recordType(type.returnType, loc)
                    type.argumentTypes.forEach { recordType(it, loc) }
                }
            }
        }

        private fun recordInternalOrArrayName(internalOrArray: String?, loc: String) {
            val unwrapped = unwrapInternalName(internalOrArray) ?: return
            recordInternalName(unwrapped, loc)
        }

        private fun recordInternalName(internalName: String?, loc: String) {
            if (internalName == null || !isThirdPartyType(internalName)) {
                return
            }
            typeRefs.getOrPut(internalName, ::linkedSetOf).add(loc)
        }
    }

    companion object {
        private const val API_STATUS_INTERNAL_DESC = "Lorg/jetbrains/annotations/ApiStatus\$Internal;"
        private const val INTELLIJ_INTERNAL_API_DESC = "Lcom/intellij/openapi/util/IntellijInternalApi;"
        private const val APIGUARDIAN_API_DESC = "Lorg/apiguardian/api/API;"
        private const val APIGUARDIAN_STATUS_DESC = "Lorg/apiguardian/api/API\$Status;"

        internal fun isThirdPartyType(internalName: String): Boolean {
            if (internalName.isEmpty() || internalName.startsWith("[")) {
                return false
            }
            return !internalName.startsWith("io/github/pickleflow/") &&
                !internalName.startsWith("java/") &&
                !internalName.startsWith("javax/")
        }

        internal fun packageViolationReason(internalName: String, allowedImplTypes: Set<String>): String? {
            if (!isThirdPartyType(internalName)) {
                return null
            }
            val binaryName = toBinaryName(internalName)
            val packageName = binaryName.substringBeforeLast('.', "")
            if (packageName.isEmpty()) {
                return null
            }
            // javac's tree API (jdk.compiler, @jdk.Exported) is supported, not internal: it is how an annotation
            // processor learns where an element is declared
            if (packageName == "com.sun.source" || packageName.startsWith("com.sun.source.")) {
                return null
            }
            if (packageName == "sun" ||
                packageName.startsWith("sun.") ||
                packageName == "com.sun" ||
                packageName.startsWith("com.sun.") ||
                packageName == "jdk.internal" ||
                packageName.startsWith("jdk.internal.")
            ) {
                return "JDK internal package $packageName"
            }
            val segments = packageName.split('.')
            if ("internal" in segments) {
                return "third-party internal package $packageName"
            }
            if ("impl" in segments) {
                val outerBinaryName = binaryName.substringBefore('$')
                if (binaryName !in allowedImplTypes && outerBinaryName !in allowedImplTypes) {
                    return "third-party implementation package $packageName"
                }
            }
            return null
        }

        private fun unwrapInternalName(internalOrArray: String?): String? {
            if (internalOrArray == null) {
                return null
            }
            if (!internalOrArray.startsWith("[")) {
                return internalOrArray
            }
            val elem = Type.getType(internalOrArray).elementType
            return if (elem.sort == Type.OBJECT) elem.internalName else null
        }

        private fun toBinaryName(internalName: String): String =
            internalName.replace('/', '.')

        private fun formatLocations(locations: Set<String>): String {
            val sorted = locations.sorted()
            return if (sorted.size <= 3) {
                sorted.joinToString(", ")
            } else {
                sorted.take(3).joinToString(", ") + " (+${sorted.size - 3} more)"
            }
        }
    }
}
