import org.jetbrains.kotlin.gradle.dsl.JvmTarget

// Listen together: the room's protocol, the connection and the sync decisions. Pure
// Kotlin/JVM like :innertube, so all of it is tested on the JVM.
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
    // Track, OkHttp, kotlinx.serialization's JSON tree and coroutines.
    api(project(":innertube"))

    testImplementation(libs.kotlin.test.junit)
    testImplementation(libs.junit)
}

tasks.test {
    useJUnit()
    // The live test joins the real relay; it runs only with -Dytm.live=true.
    systemProperty("ytm.live", System.getProperty("ytm.live") ?: "false")
}
