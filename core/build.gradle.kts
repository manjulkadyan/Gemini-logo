import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("org.jetbrains.kotlin.jvm")
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
}

dependencies {
    testImplementation(kotlin("test"))
    testImplementation("junit:junit:4.13.2")
}

tasks.test {
    // Optional: point at a folder of real watermarked images to run the sample benchmark.
    System.getenv("UNMARK_SAMPLES")?.let { systemProperty("unmark.samples", it) }
    System.getenv("UNMARK_OUT")?.let { systemProperty("unmark.out", it) }
    testLogging { events("failed"); showStandardStreams = true }
}
