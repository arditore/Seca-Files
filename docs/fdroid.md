# Publishing Seca Files on F-Droid

Where Seca Files stands on F-Droid, what this repository has to keep doing for F-Droid to
rebuild it, and the order a release has to follow.

| | F-Droid | IzzyOnDroid |
|---|---|---|
| Seca Files | submitted ([!61736](https://gitlab.com/fdroid/fdroiddata/-/merge_requests/61736)), pipeline green and reproducible, waiting for review | not requested |

`fdroid/metadata/com.seca.files.yml` is a copy of the recipe in that merge request. While it
waits, the recipe lives on the `com.seca.files` branch of `gitlab.com/arditore/fdroiddata`, and a
new release goes into that same branch rather than a new merge request. Once it is merged,
`fdroiddata` holds the recipe, their bot follows new tags by itself (`AutoUpdateMode: Version`,
`UpdateCheckMode: Tags`), and the copy here only follows.

## Our signature, not F-Droid's

F-Droid signs with its own key unless it can rebuild, byte for byte, the APK published here; then
it distributes ours. For Seca Files this is not a preference. The app declares two signature
permissions it shares with Seca Contacts, Seca Phone and Seca Messages:
`com.seca.permission.READ_PROFILES`, to read the palette Seca Contacts keeps, and
`com.seca.permission.BACKUP`, for the plain names and simple icons settings. Android refuses to install an app
that declares a permission another app already declared under a different key
(`INSTALL_FAILED_DUPLICATE_PERMISSION`), so a Seca Files signed by F-Droid could not sit next to
a Seca Contacts signed by us.

The recipe therefore carries `Binaries`, which points at the APK attached to each GitHub release,
and `AllowedAPKSigningKeys`, the same certificate as in the three other Seca recipes:

```text
2fdea7b46beffe16459bb4dcdd34db5e0cb912274a5eb628e4b0d8a596211790
```

The choice cannot be undone once the app is published, so it is made from the first version.

## What the recipe does

- `subdir: apps/files` and `gradle: yes`: the release build of the app module.
- `sudo` installs **Debian's `rustup` package**, as the Seca Messages recipe does: their
  reviewers do not want the upstream installer script downloaded and run. It also installs
  `build-essential`: Cargo links the build scripts of crates such as `rustversion` and
  `blake3` with the host's C compiler, and their build image has none. The first run of the merge
  request failed on exactly that, `linker 'cc' not found`, which a build in WSL cannot show
  because Ubuntu comes with gcc.
- `prebuild` selects Rust 1.98.1 and adds the two Android targets. The same version and targets
  are named in `rust/file_engine/rust-toolchain.toml`, so a build on any machine takes them.
- `ndk: 28.0.13004108`, the NDK the other Seca apps build with. Both modules that touch native
  code read it from `seca.ndkVersion`, defaulting to that version.

Nothing is patched and there is no srclib. Every library comes from Maven Central or Google
Maven, the two Rust crates (`blake3`, `jni-sys`) come from crates.io with their versions locked
in `Cargo.lock`, and the build passes `--locked` so they cannot drift.

## Why the native library comes out the same everywhere

`build-logic`'s `CargoAndroidBuild` builds `rust/file_engine` for each ABI, and three things keep
two machines from producing different bytes:

1. **No absolute path.** Rust writes source paths into panic messages. The build remaps the
   crate folder to `file_engine` and the home folder to `~`, which covers Cargo's registry, so
   `/home/someone/...` never reaches the library.
2. **No build id.** The linker computes it from debug information that names local folders, and
   it survives stripping. The build links with `-Wl,--build-id=none`.
3. **The pinned toolchain.** Cargo runs from the crate folder, so rustup reads
   `rust-toolchain.toml` and uses 1.98.1 whatever the machine's default is.

The check, on any APK before it is published:

```sh
unzip -o app.apk 'lib/*'
readelf -n lib/*/libfile_engine.so | grep "Build ID"         # nothing
strings -a lib/*/libfile_engine.so | grep -E '/home/|/opt/|/builds/|/mnt/'   # nothing
```

## Building the APK that gets published

The published APK has to be built the way their server builds it: on Linux (WSL Ubuntu 24.04
here), with build tools 36.0.0, NDK 28.0.13004108 and Rust 1.98.1.

**Build from the exact commit the tag will point at.** Android Gradle Plugin writes the commit it
built from into every release APK, in `META-INF/version-control-info.textproto`. An APK built
from one commit and tagged on the next differs from F-Droid's rebuild in those bytes, even when
no line of code changed. The folder the build runs in does not matter: AGP writes `$PROJECT_DIR`
rather than the real path.

1. Clone the repository at that commit and build without the cache:
   `./gradlew --no-daemon --no-build-cache :apps:files:assembleRelease`. Without the release key
   the APK comes out unsigned, which is what we want here.
2. Sign it where the key is, with
   `apksigner sign --alignment-preserved ...`. Without that flag apksigner re-aligns the archive,
   which moves every entry and breaks the signature copy F-Droid's verification makes.
3. Create a **draft** GitHub release targeting that commit, named `v<versionName>`, and attach the
   APK as `seca-files-<versionName>.apk`. GitHub creates no tag for a draft.
4. Publish the release. The tag appears with the APK already behind it, so their build never
   lands in a window with nothing to fetch.

### What was checked for each release

For each one: two builds of the tagged commit, in two different folders, without the build
cache, must give the same unsigned APK; the native library in both ABIs must carry no build id
and no absolute path; the signed APK must be aligned and signed with the certificate above; and
apksigcopier, copying that signature onto the second build, must give back the published APK
byte for byte, which is the check F-Droid's server runs.

| Release | Commit | Unsigned APK, both builds | Signed APK on the release |
|---|---|---|---|
| 0.1.0-alpha2 | `7ecc845` | `a81d3f45eafe573220259ac8f3c8632716cf88a7751678b3d3a6cbe3cff507fa` | `3a8b1dba5d40721e21d4107374dcd3b530636858366daeeef8c819b5bdedb3c8` |
| 0.1.0-alpha3 | `ee1b6e9` | `e5cab33d11aa62647f2e195da2c2e9f7636ae18462502c491315a4dba5c6af0c` | `58db22ed9a0ea9799241739180b97ec9cebd8ef3d6799666c5a3d5f0852ac6e7` |

`fdroid build` itself was not run here, since the fdroidserver Debian ships is too old for
today's `fdroiddata`. Their CI ran it on the merge request, on 11 December 2026, for both: each
time it built the commit to an unsigned APK with the same SHA-256 as the two builds above,
fetched the APK from the release, and reported `...successfully verified` and
`supplied reference binary has allowed signer 2fdea7b4...`. The recipe in the merge request now
carries 0.1.0-alpha3 only, as their template asks before a merge.

Their `check apk` job flags one thing as major, `abi_diff`: `libfile_engine.so` exists for
arm64-v8a and x86_64, while the AndroidX libraries come in all four ABIs. It is deliberate and
explained in the merge request. A 32-bit phone installs the armeabi-v7a libraries, finds no
engine, and `ContentHasher` falls back to SHA-256 in Kotlin: the duplicate finder is slower,
and a file's details show no BLAKE3 button. Adding the two 32-bit targets would silence it, at
the cost of two more native libraries in every APK.

0.1.0-alpha1 was built on Windows before any of this and is not in the recipe. It stays on GitHub
only.

## Bumping the version

Three fields move in the recipe: `versionName`, `versionCode` and `commit` (the full hash, never
the tag name), plus `CurrentVersion` and `CurrentVersionCode`. In the app,
`apps/files/build.gradle.kts` carries `versionCode` and `versionName` itself, because F-Droid
reads them from the app's own build file and not from a convention plugin. Each versionCode has
its changelog in `apps/files/fastlane/metadata/android/<locale>/changelogs/<versionCode>.txt`,
under 500 characters.
