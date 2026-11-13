import com.github.benmanes.gradle.versions.updates.DependencyUpdatesTask
import org.gradle.api.file.DuplicatesStrategy

plugins {
    application
    id("io.github.ben-manes.versions") version "0.67.0"
    id("com.gradleup.shadow") version "9.6.1"
}

repositories {
    mavenCentral()
    maven {
        url = uri("https://packages.confluent.io/maven/")
    }
}

java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(21)
    }
}

dependencies {
    testImplementation(libs.junit.jupiter)
    testImplementation(libs.flink.streaming)
    testRuntimeOnly(libs.junit.platform.launcher)

    implementation(libs.flink.connector.kafka)
    implementation(libs.kafka.avro.serializer)
    implementation(libs.kafka.client)

    compileOnly(libs.flink.streaming)
    compileOnly(libs.flink.clients)
    compileOnly(libs.flink.connector.base)

    runtimeOnly(libs.slf4j)
    runtimeOnly(libs.log4j)
}

application {
    mainClass = "com.ibm.flink.examples.FlinkApp"
}

tasks.named<Test>("test") {
    useJUnitPlatform()
}

tasks.named<com.github.jengelman.gradle.plugins.shadow.tasks.ShadowJar>("shadowJar").configure {
    exclude("META-INF/proguard/**")
    
    // Don't relocate Kafka classes - Flink and other components expect them at their original locations
    relocate("com.google.protobuf", "com.flink.shaded.com.google.protobuf")
    
    // Ensure Kafka client and dependencies are included in the shadow JAR
    dependencies {
        include(dependency("org.apache.kafka:kafka-clients"))
        include(dependency("io.confluent:kafka-avro-serializer"))
    }
    
    // Handle duplicate service files properly
    duplicatesStrategy = DuplicatesStrategy.INCLUDE
    mergeServiceFiles()
}

tasks.named<DependencyUpdatesTask>("dependencyUpdates").configure {
    rejectVersionIf {
        val stableKeyword = listOf("RELEASE", "FINAL", "GA").any { candidate.version.uppercase().contains(it) }
        val versionPattern = "^[0-9,.v-]+(-r)?$".toRegex()
        !(stableKeyword || versionPattern.matches(candidate.version))
    }
}

tasks.named<DependencyUpdatesTask>("dependencyUpdates") {
    notCompatibleWithConfigurationCache("gradle-versions-plugin invokes JavaBasePlugin at execution time")
}