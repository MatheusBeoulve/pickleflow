import net.ltgt.gradle.errorprone.errorprone

plugins {
    `java-gradle-plugin`
    id("pickleflow.publishing-conventions")
}

description = "Gradle plugin running PickleFlow's polyglot Jandex+ASM bytecode indexer (Java, Kotlin, Groovy, Scala) with zero annotation processing or kapt."

pickleflow {
    javacLint.set("all,-processing,-requires-automatic,-requires-transitive-automatic")
}

tasks.withType<JavaCompile>().configureEach {
    options.errorprone {
        disable("JavaxInjectOnAbstractMethod", "InjectOnConstructorOfAbstractClass")
    }
}

dependencies {
    implementation(project(":pickleflow-indexer"))
}

tasks.named<Jar>("jar") {
    manifest {
        attributes("Implementation-Version" to project.version.toString())
    }
}

gradlePlugin {
    plugins {
        create("pickleflow") {
            id = "io.github.pickleflow"
            displayName = "PickleFlow Indexer Plugin"
            description = "Indexes compiled JVM bytecode (Java, Kotlin, Groovy, Scala) with Jandex and ASM."
            implementationClass = "io.github.pickleflow.gradle.PickleFlowPlugin"
        }
    }
}
