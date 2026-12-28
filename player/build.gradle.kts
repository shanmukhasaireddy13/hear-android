plugins {
    alias(libs.plugins.android.library)
}

android {
    namespace = "io.github.grapedjuice.ytmrs.player"
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }

    defaultConfig {
        minSdk = 26
        consumerProguardFiles("consumer-rules.pro")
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
    api(project(":jam"))
    api(project(":link"))
    api(project(":cast"))
    implementation(project(":solver"))
    api(libs.media3.session)
    implementation(libs.media3.exoplayer)
    implementation(libs.media3.datasource.okhttp)
    implementation(libs.media3.exoplayer.dash)
    implementation(libs.media3.exoplayer.hls)
    implementation(libs.okhttp)
    implementation(libs.androidx.core.ktx)
    implementation(libs.kotlinx.coroutines.core)

    // Only raises the version Media3 brings in; see the version catalog.
    constraints {
        api(libs.guava)
    }

    testImplementation(libs.junit)
    testImplementation(libs.kotlin.test.junit)
}
