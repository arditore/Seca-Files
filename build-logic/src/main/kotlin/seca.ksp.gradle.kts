/**
 * KSP, for the modules whose code is generated at build time (Room's, in `:core:files`).
 *
 * Applied through this plugin rather than by id and version in the module: KSP then comes from
 * the same classpath as the Android and Kotlin plugins, and the Kotlin plugin is loaded once for
 * the whole build instead of once more for that module.
 */
plugins {
    id("com.google.devtools.ksp")
}
