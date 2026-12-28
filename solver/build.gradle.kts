plugins {
    alias(libs.plugins.android.library)
}

// The challenge solver for signed-in streams: QuickJS (quickjs-ng, MIT) built from
// src/main/cpp with the NDK's ndk-build (no CMake needed), running the same solver
// scripts (yt.solver.lib.min.js, yt.solver.core.min.js) from src/main/assets.
android {
    namespace = "io.github.grapedjuice.ytmrs.solver"
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }
    ndkVersion = "27.3.13750724"

    defaultConfig {
        minSdk = 26
        consumerProguardFiles("consumer-rules.pro")
        // Phones (the release app ships arm64-v8a only) and x86_64 emulators. Elsewhere the
        // library is missing and signed-in songs that need the solver don't play.
        ndk { abiFilters += listOf("arm64-v8a", "x86_64") }
        externalNativeBuild {
            ndkBuild {
                arguments += "-j${Runtime.getRuntime().availableProcessors()}"
            }
        }
    }

    externalNativeBuild {
        ndkBuild {
            path = file("src/main/cpp/Android.mk")
        }
    }

    buildFeatures {
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    api(project(":innertube"))
    implementation(libs.kotlinx.coroutines.core)

    testImplementation(libs.junit)
    testImplementation(libs.kotlin.test.junit)
}
