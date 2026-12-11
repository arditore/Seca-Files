plugins {
    id("seca.android.application")
    id("seca.compose")
    // A file manager that cannot reach the network: the build fails if any library ever asks
    // for it on the app's behalf.
    id("seca.android.offline")
}

android {
    namespace = "com.seca.files"
    // The NDK the Rust engine in core:files is built with, so the native libraries are stripped
    // here by the same tools that linked them.
    ndkVersion = providers.gradleProperty("seca.ndkVersion").getOrElse("28.0.13004108")
    defaultConfig {
        applicationId = "com.seca.files"
        // Written out here, not only in the shared convention plugin: F-Droid reads the version
        // of an app from its own build file, and finds nothing in a plugin it does not run.
        versionCode = 3
        versionName = "0.1.0-alpha3"
    }
    buildFeatures { compose = true }
    // The app's own unit tests check names and constants, not resources. Merging a test
    // manifest without the libraries' would only warn that the notification permission the
    // main manifest removes is not there to remove.
    testOptions { unitTests.isIncludeAndroidResources = false }
}

dependencies {
    implementation(project(":core:design"))
    implementation(project(":core:suite"))
    implementation(project(":core:files"))
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    // Apache-2.0, AndroidX. Seca Files' own settings, read as a flow so every screen follows a change.
    implementation(libs.androidx.datastore.preferences)

    testImplementation(libs.junit)
}
