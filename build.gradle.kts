import ru.vyarus.gradle.plugin.animalsniffer.AnimalSnifferExtension

plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.library) apply false
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.kotlin.serialization) apply false
    alias(libs.plugins.roborazzi) apply false
    alias(libs.plugins.animalsniffer) apply false
}

// Lint's NewApi skips plain Kotlin/JVM modules and their tests run on desktop Java, so
// animalsnifferMain checks that their main code calls nothing Android lacks at the minSdk.
subprojects {
    pluginManager.withPlugin("org.jetbrains.kotlin.jvm") {
        apply(plugin = "ru.vyarus.animalsniffer")
        dependencies { "signature"("${rootProject.libs.gummy.bears.get()}@signature") }
        configure<AnimalSnifferExtension> {
            // Not the tests, which only ever run on desktop Java.
            sourceSets = listOf(the<SourceSetContainer>()["main"])
        }
    }
}
