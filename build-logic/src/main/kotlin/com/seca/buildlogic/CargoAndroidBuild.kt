package com.seca.buildlogic

import java.io.File
import javax.inject.Inject
import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.FileSystemOperations
import org.gradle.api.provider.ListProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.Internal
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.gradle.process.ExecOperations

/**
 * Builds a Rust crate into one shared library per Android ABI, laid out as `jniLibs` expects.
 *
 * Written here rather than taken from a plugin: the published Rust–Gradle plugins either fetch
 * their own toolchain from the network at build time or do not survive the configuration cache,
 * and F-Droid's build server accepts neither. This asks for nothing but `cargo` on the path and
 * the NDK the module already pins, and passes `--locked`, so the crates are exactly the ones in
 * `Cargo.lock`.
 */
abstract class CargoAndroidBuild : DefaultTask() {

    /** The crate's sources and manifest, not its `target` folder. */
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val sources: ConfigurableFileCollection

    @get:Internal
    abstract val crateDir: DirectoryProperty

    /** The library's name as Cargo writes it: `file_engine` becomes `libfile_engine.so`. */
    @get:Input
    abstract val libraryName: Property<String>

    /** The NDK root. Machine-specific, so not an input; its version is. */
    @get:Internal
    abstract val ndkDir: DirectoryProperty

    @get:Input
    abstract val ndkVersion: Property<String>

    /** The lowest Android the library is linked for: the app's minSdk. */
    @get:Input
    abstract val apiLevel: Property<Int>

    @get:Input
    abstract val abis: ListProperty<String>

    @get:Input
    abstract val cargo: Property<String>

    @get:Internal
    abstract val cargoTargetDir: DirectoryProperty

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @get:Inject
    abstract val exec: ExecOperations

    @get:Inject
    abstract val files: FileSystemOperations

    @TaskAction
    fun build() {
        val ndk = ndkDir.get().asFile
        val bin = File(ndk, "toolchains/llvm/prebuilt/$hostTag/bin")
        if (!bin.isDirectory) throw GradleException("No NDK toolchain at $bin")
        val crate = crateDir.get().asFile
        val targetDir = cargoTargetDir.get().asFile
        files.delete { delete(outputDir) }
        for (abi in abis.get()) {
            val target = Targets[abi] ?: throw GradleException("No Rust target known for the ABI $abi")
            val linker = File(bin, "${target.clang}${apiLevel.get()}-clang$scriptSuffix")
            val envKey = target.triple.uppercase().replace('-', '_')
            val ccKey = target.triple.replace('-', '_')
            exec.exec {
                commandLine(
                    cargo.get(), "build",
                    "--release",
                    "--locked",
                    "--target", target.triple,
                    "--manifest-path", File(crate, "Cargo.toml").absolutePath,
                    "--target-dir", targetDir.absolutePath,
                )
                // From the crate's own folder, so rustup reads its rust-toolchain.toml and every
                // machine compiles with the same Rust.
                workingDir(crate)
                environment("CARGO_TARGET_${envKey}_LINKER", linker.absolutePath)
                environment("CC_$ccKey", linker.absolutePath)
                environment("AR_$ccKey", File(bin, "llvm-ar$exeSuffix").absolutePath)
                // The same bytes from any checkout: no absolute path of this machine ends up in
                // the library, which is what lets a rebuild be compared with a release.
                environment(
                    "RUSTFLAGS",
                    "--remap-path-prefix=${crate.absolutePath}=file_engine " +
                        "--remap-path-prefix=${File(System.getProperty("user.home")).absolutePath}=~ " +
                        "-C link-arg=-Wl,--build-id=none",
                )
            }
            val built = File(targetDir, "${target.triple}/release/lib${libraryName.get()}.so")
            if (!built.isFile) throw GradleException("Cargo reported success but wrote no $built")
            files.copy {
                from(built)
                into(outputDir.dir(abi))
            }
        }
    }

    private class Target(val triple: String, val clang: String)

    private companion object {
        val Targets = mapOf(
            "arm64-v8a" to Target("aarch64-linux-android", "aarch64-linux-android"),
            "x86_64" to Target("x86_64-linux-android", "x86_64-linux-android"),
            "armeabi-v7a" to Target("armv7-linux-androideabi", "armv7a-linux-androideabi"),
            "x86" to Target("i686-linux-android", "i686-linux-android"),
        )

        val windows = System.getProperty("os.name").startsWith("Windows")

        val hostTag: String = when {
            windows -> "windows-x86_64"
            System.getProperty("os.name").startsWith("Mac") -> "darwin-x86_64"
            else -> "linux-x86_64"
        }

        /** The NDK's clang wrappers are batch files on Windows. */
        val scriptSuffix = if (windows) ".cmd" else ""
        val exeSuffix = if (windows) ".exe" else ""
    }
}
