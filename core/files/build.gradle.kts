import com.android.build.api.variant.LibraryAndroidComponentsExtension
import com.seca.buildlogic.CargoAndroidBuild

plugins {
    id("seca.android.library")
    id("seca.ksp")
}

android {
    namespace = "com.seca.core.files"
    // Pinned so the Rust engine is linked, and stripped, by the same NDK on every machine: the
    // one F-Droid builds the Seca apps with, which is what lets it rebuild the same bytes.
    ndkVersion = providers.gradleProperty("seca.ndkVersion").getOrElse("28.0.13004108")
}

ksp {
    // The schema of each version is kept in the repository, so a migration can be checked
    // against what really shipped rather than against what the code looks like today.
    arg("room.schemaLocation", "$projectDir/schemas")
}

dependencies {
    api(libs.kotlinx.coroutines.android)
    implementation(libs.androidx.core.ktx)
    // Apache-2.0, AndroidX. The favourites, the search history and the journal of operations
    // under way: rows that must survive a restart and change together or not at all.
    // api: FilesDatabase is a RoomDatabase, and the app that opens it has to see that type.
    api(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)

    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.core)
    testImplementation(libs.kotlinx.coroutines.test)
}

// The native engine. On by default; -Pseca.files.rust=false builds without it, and the app then
// hashes in Kotlin instead, more slowly but with the same results.
val withRust = providers.gradleProperty("seca.files.rust").map { it.toBoolean() }.getOrElse(true)
if (withRust) {
    val crate = rootProject.layout.projectDirectory.dir("rust/file_engine")
    val androidComponents = extensions.getByType<LibraryAndroidComponentsExtension>()
    val cargoBuild = tasks.register<CargoAndroidBuild>("cargoBuildFileEngine") {
        group = "build"
        description = "Builds rust/file_engine for every ABI the app ships."
        sources.from(crate.file("Cargo.toml"), crate.file("Cargo.lock"), crate.dir("src"))
        crateDir.set(crate)
        libraryName.set("file_engine")
        ndkDir.set(androidComponents.sdkComponents.ndkDirectory)
        ndkVersion.set(android.ndkVersion)
        apiLevel.set(31)
        // A 64-bit phone, and the emulator. A 32-bit phone gets the Kotlin hashing.
        abis.set(listOf("arm64-v8a", "x86_64"))
        cargo.set(providers.gradleProperty("seca.cargo").orElse(findCargo()))
        cargoTargetDir.set(layout.buildDirectory.dir("cargo"))
        outputDir.set(layout.buildDirectory.dir("generated/jniLibs/fileEngine"))
    }
    androidComponents.onVariants { variant ->
        variant.sources.jniLibs?.addGeneratedSourceDirectory(cargoBuild, CargoAndroidBuild::outputDir)
    }
}

/**
 * Cargo from the path, or from rustup's own folder when the path does not have it: a build
 * started from an IDE, or a later step of a build server, does not always inherit the shell's
 * PATH. Which toolchain it runs is then up to rust/file_engine/rust-toolchain.toml.
 */
fun findCargo(): String {
    val exe = if (System.getProperty("os.name").startsWith("Windows")) "cargo.exe" else "cargo"
    val onPath = System.getenv("PATH").orEmpty().split(File.pathSeparator)
        .map { File(it, exe) }
        .firstOrNull { it.isFile }
    val rustup = File(System.getProperty("user.home"), ".cargo/bin/$exe")
    return (onPath ?: rustup.takeIf { it.isFile })?.absolutePath ?: "cargo"
}
