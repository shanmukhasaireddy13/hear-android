import org.jetbrains.kotlin.gradle.dsl.JvmTarget

// The encrypted connection to Aeri on a computer: pairing, the session, its messages and what
// syncs. Pure Kotlin/JVM like :jam, so all of it is tested on the JVM.
plugins {
    alias(libs.plugins.kotlin.jvm)
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    // Songs go across in the shape the relay's have (JamWire), with JSON and coroutines from :innertube.
    api(project(":jam"))

    testImplementation(libs.kotlin.test.junit)
    testImplementation(libs.junit)
}

tasks.test {
    useJUnit()
}
