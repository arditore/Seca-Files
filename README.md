# Seca Files

```text
     .------.
    | .----. |     S E C A   F I L E S
    | | == | |
    | | == | |     the file manager of the Seca suite
    | | == | |     for Android
    | '----' |
    |   ()   |     no account, no network, no Google.
     '------'
```

*A file manager that cannot send your files anywhere.*

<div align="center">

[![Android](https://img.shields.io/badge/android-12%2B-3f7f6f)](#-which-phone)
[![Network](https://img.shields.io/badge/network-none-3f7f6f)](#-what-stays-on-the-phone)
[![License](https://img.shields.io/badge/license-GPL--3.0--or--later-4a90a4)](LICENSE)
[![Google](https://img.shields.io/badge/google-none-5a6b7c)](#-what-stays-on-the-phone)

</div>

---

Seca Files is the fourth app of [Seca](https://github.com/arditore/Seca), next to
Seca Contacts, Seca Phone and Seca Messages. Same Material 3 Expressive design,
same palette, same rules: no account, no server, nothing from Google.

It does not have the `INTERNET` permission. Not "we promise not to": the
permission is absent, so the system refuses any connection whatever the code
asks for, and the build fails if a library ever tries to add it.

Seca Files is **in alpha**.

<table>
<tr>
<td width="25%" valign="top" align="center">
<img src="apps/files/fastlane/metadata/android/en-US/images/icon.png" width="64"><br>
<b>Seca Files</b><br>
<sub>files</sub>
</td>
<td width="25%" valign="top" align="center">
<a href="https://github.com/arditore/Seca"><img src="https://raw.githubusercontent.com/arditore/Seca/main/apps/contacts/fastlane/metadata/android/en-US/images/icon.png" width="64"></a><br>
<b>Seca Contacts</b><br>
<sub>the address book</sub>
</td>
<td width="25%" valign="top" align="center">
<a href="https://github.com/arditore/Seca"><img src="https://raw.githubusercontent.com/arditore/Seca/main/apps/phone/fastlane/metadata/android/en-US/images/icon.png" width="64"></a><br>
<b>Seca Phone</b><br>
<sub>calls</sub>
</td>
<td width="25%" valign="top" align="center">
<a href="https://github.com/arditore/Seca"><img src="https://raw.githubusercontent.com/arditore/Seca/main/apps/messages/fastlane/metadata/android/en-US/images/icon.png" width="64"></a><br>
<b>Seca Messages</b><br>
<sub>texts, pictures, Seca Link</sub>
</td>
</tr>
</table>

## 📁 What it does

- **Browse** the phone's storage, a memory card or a USB stick, with a path bar
  you can tap back through. Folders shared by other apps (a cloud app, a
  network share) open through Android's own picker.
- **Copy, move, rename, make folders**, one file or a selection, with a progress
  bar and a cancel button. When a name is taken you choose: replace, keep both,
  skip, or merge two folders. A copy is written under a temporary name and only
  takes its real one once complete, so a copy cut short never looks whole.
- **A real trash.** What you delete waits there, ready to be restored, until
  the trash empties on its own after the number of days you choose (30 by
  default). Restoring puts a file back where it was, and
  makes its folder again if that has gone. How it works:
  [docs/files/trash.md](docs/files/trash.md).
- **Search** by name across every volume. Case and accents do not matter, so
  `ete` finds `Été.jpg`, and every word counts, in any order. `.pdf`,
  `ext:pdf` and `type:image` filter as you type.
- **Categories**: images, videos, audio, documents, archives, APKs, downloads,
  large files and recent files.
- **Storage analysis**: what takes the room, by kind, by folder and by file.
  What no app can see (Android itself, installed apps and their data) is
  shown as one slice and named as such, rather than spread over the others.
- **Duplicates**: files with the same content, found by size first, then by a
  sample of each end, and only then read in full, with BLAKE3 in a small Rust
  engine (SHA-256 where the engine is not there).
- **Favourites** for the folders you keep going back to.
- **Previews** without leaving the app: images, PDF pages, audio, video, text,
  Office and OpenDocument files (DOCX, XLSX, PPTX, ODT, CSV) as their text,
  slides and tables, archives (ZIP, TAR, tar.gz) with extraction, and APKs.
- **APKs**: the package name, the version, the version already installed and
  the permissions it asks for, then Install hands it to Android's installer,
  which asks you again. An APK downloaded in the browser shows up in
  Downloads and in the APK category.
- **Details and checksum** of any file, to compare a download with the value its
  site publishes.
- **No pop-up messages.** What went through is already on the screen, so the
  app does not say it again. Only a failure is told, in a dialog you close.
- **App lock and private screen**, as in the other Seca apps.

## 🖼️ Screens

> *The suite's design, applied to your files.*

| Home | A folder | A PDF, without leaving the app |
|---|---|---|
| <img src="apps/files/fastlane/metadata/android/en-US/images/phoneScreenshots/1.png" width="240"> | <img src="apps/files/fastlane/metadata/android/en-US/images/phoneScreenshots/2.png" width="240"> | <img src="apps/files/fastlane/metadata/android/en-US/images/phoneScreenshots/3.png" width="240"> |

| A name already taken | The trash | Settings |
|---|---|---|
| <img src="apps/files/fastlane/metadata/android/en-US/images/phoneScreenshots/4.png" width="240"> | <img src="apps/files/fastlane/metadata/android/en-US/images/phoneScreenshots/5.png" width="240"> | <img src="apps/files/fastlane/metadata/android/en-US/images/phoneScreenshots/6.png" width="240"> |

## 🔒 What stays on the phone

- **No Internet access.** There is nowhere for anything to be sent. The
  merged manifest of every build is checked for the permission, and the build
  fails if it is there.
- **No analytics, no ads, no crash reporting, no trackers.** If the app
  crashes, the report stays on the phone; it is offered to you the next time,
  and leaves only if you read it and choose to send it.
- **No Google anything.** No `com.google.android.gms`, `com.google.firebase`
  or `com.google.android.play` artifact may reach the release: the
  `verifyReleaseNoProprietaryDependencies` task fails the build otherwise.
- **The index stays in memory.** The list search, categories and the storage
  chart read from is built on the phone, in the app's memory, and never written
  anywhere. Thumbnails are made in memory and never saved either.
- **Settings and favourites stay in the app** and are left out of Android's
  backup.

How to check all of this yourself: [docs/files/privacy.md](docs/files/privacy.md).

## 🔑 Permissions

| Permission | Why |
|---|---|
| All files access | To list, copy, move and put in the trash anywhere on the shared storage. You grant it in the phone's settings and can take it back there at any time. Without it, the app still opens the folders you lend it through Android's picker. |
| Install apps | Only when you tap Install on an APK. Android asks you again before anything is installed. |
| Fingerprint or face | Only when you turn the app lock on. |
| Seca colors | Reads the palette the Seca apps share, from Seca Contacts only, which only apps signed with the same key can do. |

What Android does not let any file manager do, and how the app deals with it:
[docs/files/permissions.md](docs/files/permissions.md).

## 🎨 Part of the suite

Seca Files uses the suite's design system unchanged: the same components, the
same palettes, the black theme for OLED screens. With Seca Contacts installed,
a palette picked in any Seca app is the palette of all four. Without it, Seca
Files keeps its own choice and works the same on its own.

The shared modules are a copy of those in the Seca repository, kept in step as
[docs/shared-modules.md](docs/shared-modules.md) describes.

## 🌍 Languages

English, French, Spanish, Polish, German, Turkish, Simplified Chinese and
Persian, following the phone's language or the per-app language of Android 13.
Nothing ships half translated: a test fails if one string is missing in one
language.

Translations are welcome, in `apps/files/src/main/res/values-<language>/strings.xml`.

## 📶 Which phone?

Any phone running Android 12 or newer. Seca Files needs neither Google Play nor
Google services, and uses neither when they are there.

[GrapheneOS](https://grapheneos.org) is recommended, not required.

## 🚫 What it does not do

- **No `Android/data` or `Android/obb`.** Android closes them to every app since
  Android 11, whatever permission it holds; search and the storage chart leave
  them out.
- **No secure erase.** Deleting frees the space; it does not overwrite it, and
  on flash storage no app can promise otherwise. The settings say so.
- **No RAR or 7z.** Android has no decoder for them; another app can open them.
- **No downloads.** Without the network, there is nothing to download with.
  Your browser downloads, Seca Files opens what it downloaded.

## 🧱 Build

Requirements: JDK 17, the Android SDK (platform `android-37`, build-tools
36.0.0) and NDK 28.0.13004108, plus rustup for the checksum engine: Rust
1.98.1 and its two Android targets are named in
`rust/file_engine/rust-toolchain.toml`, and rustup fetches them on the first
build. Cargo also needs a C toolchain for the computer itself, to link the
crates' build scripts (`build-essential` on Debian or Ubuntu). These are the versions F-Droid builds with, which is what lets it
rebuild the published APK byte for byte.

```sh
./gradlew :apps:files:assembleDebug
./gradlew testDebugUnitTest
./gradlew check
```

Without Rust, `-Pseca.files.rust=false` builds the app without the engine; it
then hashes in Kotlin, more slowly, with the same results.

```sh
./gradlew :apps:files:assembleDebug -Pseca.files.rust=false
```

A release build is unsigned unless you have the release key.
`-Pseca.signReleaseWithDebugKey` signs it with the debug key so it installs over
a debug build:

```sh
./gradlew :apps:files:assembleRelease -Pseca.signReleaseWithDebugKey
```

The engine has its own tests. Clippy is not part of the pinned toolchain, since
the build does not need it, so add it once first:

```sh
cd rust/file_engine
rustup component add clippy
cargo test && cargo clippy --all-targets
```

The APKs attached to the releases are built so that F-Droid can rebuild them
byte for byte and distribute them with this project's signature. How, and where
the F-Droid submission stands: [docs/fdroid.md](docs/fdroid.md).

## 🙏 Donations

Seca is free, has no account, no server of mine and nothing to sell. It is paid
for in evenings, Seca Files included. These are the same addresses as for the
rest of the suite; the only thing a donation changes is the number of evenings.

| | |
|---|---|
| **Bitcoin** (native SegWit) | `bc1qv2qj8kt9e9pf3tc47pzv4htqqav5dnxcezqez2` |
| **Ethereum** (ERC-20) | `0xFFDD9b2C24CF091616d352666cFf33C4148e7569` |
| **Monero** | `42pmm46UVmy9sUjmhjvynNFiAqW2hNjnCfuTAvTBYns7NnBps54gRtrLuixzjER5QfXm7f1o32dRv6qa7whAseoDPdsoHam` |

Three things this does not buy, so that nobody has to wonder: a feature, a
place in the queue, or any say in what Seca does with your files, which is
nothing. Issues are answered in the order they can be answered in, by whoever
reported them, paid or not.

Coins rather than a platform because a donation page wants a name, an address
and a bank, and none of the three above asks you for yours. Nothing in the app
mentions this page: a file manager that asks you for money while it reads your
storage is the thing Seca exists not to be.

## 📜 License

[GPL-3.0-or-later](LICENSE), like Seca Contacts and Seca Phone.

**The code is free; the name is not.** Fork it, change it, ship it, under your
own name and icon. "Seca" and the app icons are reserved, which is how a fork
stays tellable apart from this one: [TRADEMARK.md](TRADEMARK.md).

Contributions are welcome and the terms are in
[CONTRIBUTING.md](CONTRIBUTING.md). See [NOTICE](NOTICE) for who holds what,
and the third-party code the app carries.

---

```text
     .------.
    | .----. |   Your files stay on your phone.
    | |    | |   Your trash can be emptied, or not.
    | '----' |   Nobody else is looking.
     '------'
```
