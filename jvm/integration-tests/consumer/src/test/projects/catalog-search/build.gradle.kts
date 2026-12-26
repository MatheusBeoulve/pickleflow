plugins {
    java
    id("io.github.pickleflow") version "@pickleflow.version@"
}

java {
    toolchain {
        languageVersion.set(JavaLanguageVersion.of(21))
    }
}

repositories {
    maven { url = uri("@pickleflow.repo@") }
    mavenCentral()
}

dependencies {
    testImplementation(platform("io.github.pickleflow:pickleflow-bom:@pickleflow.version@"))
    testImplementation("io.github.pickleflow:pickleflow-starter-spring-boot-junit5")
    testImplementation("io.github.pickleflow:pickleflow-starter-spring-boot-test")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

tasks.test {
    useJUnitPlatform()
}
