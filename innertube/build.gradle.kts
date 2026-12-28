import org.jetbrains.kotlin.gradle.dsl.JvmTarget

// Pure Kotlin/JVM: no Android imports here, so the module can move to a
// multiplatform target later.
plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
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
    api(libs.okhttp)
    api(libs.kotlinx.serialization.json)
    api(libs.kotlinx.coroutines.core)

    testImplementation(libs.kotlin.test.junit)
    testImplementation(libs.junit)
}

tasks.test {
    useJUnit()
    // Live tests reach YouTube; they run only with -Dytm.live=true.
    systemProperty("ytm.live", System.getProperty("ytm.live") ?: "false")
    // With -Dytm.capture=true as well, CaptureTest rewrites the fixtures in src/test/resources.
    systemProperty("ytm.capture", System.getProperty("ytm.capture") ?: "false")
}
