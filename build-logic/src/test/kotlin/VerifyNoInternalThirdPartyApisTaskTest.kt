import org.gradle.api.GradleException
import org.gradle.testfixtures.ProjectBuilder
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.objectweb.asm.ClassWriter
import org.objectweb.asm.Opcodes
import java.nio.file.Files
import java.nio.file.Path
import java.util.jar.Attributes
import java.util.jar.JarEntry
import java.util.jar.JarOutputStream
import java.util.jar.Manifest

class VerifyNoInternalThirdPartyApisTaskTest {

    @Test
    fun `allows java types first-party internal types and public third-party APIs`(@TempDir tempDir: Path) {
        val cpDir = tempDir.resolve("cp")
        val classesDir = tempDir.resolve("classes")

        writeClass(
            cpDir,
            "com/example/pub/PublicService",
            buildClass(
                "com/example/pub/PublicService",
                classAnnotations = listOf(apiGuardian("STABLE")),
                methods = listOf(MethodDef("greet", "()Ljava/lang/String;"))
            )
        )

        val consumerBytes = buildConsumer(
            "io/github/pickleflow/sample/CleanConsumer",
            sourceFile = "CleanConsumer.java",
            methodBody = { mv ->
                mv.visitTypeInsn(Opcodes.NEW, "io/github/pickleflow/foo/internal/OwnHelper")
                mv.visitInsn(Opcodes.POP)
                mv.visitMethodInsn(
                    Opcodes.INVOKESTATIC,
                    "com/example/pub/PublicService",
                    "greet",
                    "()Ljava/lang/String;",
                    false
                )
                mv.visitInsn(Opcodes.POP)
            }
        )
        writeClass(classesDir, "io/github/pickleflow/sample/CleanConsumer", consumerBytes)

        val report = tempDir.resolve("verified.txt")
        createTask(tempDir, classesDir, listOf(cpDir), report).verify()
        assertEquals("ok\n", Files.readString(report))
    }

    @Test
    fun `rejects internal impl and jdk internal packages across method field cast and generic signature`(@TempDir tempDir: Path) {
        val classesDir = tempDir.resolve("classes")

        val consumerBytes = buildConsumer(
            "io/github/pickleflow/sample/BadPackageConsumer",
            sourceFile = "BadPackageConsumer.java",
            signature = "Ljava/lang/Object;Ljava/util/List<Lorg/thirdparty/foo/impl/GenericArg;>;",
            methodBody = { mv ->
                mv.visitMethodInsn(
                    Opcodes.INVOKESTATIC,
                    "org/thirdparty/core/internal/HiddenUtil",
                    "help",
                    "()V",
                    false
                )
                mv.visitFieldInsn(
                    Opcodes.GETSTATIC,
                    "sun/misc/Unsafe",
                    "theUnsafe",
                    "Lsun/misc/Unsafe;"
                )
                mv.visitInsn(Opcodes.POP)
                mv.visitInsn(Opcodes.ACONST_NULL)
                mv.visitTypeInsn(Opcodes.CHECKCAST, "com/sun/proxy/SomeProxy")
                mv.visitInsn(Opcodes.POP)
                mv.visitInsn(Opcodes.ACONST_NULL)
                mv.visitTypeInsn(Opcodes.CHECKCAST, "jdk/internal/misc/VM")
                mv.visitInsn(Opcodes.POP)
            }
        )
        writeClass(classesDir, "io/github/pickleflow/sample/BadPackageConsumer", consumerBytes)

        val ex = assertThrows(GradleException::class.java) {
            createTask(tempDir, classesDir, emptyList(), tempDir.resolve("verified.txt")).verify()
        }
        val msg = ex.message!!
        assertTrue(msg.contains("org.thirdparty.foo.impl.GenericArg"))
        assertTrue(msg.contains("org.thirdparty.core.internal.HiddenUtil"))
        assertTrue(msg.contains("sun.misc.Unsafe"))
        assertTrue(msg.contains("com.sun.proxy.SomeProxy"))
        assertTrue(msg.contains("jdk.internal.misc.VM"))
    }

    @Test
    fun `allows javac's supported tree API but not the rest of com sun`() {
        assertNull(VerifyNoInternalThirdPartyApisTask.packageViolationReason("com/sun/source/util/Trees", emptySet()))
        assertNull(VerifyNoInternalThirdPartyApisTask.packageViolationReason("com/sun/source/tree/LineMap", emptySet()))
        assertNotNull(VerifyNoInternalThirdPartyApisTask.packageViolationReason(
            "com/sun/tools/javac/tree/JCTree", emptySet()))
        assertNotNull(VerifyNoInternalThirdPartyApisTask.packageViolationReason("com/sun/sourcex/Foo", emptySet()))
    }

    @Test
    fun `rejects ApiStatus Internal on class enclosing class package-info methods and fields from jar`(@TempDir tempDir: Path) {
        val jarPath = tempDir.resolve("thirdparty.jar")
        writeJar(
            jarPath,
            mapOf(
                "com/example/flagged/FlaggedType.class" to buildClass(
                    "com/example/flagged/FlaggedType",
                    classAnnotations = listOf(simpleAnnotation(API_STATUS_INTERNAL))
                ),
                "com/example/outer/OuterInternal.class" to buildClass(
                    "com/example/outer/OuterInternal",
                    classAnnotations = listOf(simpleAnnotation(API_STATUS_INTERNAL))
                ),
                "com/example/outer/OuterInternal\$Nested.class" to buildClass(
                    "com/example/outer/OuterInternal\$Nested"
                ),
                "com/example/pkgflagged/package-info.class" to buildClass(
                    "com/example/pkgflagged/package-info",
                    classAnnotations = listOf(simpleAnnotation(API_STATUS_INTERNAL))
                ),
                "com/example/pkgflagged/MemberInInternalPkg.class" to buildClass(
                    "com/example/pkgflagged/MemberInInternalPkg"
                ),
                "com/example/base/InternalBase.class" to buildClass(
                    "com/example/base/InternalBase",
                    methods = listOf(
                        MethodDef("inheritedSecret", "()V", listOf(simpleAnnotation(API_STATUS_INTERNAL)))
                    )
                ),
                "com/example/base/PublicSub.class" to buildClass(
                    "com/example/base/PublicSub",
                    superName = "com/example/base/InternalBase"
                ),
                "com/example/members/PublicOwner.class" to buildClass(
                    "com/example/members/PublicOwner",
                    fields = listOf(FieldDef("secretField", "I", listOf(simpleAnnotation(API_STATUS_INTERNAL)))),
                    methods = listOf(MethodDef("secretMethod", "()V", listOf(simpleAnnotation(API_STATUS_INTERNAL))))
                )
            )
        )

        val classesDir = tempDir.resolve("classes")
        val consumerBytes = buildConsumer(
            "io/github/pickleflow/sample/AnnotationConsumer",
            sourceFile = "AnnotationConsumer.java",
            methodBody = { mv ->
                mv.visitTypeInsn(Opcodes.NEW, "com/example/flagged/FlaggedType")
                mv.visitInsn(Opcodes.POP)
                mv.visitTypeInsn(Opcodes.NEW, "com/example/outer/OuterInternal\$Nested")
                mv.visitInsn(Opcodes.POP)
                mv.visitTypeInsn(Opcodes.NEW, "com/example/pkgflagged/MemberInInternalPkg")
                mv.visitInsn(Opcodes.POP)
                mv.visitMethodInsn(
                    Opcodes.INVOKESTATIC,
                    "com/example/members/PublicOwner",
                    "secretMethod",
                    "()V",
                    false
                )
                mv.visitFieldInsn(Opcodes.GETSTATIC, "com/example/members/PublicOwner", "secretField", "I")
                mv.visitInsn(Opcodes.POP)
                mv.visitInsn(Opcodes.ACONST_NULL)
                mv.visitMethodInsn(
                    Opcodes.INVOKEVIRTUAL,
                    "com/example/base/PublicSub",
                    "inheritedSecret",
                    "()V",
                    false
                )
            }
        )
        writeClass(classesDir, "io/github/pickleflow/sample/AnnotationConsumer", consumerBytes)

        val ex = assertThrows(GradleException::class.java) {
            createTask(tempDir, classesDir, listOf(jarPath), tempDir.resolve("verified.txt")).verify()
        }
        val msg = ex.message!!
        assertTrue(msg.contains("com.example.flagged.FlaggedType (@ApiStatus.Internal on class)"))
        assertTrue(msg.contains("com.example.outer.OuterInternal\$Nested (@ApiStatus.Internal on enclosing class com.example.outer.OuterInternal)"))
        assertTrue(msg.contains("com.example.pkgflagged.MemberInInternalPkg (@ApiStatus.Internal on package com.example.pkgflagged)"))
        assertTrue(msg.contains("com.example.members.PublicOwner#secretMethod()V (method, @ApiStatus.Internal)"))
        assertTrue(msg.contains("com.example.members.PublicOwner#secretFieldI (field, @ApiStatus.Internal)"))
        assertTrue(msg.contains("com.example.base.PublicSub#inheritedSecret()V (method, @ApiStatus.Internal inherited from com.example.base.InternalBase)"))
    }

    @Test
    fun `rejects IntellijInternalApi and apiguardian API status INTERNAL`(@TempDir tempDir: Path) {
        val cpDir = tempDir.resolve("cp")
        val classesDir = tempDir.resolve("classes")

        writeClass(
            cpDir,
            "com/example/ij/InternalIjType",
            buildClass(
                "com/example/ij/InternalIjType",
                classAnnotations = listOf(simpleAnnotation(INTELLIJ_INTERNAL_API))
            )
        )
        writeClass(
            cpDir,
            "com/example/guardian/InternalGuardianType",
            buildClass(
                "com/example/guardian/InternalGuardianType",
                classAnnotations = listOf(apiGuardian("INTERNAL"))
            )
        )

        val consumerBytes = buildConsumer(
            "io/github/pickleflow/sample/OtherAnnConsumer",
            sourceFile = "OtherAnnConsumer.java",
            methodBody = { mv ->
                mv.visitTypeInsn(Opcodes.NEW, "com/example/ij/InternalIjType")
                mv.visitInsn(Opcodes.POP)
                mv.visitTypeInsn(Opcodes.NEW, "com/example/guardian/InternalGuardianType")
                mv.visitInsn(Opcodes.POP)
            }
        )
        writeClass(classesDir, "io/github/pickleflow/sample/OtherAnnConsumer", consumerBytes)

        val ex = assertThrows(GradleException::class.java) {
            createTask(tempDir, classesDir, listOf(cpDir), tempDir.resolve("verified.txt")).verify()
        }
        val msg = ex.message!!
        assertTrue(msg.contains("com.example.ij.InternalIjType (@IntellijInternalApi on class)"))
        assertTrue(msg.contains("com.example.guardian.InternalGuardianType (@API(status = INTERNAL) on class)"))
    }

    @Test
    fun `allows explicitly allowlisted public impl class and nested class but still rejects ApiStatus Internal on it`(@TempDir tempDir: Path) {
        val cpDir = tempDir.resolve("cp")
        val publicClassesDir = tempDir.resolve("classes-public")
        val annotatedClassesDir = tempDir.resolve("classes-annotated")

        writeClass(
            cpDir,
            "com/intellij/psi/impl/LegacyPublic",
            buildClass(
                "com/intellij/psi/impl/LegacyPublic",
                methods = listOf(MethodDef("publicCall", "()V"))
            )
        )
        writeClass(
            cpDir,
            "com/intellij/psi/impl/LegacyPublic\$Inner",
            buildClass("com/intellij/psi/impl/LegacyPublic\$Inner")
        )
        writeClass(
            cpDir,
            "com/intellij/psi/impl/AnnotatedImpl",
            buildClass(
                "com/intellij/psi/impl/AnnotatedImpl",
                classAnnotations = listOf(simpleAnnotation(API_STATUS_INTERNAL)),
                methods = listOf(
                    MethodDef("internalCall", "()V", listOf(simpleAnnotation(API_STATUS_INTERNAL)))
                )
            )
        )

        writeClass(
            publicClassesDir,
            "io/github/pickleflow/sample/AllowedImplConsumer",
            buildConsumer("io/github/pickleflow/sample/AllowedImplConsumer") { mv ->
                mv.visitMethodInsn(
                    Opcodes.INVOKESTATIC,
                    "com/intellij/psi/impl/LegacyPublic",
                    "publicCall",
                    "()V",
                    false
                )
                mv.visitTypeInsn(Opcodes.NEW, "com/intellij/psi/impl/LegacyPublic\$Inner")
                mv.visitInsn(Opcodes.POP)
            }
        )

        val report = tempDir.resolve("verified-ok.txt")
        createTask(
            tempDir,
            publicClassesDir,
            listOf(cpDir),
            report,
            allowedImplTypes = setOf("com.intellij.psi.impl.LegacyPublic")
        ).verify()
        assertEquals("ok\n", Files.readString(report))

        writeClass(
            annotatedClassesDir,
            "io/github/pickleflow/sample/AnnotatedImplConsumer",
            buildConsumer("io/github/pickleflow/sample/AnnotatedImplConsumer") { mv ->
                mv.visitMethodInsn(
                    Opcodes.INVOKESTATIC,
                    "com/intellij/psi/impl/AnnotatedImpl",
                    "internalCall",
                    "()V",
                    false
                )
            }
        )

        val ex = assertThrows(GradleException::class.java) {
            createTask(
                tempDir,
                annotatedClassesDir,
                listOf(cpDir),
                tempDir.resolve("verified-fail.txt"),
                allowedImplTypes = setOf("com.intellij.psi.impl.AnnotatedImpl")
            ).verify()
        }
        val msg = ex.message!!
        assertTrue(msg.contains("com.intellij.psi.impl.AnnotatedImpl (@ApiStatus.Internal on class)"))
        assertTrue(msg.contains("com.intellij.psi.impl.AnnotatedImpl#internalCall()V (method, @ApiStatus.Internal)"))
    }

    @Test
    fun `reads a multi-release jar as the release it compiles for`(@TempDir tempDir: Path) {
        val internalAt11 = "com/example/mr/InternalFrom11"
        val internalAt22 = "com/example/mr/InternalFrom22"
        val entries = mapOf(
            "$internalAt11.class" to buildClass(internalAt11),
            "META-INF/versions/11/$internalAt11.class" to buildClass(
                internalAt11, classAnnotations = listOf(simpleAnnotation(API_STATUS_INTERNAL))
            ),
            "$internalAt22.class" to buildClass(internalAt22),
            "META-INF/versions/22/$internalAt22.class" to buildClass(
                internalAt22, classAnnotations = listOf(simpleAnnotation(API_STATUS_INTERNAL))
            )
        )
        val multiRelease = tempDir.resolve("multi-release.jar")
        writeJar(multiRelease, entries, multiRelease = true)
        val plain = tempDir.resolve("plain.jar")
        writeJar(plain, entries)

        val classesDir = tempDir.resolve("classes")
        val consumerBytes = buildConsumer(
            "io/github/pickleflow/sample/MultiReleaseConsumer",
            sourceFile = "MultiReleaseConsumer.java",
            methodBody = { mv ->
                mv.visitTypeInsn(Opcodes.NEW, internalAt11)
                mv.visitInsn(Opcodes.POP)
                mv.visitTypeInsn(Opcodes.NEW, internalAt22)
                mv.visitInsn(Opcodes.POP)
            }
        )
        writeClass(classesDir, "io/github/pickleflow/sample/MultiReleaseConsumer", consumerBytes)

        // release 21 reads the version 11 entry, flagged, and not the version 22 one
        val ex = assertThrows(GradleException::class.java) {
            createTask(tempDir.resolve("mr"), classesDir, listOf(multiRelease), tempDir.resolve("mr.txt")).verify()
        }
        assertTrue(ex.message!!.contains("com.example.mr.InternalFrom11 (@ApiStatus.Internal on class)"))
        assertTrue(!ex.message!!.contains("InternalFrom22"))

        // a jar whose manifest does not say it is multi-release is read from its root entries only
        val report = tempDir.resolve("plain.txt")
        createTask(tempDir.resolve("plain"), classesDir, listOf(plain), report).verify()
        assertEquals("ok\n", Files.readString(report))
    }

    private fun createTask(
        tempDir: Path,
        classesDir: Path,
        compileClasspathEntries: List<Path>,
        reportFile: Path,
        allowedImplTypes: Set<String> = emptySet()
    ): VerifyNoInternalThirdPartyApisTask {
        val project = ProjectBuilder.builder().withProjectDir(tempDir.toFile()).build()
        return project.tasks.register("verifyInternalTest", VerifyNoInternalThirdPartyApisTask::class.java).get().apply {
            this.projectPath.set(":pickleflow-test")
            this.allowedImplTypes.set(allowedImplTypes)
            this.classesDirs.from(classesDir.toFile())
            this.compileClasspath.from(compileClasspathEntries.map(Path::toFile))
            this.release.set(21)
            this.reportFile.set(reportFile.toFile())
        }
    }

    private data class AnnDef(val descriptor: String, val enumValue: Pair<String, Pair<String, String>>? = null)
    private data class FieldDef(val name: String, val desc: String, val annotations: List<AnnDef> = emptyList())
    private data class MethodDef(val name: String, val desc: String, val annotations: List<AnnDef> = emptyList())

    private fun simpleAnnotation(descriptor: String) = AnnDef(descriptor)
    private fun apiGuardian(status: String) = AnnDef(
        "Lorg/apiguardian/api/API;",
        "status" to ("Lorg/apiguardian/api/API\$Status;" to status)
    )

    private fun buildClass(
        internalName: String,
        superName: String = "java/lang/Object",
        classAnnotations: List<AnnDef> = emptyList(),
        fields: List<FieldDef> = emptyList(),
        methods: List<MethodDef> = emptyList()
    ): ByteArray {
        val cw = ClassWriter(0)
        cw.visit(Opcodes.V21, Opcodes.ACC_PUBLIC, internalName, null, superName, null)
        classAnnotations.forEach { ann ->
            cw.visitAnnotation(ann.descriptor, true)?.apply {
                ann.enumValue?.let { (name, pair) -> visitEnum(name, pair.first, pair.second) }
                visitEnd()
            }
        }
        fields.forEach { field ->
            val fv = cw.visitField(Opcodes.ACC_PUBLIC or Opcodes.ACC_STATIC, field.name, field.desc, null, null)
            field.annotations.forEach { ann ->
                fv.visitAnnotation(ann.descriptor, true)?.apply {
                    ann.enumValue?.let { (name, pair) -> visitEnum(name, pair.first, pair.second) }
                    visitEnd()
                }
            }
            fv.visitEnd()
        }
        methods.forEach { method ->
            val mv = cw.visitMethod(Opcodes.ACC_PUBLIC or Opcodes.ACC_STATIC, method.name, method.desc, null, null)
            method.annotations.forEach { ann ->
                mv.visitAnnotation(ann.descriptor, true)?.apply {
                    ann.enumValue?.let { (name, pair) -> visitEnum(name, pair.first, pair.second) }
                    visitEnd()
                }
            }
            mv.visitCode()
            mv.visitInsn(Opcodes.RETURN)
            mv.visitMaxs(0, 0)
            mv.visitEnd()
        }
        cw.visitEnd()
        return cw.toByteArray()
    }

    private fun buildConsumer(
        internalName: String,
        sourceFile: String? = null,
        signature: String? = null,
        methodBody: (org.objectweb.asm.MethodVisitor) -> Unit
    ): ByteArray {
        val cw = ClassWriter(ClassWriter.COMPUTE_MAXS)
        cw.visit(Opcodes.V21, Opcodes.ACC_PUBLIC, internalName, signature, "java/lang/Object", null)
        if (sourceFile != null) {
            cw.visitSource(sourceFile, null)
        }
        val mv = cw.visitMethod(Opcodes.ACC_PUBLIC or Opcodes.ACC_STATIC, "run", "()V", null, null)
        mv.visitCode()
        val label = org.objectweb.asm.Label()
        mv.visitLabel(label)
        mv.visitLineNumber(42, label)
        methodBody(mv)
        mv.visitInsn(Opcodes.RETURN)
        mv.visitMaxs(0, 0)
        mv.visitEnd()
        cw.visitEnd()
        return cw.toByteArray()
    }

    private fun writeClass(root: Path, internalName: String, bytes: ByteArray) {
        val file = root.resolve("$internalName.class")
        Files.createDirectories(file.parent)
        Files.write(file, bytes)
    }

    private fun writeJar(jarPath: Path, entries: Map<String, ByteArray>, multiRelease: Boolean = false) {
        Files.createDirectories(jarPath.parent)
        val manifest = Manifest().apply {
            mainAttributes[Attributes.Name.MANIFEST_VERSION] = "1.0"
            if (multiRelease) {
                mainAttributes[Attributes.Name.MULTI_RELEASE] = "true"
            }
        }
        JarOutputStream(Files.newOutputStream(jarPath), manifest).use { jos ->
            entries.forEach { (entryName, bytes) ->
                jos.putNextEntry(JarEntry(entryName))
                jos.write(bytes)
                jos.closeEntry()
            }
        }
    }

    companion object {
        private const val API_STATUS_INTERNAL = "Lorg/jetbrains/annotations/ApiStatus\$Internal;"
        private const val INTELLIJ_INTERNAL_API = "Lcom/intellij/openapi/util/IntellijInternalApi;"
    }
}
