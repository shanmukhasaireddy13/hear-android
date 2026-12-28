import org.jetbrains.kotlin.gradle.dsl.JvmTarget

// Playing on speakers and TVs: finding them, the protocols they speak, and the small server that
// hands them the songs. Pure Kotlin/JVM on plain sockets, so all of it is tested on the JVM.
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
    api(libs.kotlinx.coroutines.core)
    implementation(libs.kotlinx.serialization.json)

    // Fetches from the server the way a speaker does.
    testImplementation(libs.okhttp)
    testImplementation(libs.kotlin.test.junit)
    testImplementation(libs.junit)
}

tasks.test {
    useJUnit()
}
