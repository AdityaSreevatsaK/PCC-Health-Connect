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
    // Candidate only: the existing isolated resolver never applies external plugins.
    // Align full related families, not individual Netty modules. Failure or an
    // unexpected resolved member requires review; never copy this to the app blindly.
    add(pluginArtifacts.name, platform("io.grpc:grpc-bom:1.85.0"))
    add(pluginArtifacts.name, platform("io.netty:netty-bom:4.2.22.Final"))
    constraints {
        add(pluginArtifacts.name, "org.apache.commons:commons-compress:1.28.0") {
            version { strictly("1.28.0") }
        }
        add(pluginArtifacts.name, "org.bitbucket.b_c:jose4j:0.9.7") {
            version { strictly("0.9.7") }
        }
        // Actual resolved graph 50530115390 retained the vulnerable BC 1.79
        // family. Try a coordinated current security release, metadata only.
        for (module in listOf("bcprov-jdk18on", "bcpkix-jdk18on", "bcutil-jdk18on")) {
            add(pluginArtifacts.name, "org.bouncycastle:$module:1.87") {
                version { strictly("1.87") }
            }
        }
    }

}
tasks.register("resolvePluginArtifacts") {
    doLast {
        pluginArtifacts.resolve()
        // Report module coordinates only, not local paths or artifact bytes.
        val selected = pluginArtifacts.incoming.resolutionResult.allComponents
            .mapNotNull { it.moduleVersion }
        check(selected.any { it.group == "io.grpc" && it.name == "grpc-netty" && it.version == "1.85.0" })
        check(selected.filter { it.group == "io.grpc" }.all { it.version == "1.85.0" })
        check(selected.any { it.group == "io.netty" && it.name == "netty-codec-http2" && it.version == "4.2.22.Final" })
        check(selected.filter { it.group == "io.netty" && !it.name.startsWith("netty-tcnative") }.all { it.version == "4.2.22.Final" })
        check(selected.filter { it.group == "io.netty" && it.name.startsWith("netty-tcnative") }.all { it.version == "2.0.81.Final" })
        check(selected.any { it.group == "org.apache.commons" && it.name == "commons-compress" && it.version == "1.28.0" })
        check(selected.any { it.group == "org.bitbucket.b_c" && it.name == "jose4j" && it.version == "0.9.7" })
        val bc = selected.filter { it.group == "org.bouncycastle" }
        check(bc.map { it.name }.toSet() ==
            setOf("bcprov-jdk18on", "bcpkix-jdk18on", "bcutil-jdk18on"))
        check(bc.all { it.version == "1.87" })
        val coordinates = pluginArtifacts.incoming.resolutionResult.allComponents
            .mapNotNull { it.moduleVersion?.toString() }.distinct().sorted()
        val report = layout.buildDirectory.file("plugin-graph.txt").get().asFile
        report.parentFile.mkdirs()
        report.writeText(coordinates.joinToString("\n", postfix = "\n"))
        coordinates.forEach(::println)
    }
}
