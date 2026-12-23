import net.ltgt.gradle.errorprone.errorprone

plugins {
    `java-gradle-plugin`
    id("pickleflow.java-conventions")
    `maven-publish`
    signing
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
            id = "io.github.matheusbeoulve.pickleflow"
            displayName = "PickleFlow Indexer Plugin"
            description = "Indexes compiled JVM bytecode (Java, Kotlin, Groovy, Scala) with Jandex and ASM."
            implementationClass = "io.pickleflow.gradle.PickleFlowPlugin"
        }
    }
}

publishing {
    repositories {
        maven {
            name = "consumerRepo"
            url = uri(rootProject.layout.buildDirectory.dir("consumer-m2"))
        }
        maven {
            name = "releaseStaging"
            url = uri(rootProject.layout.buildDirectory.dir("release-staging"))
        }
    }
}

val signingKey: Provider<String> = providers.gradleProperty("signingKey")
    .orElse(providers.environmentVariable("SIGNING_KEY"))
val signingPassword: Provider<String> = providers.gradleProperty("signingPassword")
    .orElse(providers.environmentVariable("SIGNING_PASSWORD"))
val requireSigning: Boolean = providers.gradleProperty("requireSigning").map(String::toBoolean).getOrElse(false)

signing {
    isRequired = requireSigning
    if (signingKey.isPresent && signingPassword.isPresent) {
        useInMemoryPgpKeys(signingKey.get(), signingPassword.get())
    }
    sign(publishing.publications)
}
