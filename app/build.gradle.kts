import org.gradle.api.artifacts.dsl.LockMode

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}
android {
    namespace = "org.pcc.health"
    compileSdk = 36
    buildToolsVersion = "35.0.0"
    defaultConfig {
        applicationId = "org.pcc.health.capability"
        minSdk = 28
        targetSdk = 36
        versionCode = 1
        versionName = "0.1.0"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    lint { abortOnError = true; warningsAsErrors = false }
}
kotlin { jvmToolchain(17) }
dependencies {
    implementation("androidx.health.connect:connect-client:1.1.0")
    testImplementation("junit:junit:4.13.2")
}
dependencyLocking {
    lockAllConfigurations()
    lockMode.set(LockMode.STRICT)
}
configurations.configureEach {
    resolutionStrategy.failOnDynamicVersions()
    resolutionStrategy.failOnChangingVersions()
}
// Discovery only. Resolve configurations without compiling or running the app.
tasks.register("resolveH2Dependencies") {
    doLast {
        configurations.filter { it.isCanBeResolved }.sortedBy { it.name }.forEach {
            println("Resolving ${it.name}")
            it.resolve()
        }
    }
}
