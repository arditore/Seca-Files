plugins {
    `kotlin-dsl`
}

// No toolchain pinned to one JDK: any from 17 up builds this. A distribution build server brings
// its own, and asking for an exact one there fails before a line is compiled.
java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) }
}

dependencies {
    implementation("com.android.tools.build:gradle:${libs.versions.agp.get()}")
    implementation("org.jetbrains.kotlin:kotlin-gradle-plugin:${libs.versions.kotlin.get()}")
    implementation("org.jetbrains.kotlin:compose-compiler-gradle-plugin:${libs.versions.kotlin.get()}")
    // On this classpath rather than applied with a version in a module: a module that brought
    // its own copy would load the Kotlin plugin a second time beside this one, which Gradle
    // warns may break the build.
    implementation("com.google.devtools.ksp:com.google.devtools.ksp.gradle.plugin:${libs.versions.ksp.get()}")
}
