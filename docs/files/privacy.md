# Checking the privacy claims yourself

Seca Files says it cannot send anything anywhere. That is meant to be checked,
not believed. Here is how, from the source and from an installed APK.

## The network permission is absent

The build verifies every variant's merged manifest, the one that really ships
with every library's manifest folded in, and fails if it asks for
`android.permission.INTERNET`:

```sh
./gradlew :apps:files:verifyReleaseNoNetworkPermission
```

The task runs before every `assembleRelease`, `assembleDebug` and `check`, so a
build that gained the permission does not come out at all. The check is
`build-logic/src/main/kotlin/com/seca/buildlogic/VerifyNoNetworkPermission.kt`.

On an APK, with the SDK's build tools:

```sh
aapt2 dump permissions SecaFiles.apk
```

lists every permission the app holds. `INTERNET` is not among them. On a phone,
the app's page in the system settings shows the same list.

Without that permission, Android refuses to open a socket for the app, whatever
its code or its libraries try.

## No Google artifact

```sh
./gradlew :apps:files:verifyReleaseNoProprietaryDependencies
```

fails if anything from `com.google.android.gms`, `com.google.firebase` or
`com.google.android.play` reaches the release's runtime classpath. It also runs
before every release build.

## No analytics, no crash reporting service

The libraries the app ships are AndroidX, Kotlin and kotlinx.coroutines, and in
the checksum engine BLAKE3 and its few helpers. The full list is in
`gradle/libs.versions.toml`, `rust/file_engine/Cargo.toml` and
`rust/file_engine/Cargo.lock`, and in the app under Settings, About.

```sh
./gradlew :apps:files:dependencies --configuration releaseRuntimeClasspath
```

prints everything that ends up in the release.

When the app crashes, `SecaCrashReport` writes the stack trace to the app's own
storage. The next time the app opens, it offers to show it; it leaves the
phone only if you read it and choose to share it, with the app you pick.

## What is stored, and where

| What | Where | Leaves the phone? |
|---|---|---|
| Settings | DataStore, in the app's private storage | No; excluded from Android's backup |
| Favourites, search history, operations under way | Room database, in the app's private storage | No; excluded from Android's backup |
| The index for search, categories and the chart | The app's memory only | Never written to storage |
| Thumbnails | The app's memory only | Never written to storage |
| The trash | `.SecaTrash` at the root of each volume | It is your files, where they were |

The search history can be turned off and cleared in the settings.

`android:allowBackup="false"` and the data extraction rules in
`apps/files/src/main/res/xml/data_extraction_rules.xml` keep the app's data out
of cloud backups and device-to-device transfers.

## Sharing and opening files

When you share a file or open it in another app, Seca Files lends that one file
through its `FileProvider`, which is not exported: no app can ask it for a
file, it only answers for the ones you hand out, for as long as the receiving
app keeps it open.
