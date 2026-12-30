import java.security.SecureRandom
import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    // Records and compares the screenshot tests' pictures.
    alias(libs.plugins.roborazzi)
}

// The phone app's own version, apart from the desktop app's.
val appVersion = "0.0.3"

// Keep the default release small, but allow a separate APK for 32-bit ARM phones.
val releaseAbi = providers.gradleProperty("aeriAbi").orElse("arm64-v8a").get()
require(releaseAbi in setOf("arm64-v8a", "armeabi-v7a")) {
    "aeriAbi must be arm64-v8a or armeabi-v7a"
}

// 0.4.1 is 401, 1.12.3 is 11203: each part below 100, and a later version always counts higher.
val appVersionCode: Int = appVersion.substringBefore('-').split('.').map { it.toInt() }
    .let { (major, minor, patch) -> major * 10000 + minor * 100 + patch }

// A real release key, when keystore.properties (never committed) says where it is. See README.md.
val keystoreProps = Properties().apply {
    val f = rootProject.file("keystore.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}

// `text` XORed with random bytes made for this build, and those bytes, both in hex. That only keeps
// it from being a plain string in the APK: both halves are in there, so whoever takes the app
// apart can put them together. It is no real secrecy.
fun masked(text: String): Pair<String, String> {
    val plain = text.toByteArray()
    val pad = ByteArray(plain.size).also { SecureRandom().nextBytes(it) }
    fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }
    return hex(ByteArray(plain.size) { (plain[it].toInt() xor pad[it].toInt()).toByte() }) to hex(pad)
}

// The Last.fm API key and secret, from YTM_LASTFM_API_KEY and YTM_LASTFM_API_SECRET (the same
// variables the desktop build reads), masked. A build without them has Last.fm off.
val lastFm: Pair<String, String> = run {
    val key = providers.environmentVariable("YTM_LASTFM_API_KEY").orNull?.trim().orEmpty()
    val secret = providers.environmentVariable("YTM_LASTFM_API_SECRET").orNull?.trim().orEmpty()
    masked(if (key.isEmpty() || secret.isEmpty()) "" else "$key\n$secret")
}

// The access key for the lyrics proxy, from LYRICS_PROXY_KEY (the same variable the desktop build
// reads), masked. A build without one sends no key.
val lyricsKey: Pair<String, String> = run {
    val key = providers.environmentVariable("LYRICS_PROXY_KEY").orNull?.trim().orEmpty()
    // The form the proxy takes: a release with any other key would have it refused. The value stays
    // out of the message, which ends up in the build's log.
    check(key.isEmpty() || Regex("[A-Za-z0-9_-]{32,128}").matches(key)) {
        "LYRICS_PROXY_KEY isn't a key: it takes 32 to 128 letters, digits, - and _"
    }
    masked(key)
}

// Only the release workflow sets this (see the signing below): it made this build.
val releaseWorkflow = !System.getenv("REQUIRE_RELEASE_KEY").isNullOrEmpty()

/** Puts the license texts of what is in the app into the APK, from the repository's own files. */
abstract class LicenseAssets : DefaultTask() {
    /** Each file's name in the APK's licenses folder, and the file. */
    @get:Input
    abstract val names: ListProperty<String>

    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val files: ListProperty<RegularFile>

    /** QuickJS's table header, which opens with the Unicode license. */
    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val unicodeHeader: RegularFileProperty

    @get:OutputDirectory
    abstract val out: DirectoryProperty

    @TaskAction
    fun copy() {
        val dir = out.get().asFile.resolve("licenses")
        dir.deleteRecursively()
        dir.mkdirs()
        names.get().zip(files.get()).forEach { (name, file) -> file.asFile.copyTo(dir.resolve(name)) }
        val header = unicodeHeader.get().asFile.readText().replace("\r\n", "\n")
        val license = header.substringAfter("/*\nUNICODE LICENSE", "").substringBefore("\n*/", "")
        check(license.isNotEmpty()) { "No Unicode license at the top of ${unicodeHeader.get().asFile}" }
        dir.resolve("Unicode-3.0.txt").writeText("UNICODE LICENSE$license\n")
    }
}

androidComponents {
    onVariants { variant ->
        val root = rootProject.layout.projectDirectory
        val task = tasks.register<LicenseAssets>("${variant.name}LicenseAssets") {
            listOf(
                "THIRD_PARTY_NOTICES.md" to "THIRD_PARTY_NOTICES.md",
                "LICENSE" to "LICENSE",
                "licenses/Apache-2.0.txt" to "Apache-2.0.txt",
                "licenses/OFL-1.1.txt" to "OFL-1.1.txt",
                "solver/src/main/cpp/quickjs/LICENSE" to "QuickJS.txt",
            ).forEach { (path, name) ->
                names.add(name)
                files.add(root.file(path))
            }
            unicodeHeader.set(root.file("solver/src/main/cpp/quickjs/libunicode-table.h"))
        }
        variant.sources.assets?.addGeneratedSourceDirectory(task, LicenseAssets::out)
    }
}

android {
    namespace = "io.github.grapedjuice.ytmrs"
    // The NDK the :solver module builds with: also strips its library when the APK is packed.
    ndkVersion = "27.1.12297006"
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }

    defaultConfig {
        applicationId = "app.hear.music"
        minSdk = 26
        targetSdk = 37
        versionCode = appVersionCode
        versionName = appVersion
        manifestPlaceholders["appLabel"] = "Hear"
        buildConfigField("String", "LASTFM_MASKED", "\"${lastFm.first}\"")
        buildConfigField("String", "LASTFM_PAD", "\"${lastFm.second}\"")
        buildConfigField("String", "LYRICS_KEY_MASKED", "\"${lyricsKey.first}\"")
        buildConfigField("String", "LYRICS_KEY_PAD", "\"${lyricsKey.second}\"")
        buildConfigField("boolean", "RELEASE_WORKFLOW", "$releaseWorkflow")
    }

    signingConfigs {
        if (keystoreProps.getProperty("storeFile") != null) {
            create("release") {
                storeFile = rootProject.file(keystoreProps.getProperty("storeFile"))
                storePassword = keystoreProps.getProperty("storePassword")
                keyAlias = keystoreProps.getProperty("keyAlias")
                keyPassword = keystoreProps.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        debug {
            // Side-by-side dev build so production Hear keeps its own login, cache, and data.
            applicationIdSuffix = ".dev"
            versionNameSuffix = "-dev"
            manifestPlaceholders["appLabel"] = "Hear Dev"
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // The release key from keystore.properties when there is one; otherwise the debug
            // key, so the build still installs for testing (not for publishing). The release
            // workflow sets REQUIRE_RELEASE_KEY, which turns that fallback into an error.
            signingConfig = signingConfigs.findByName("release") ?: run {
                check(!releaseWorkflow) {
                    "REQUIRE_RELEASE_KEY is set but keystore.properties has no storeFile: not signing with the debug key."
                }
                signingConfigs.getByName("debug")
            }
            // One ABI per release APK keeps downloads small on both 32-bit and 64-bit phones.
            ndk { abiFilters += releaseAbi }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    // The app's text is English only: leave out the libraries' strings in other languages.
    androidResources {
        localeFilters += "en"
    }

    testOptions {
        unitTests {
            // The screen tests draw with the app's own strings, fonts and drawables.
            isIncludeAndroidResources = true
            // Robolectric reaches into these on Java 17 and later.
            all {
                it.jvmArgs(
                    "--add-opens=java.base/java.lang=ALL-UNNAMED",
                    "--add-opens=java.base/java.util=ALL-UNNAMED",
                    "--add-opens=java.base/java.io=ALL-UNNAMED",
                    "--add-opens=java.base/java.net=ALL-UNNAMED",
                    "--add-opens=java.base/java.security=ALL-UNNAMED",
                    "--add-opens=java.base/java.text=ALL-UNNAMED",
                    "--add-opens=java.base/jdk.internal.access=ALL-UNNAMED",
                )
            }
        }
    }

    packaging {
        // Native libraries go in compressed (QuickJS: about 780 KB, 380 KB packed) and are
        // unpacked at install, which costs the APK less than storing them page-aligned.
        jniLibs.useLegacyPackaging = true
        resources.excludes += "/META-INF/{AL2.0,LGPL2.1}"
        // Only used by a debugger attached to coroutines, and by Kotlin reflection, which the app does not use.
        resources.excludes += "DebugProbesKt.bin"
        resources.excludes += "kotlin/**.kotlin_builtins"
    }
}

dependencies {
    implementation(project(":player"))
    implementation(project(":innertube"))

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.foundation)
    implementation(libs.compose.material3)
    implementation(libs.material.color.utilities)
    implementation(libs.coil.compose)
    implementation(libs.coil.network.okhttp)
    // Draws what is behind a bar, blurred and bent at the rim: the Liquid Glass look.
    implementation(libs.backdrop)

    testImplementation(libs.junit)
    // Screen tests without a phone: Robolectric runs them, Roborazzi takes the pictures.
    testImplementation(libs.compose.ui.test.junit4)
    testImplementation(libs.robolectric)
    testImplementation(libs.roborazzi)
    testImplementation(libs.roborazzi.compose)
    // The empty activity the tests draw in: debug builds only.
    debugImplementation(libs.compose.ui.test.manifest)
}
