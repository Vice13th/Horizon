import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
}

android {
    namespace = "horizon.observatory.orbitcore"
    compileSdk = 36

    defaultConfig {
        minSdk = 26
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlin { compilerOptions { jvmTarget.set(JvmTarget.JVM_17) } }
}

dependencies {
    implementation(project(":propagation-contract"))
    testImplementation(libs.junit)
    // Keep the adapter's reflection boundary: OrbitCore metadata must not enter this module's
    // Kotlin compile classpath or the app's KAPT boundary. Only the local module is bundled.
    runtimeOnly(project(":orbitcore-v2"))
    // OrbitCore uses kotlin.time.Instant and requires the Kotlin 2.4.0 runtime.
    implementation("org.jetbrains.kotlin:kotlin-stdlib:2.4.0")
}
