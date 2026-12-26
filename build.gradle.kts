import org.jetbrains.intellij.platform.gradle.IntelliJPlatformType
import org.jetbrains.intellij.platform.gradle.TestFrameworkType
import org.jetbrains.intellij.platform.gradle.models.ProductRelease

plugins {
    id("org.jetbrains.kotlin.jvm")
    id("org.jetbrains.intellij.platform")
}

dependencies {
    testImplementation("junit:junit:4.13.2")

    // IntelliJ Platform Gradle Plugin Dependencies Extension - read more: https://plugins.jetbrains.com/docs/intellij/tools-intellij-platform-gradle-plugin-dependencies-extension.html
    intellijPlatform {
        intellijIdea("2026.2.5")
        bundledPlugins("org.jetbrains.plugins.yaml", "com.jetbrains.sh")
        testFramework(TestFrameworkType.Platform)
    }
}

intellijPlatform {
    pluginVerification {
        // Plugin Verifier 1.411 cannot resolve 2026.3's com.intellij.modules.xml pluginAlias
        // (the classes exist in the bundled com.intellij.xml plugin), so ignore only that
        // cascade of false positives; see verifier-ignored-problems.txt.
        ignoredProblemsFile = file("verifier-ignored-problems.txt")
        ides {
            select {
                types = listOf(IntelliJPlatformType.IntellijIdea)
                channels = listOf(ProductRelease.Channel.RELEASE)
                sinceBuild = "262"
            }
        }
    }
}
