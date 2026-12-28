plugins {
    id("org.jetbrains.kotlin.jvm")
}

dependencies {
    testImplementation(libs.junit)
}

// Exercise the same JNI library on Linux CI without needing an emulator.
val hostLibrary = layout.buildDirectory.file("native/libsatscope.so")
val hostReplay = tasks.register<Exec>("buildHostReceiver") {
    val source = rootProject.file("app/src/main/cpp/receiver.cpp")
    val headers = file(System.getProperty("java.home")).resolve("include")
    inputs.file(source)
    val spectrum = source.resolveSibling("spectrum.cpp")
    inputs.file(spectrum)
    outputs.file(hostLibrary)
    doFirst { hostLibrary.get().asFile.parentFile.mkdirs() }
    commandLine("g++", "-std=c++20", "-O2", "-Wall", "-Wextra", "-Werror", "-fPIC", "-shared",
        "-I$headers", "-I$headers/linux", source, spectrum, "-o", hostLibrary.get().asFile)
}

tasks.test {
    if (System.getProperty("os.name") == "Linux") {
        dependsOn(hostReplay)
        systemProperty("java.library.path", hostLibrary.get().asFile.parent)
    }
}
