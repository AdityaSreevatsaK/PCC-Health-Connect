import org.gradle.api.attributes.Bundling
import org.gradle.api.attributes.Category
import org.gradle.api.attributes.LibraryElements
import org.gradle.api.attributes.Usage
import org.gradle.api.attributes.java.TargetJvmVersion
import org.gradle.api.attributes.plugin.GradlePluginApiVersion

// Bundled Gradle core plugin: installs JVM ecosystem variant matching rules.
// No external plugin is applied and no Java build task is invoked.
plugins { id("java-base") }

// Resolve the candidate plugin marker/implementation closure as artifacts, never apply it.
// This graph may differ from the actual plugin classpath; strict app preflight is mandatory.
val pluginArtifacts = configurations.create("pluginArtifacts") {
    isCanBeResolved = true
    isCanBeConsumed = false
    attributes {
        attribute(Usage.USAGE_ATTRIBUTE, objects.named(Usage.JAVA_RUNTIME))
        attribute(Category.CATEGORY_ATTRIBUTE, objects.named(Category.LIBRARY))
        attribute(Bundling.BUNDLING_ATTRIBUTE, objects.named(Bundling.EXTERNAL))
        attribute(LibraryElements.LIBRARY_ELEMENTS_ATTRIBUTE, objects.named(LibraryElements.JAR))
        attribute(TargetJvmVersion.TARGET_JVM_VERSION_ATTRIBUTE, 17)
        attribute(GradlePluginApiVersion.GRADLE_PLUGIN_API_VERSION_ATTRIBUTE, objects.named("8.14.9"))
    }
    resolutionStrategy.failOnDynamicVersions()
    resolutionStrategy.failOnChangingVersions()
}
dependencies {
    add(pluginArtifacts.name, "com.android.application:com.android.application.gradle.plugin:8.11.1")
    add(pluginArtifacts.name, "org.jetbrains.kotlin.android:org.jetbrains.kotlin.android.gradle.plugin:2.2.21")
}
tasks.register("resolvePluginArtifacts") {
    doLast {
        pluginArtifacts.resolve()
        // Report module coordinates only, not local paths or artifact bytes.
        val coordinates = pluginArtifacts.incoming.resolutionResult.allComponents
            .mapNotNull { it.moduleVersion?.toString() }.distinct().sorted()
        val report = layout.buildDirectory.file("plugin-graph.txt").get().asFile
        report.parentFile.mkdirs()
        report.writeText(coordinates.joinToString("\n", postfix = "\n"))
        coordinates.forEach(::println)
    }
}
