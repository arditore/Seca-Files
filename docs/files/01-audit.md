# Seca Files: audit of the Seca repository and integration plan

Written before any code, as the first phase of Seca Files. It records what the three
existing apps are made of, what makes them look like one family, and how a fourth app
joins them without a second architecture growing beside the first.

## 1. What the repository is

One Gradle build, one version catalog, one convention plugin per kind of module:

| Path | What it holds |
|---|---|
| `build-logic/` | Convention plugins `seca.android.application`, `seca.android.library`, `seca.compose`, and the `VerifyNoProprietaryDependencies` task |
| `core/model` | Plain models (`SecaContact`, `Profile`, calendars, the backup cipher) |
| `core/design` | **The whole visual system**: theme, palettes, shapes, type, motion, icons, components, app lock |
| `core/suite` | What the apps share beyond looks: suite backup, suite order broadcast, launcher names, language picker, crash notice |
| `core/contacts` | The address book, and the provider client that reads the **shared palette and black theme** from Seca Contacts |
| `core/link` | Seca Link (end-to-end messaging), Messages only |
| `apps/contacts`, `apps/phone`, `apps/messages` | The three apps |
| `apps/catalog` | A gallery of the shared components, never published |

Toolchain pinned in `gradle/libs.versions.toml`: AGP 9.4.0, Kotlin 2.4.20, Compose 1.12.0,
Material 3 1.5.0-alpha27 (the Expressive APIs), compileSdk 37, targetSdk 36, minSdk 31,
Gradle 9.7.1, JDK 17 bytecode. Lint runs with `warningsAsErrors`.

## 2. What makes the three apps one family

All of it lives in `core/design`; no app defines a colour, a shape or a type style.

- **`SecaTheme(identity, palette, black)`** wraps `MaterialExpressiveTheme` with
  `MotionScheme.expressive()`. Without a palette the colours follow the wallpaper
  (Material You); with one, each app takes the palette's base hue **shifted by a fixed step**
  (`IdentityHueStep = 34°`): Contacts +0, Phone +34, Messages +68. That shift is the only
  thing that tells the apps apart.
- **Shared neutrals**: every surface, container ladder, outline and error colour is the same
  in every palette and every app (`color/SecaPalettes.kt`), so the family reads as one system
  whatever accent was picked.
- **Pure black** (`color/BlackScheme.kt`): surfaces drop to black, four near-black steps keep
  cards readable as depth, accents and text keep their contrast. `LocalBlackTheme` lets bars
  paint black behind the system navigation bar.
- **Shapes** (`SecaShapes`): 6 / 10 / 16 / 20 / 32 dp, a little rounder than baseline.
  Expressive `MaterialShapes` (Cookie9Sided, Cookie4Sided…) for empty-state badges, the fast
  scroller bubble and avatars.
- **Type** (`SecaTypography`): the platform font (no font binary ships), heavier display and
  headline weights. Screens open with a `displaySmall` title.
- **Motion** (`SecaMotion`): `emphasized()` 500 ms, `standard()` 300 ms, `expressiveSpring()`.
  Screen changes are `AnimatedContent` with a quarter-width slide plus fade.
- **Components**: `SecaSearchField` (the pill at the top of every home), `SecaGroupItem`
  (grouped tonal rows: 24 dp outer corners, 6 dp inner, 2 dp gaps), `SecaSettingRow` /
  `SecaSwitchRow` (icon on a round tonal badge), `SecaSectionLabel` / `SecaHint`,
  `SecaDialog` (centred icon in a circle, filled confirm button that turns to the error
  colours when it destroys), `SecaBusyDialog`, `SecaChoiceBar` (selection bar: count, choose
  all, three inline actions then an overflow), `SecaChoicePill` (filters that morph to a
  rounded square when picked), `SecaEmptyState` (icon in a cookie shape), `SecaTopBar`,
  `SecaSuiteBar` (the bottom bar that links the apps), `SecaPaletteSection`,
  `SecaFastScroller`, `SecaActionButton`.
- **Icons** (`SecaIcons`): Material path data built into `ImageVector`s by hand, because
  `material-icons-extended` is abandoned. No icon library.
- **Launcher icons**: at the audit, one deep teal background `#1F6F74` for every app and the
  suite bar glyph in `#F7FAFA`. Since Seca's commit 4c950d9 (#131), each app has a drawing of
  its own: white background, the drawing in teal at 70 percent of the artist's 108-unit canvas,
  the gradient version shipped as a 432 px rendering (`drawable-nodpi/ic_launcher_gradient.png`)
  because Android vectors cannot do its filter, and the flat version as a vector that is also
  the monochrome layer. Seca Files follows it, from `docs/icon/seca-files-icon.svg`.
- **Starting window** coloured like the first frame (`seca_launch`), with no splash animation.

## 3. Navigation and interaction conventions

- One activity per app, edge to edge, `SecaCrashReport.install`, `switchWithoutAnimation()`
  between siblings, `SecaLockGate` for the optional app lock.
- **No Navigation Compose**: a back stack of a sealed `Screen` type held by the view model,
  shown through `AnimatedContent`, with `BackHandler` popping it. The catalog lists
  `navigation-compose`, but none of the apps uses it.
- Home = search pill (settings icon at its end) → content in grouped rows → extended FAB →
  `SecaSuiteBar` at the bottom when a sibling is installed.
- Settings = a master list of grouped entries opening sub-pages held as local state, each page
  titled in `displaySmall`.
- Lists show selection by long press; `SecaChoiceBar` replaces the top bar while rows are
  chosen.

## 4. Shared personalisation

The palette, the black theme, the avatar shape, colour-per-person and the calendar are kept by
**Seca Contacts** and exposed through `ProfilesProvider`
(`content://com.seca.contacts.profiles/settings`), guarded by the signature permission
`com.seca.permission.READ_PROFILES`. Phone and Messages read and write them through
`SharedProfilesClient` (in `core/contacts`) and cache the last answer in
`SharedProfilesCache` so the first frame is already in the right colours. Without Seca Contacts
(or with an app signed by another key) the client returns the defaults: wallpaper colours,
no black theme.

The order of the suite bar and the launcher names travel between apps by a broadcast guarded
by `com.seca.permission.BACKUP` (`SuiteOrderSync`), which iterates `SecaAppIdentity.entries`.

## 5. Privacy rules, as enforced

- Contacts and Phone declare **no `INTERNET` permission**; only Messages has it, for Seca Link.
- `verifyReleaseNoProprietaryDependencies` walks the resolved runtime graph of each release
  variant and fails on `com.google.android.gms`, `com.google.firebase`,
  `com.google.android.play`. It is wired into `check`.
- `dependenciesInfo` is excluded from APKs and bundles (no Google-signed dependency blob).
- `android:allowBackup="false"` and data-extraction rules that exclude everything: no cloud
  backup, no device-transfer copy.
- Crash reports are written to a local file and offered to the owner, never sent.
- Cross-app access only through signature permissions.

## 6. Tests and quality gates

- JUnit 4 + Robolectric (sdk 34/35 pinned for JDK 17) + Compose UI tests on the JVM. No
  instrumented tests in the repository.
- `ScreenshotsTest` per app: draws the main screens with sample data, light and dark, into the
  folder named by `SECA_SCREENSHOTS` (skipped otherwise).
- `SuitePermissionsTest` per app: every `com.seca.permission.*` requested is also declared.
- `ShippedLanguagesTest` (core/suite): **every module with strings has every one of them in
  every shipped language** (en, fr, es, pl, de, tr, zh, fa), no orphan keys, no bare
  apostrophes. A new module is found automatically.
- `SecaThemeTest`: distinct accent per identity and per palette, no Material baseline roles,
  black theme correctness.

## 7. Licences and marks

- Code: GPL-3.0-or-later (Messages: AGPL-3.0-or-later because of libsignal). Seca Files links
  nothing AGPL and is GPL-3.0-or-later like Contacts and Phone.
- `TRADEMARK.md`: the name "Seca", the app names, the launcher icons and the application IDs
  are reserved by the maintainer. **Seca Files is written here as a contribution to the
  Seca repository.** Publishing a build named "Seca Files" outside it needs the maintainer's
  agreement; a fork shipped elsewhere has to change the name, icon and application ID.
- Contributions are accepted under `CONTRIBUTING.md` (licence grant to the maintainer,
  `git commit -s`).

## 8. Decisions for Seca Files

| Question | Decision | Why |
|---|---|---|
| Separate repository or monorepo? | **Separate repository**, [arditore/Seca-Files](https://github.com/arditore/Seca-Files): `apps/files`, `core/files`, `rust/file_engine`, plus a copy of `core/model`, `core/design`, `core/suite` and `build-logic` | Files ships on its own schedule without touching the suite repository. The copies are compared with Seca on every sync, as [docs/shared-modules.md](../shared-modules.md) explains, so they do not drift |
| Identity | New `SecaAppIdentity.Files` (`com.seca.files`), hue step **−34°** | Sits next to Contacts on the other side of the family arc; +102° would land Dusk on mustard |
| Suite bar | **None in Files**, and Files is not added to the others' bar | The bar links the communication apps (Contacts, Phone, Messages); a file manager is not one of them |
| Theme preferences | Read and written through `SharedProfilesClient`, as Phone and Messages do; **local fallback** when Seca Contacts is absent | One setting for the whole suite, and Files still works on its own |
| Navigation | The suite's own pattern (sealed screens + back stack + `AnimatedContent`) | Same transitions, same back behaviour as the siblings |
| DI | Constructor injection from one `FilesContainer` owned by the `Application` | The suite uses no DI framework; Hilt would add an annotation processor for a handful of objects |
| Database | **Room** for favourites, search history and the operation journal | Transactions and migrations for data that must survive a restart; justified in the build file |
| Settings | **DataStore Preferences** for Files' own settings | Flow-based, atomic writes off the main thread |
| Trash | Per-volume folder following the **freedesktop.org Trash spec** (`.SecaTrash/files` + `info/*.trashinfo`) | Moving into the trash is a rename on the same volume (instant, any size); the folder *is* the truth, so the list can never disagree with the disk |
| Storage access | "All files access" (`MANAGE_EXTERNAL_STORAGE`) for the file system, the Storage Access Framework for places outside it | The only way a file manager can browse shared storage on Android 11+; SAF covers document providers |
| Native code | Rust `file_engine` for BLAKE3 hashing of duplicate candidates, over JNI, with a Kotlin fallback | A real hot loop over gigabytes; everything else stays in Kotlin |
| Network | **No `INTERNET` permission**, checked by a build task on the merged manifest | The system refuses connections, whatever the code does |
| Image/video loading | Platform `ThumbnailUtils`, `ImageDecoder`, `PdfRenderer`, `MediaPlayer` | No Coil, no ExoPlayer: everything needed is already in Android |

## 9. Android limits that shape the design

- `Android/data` and `Android/obb` are closed to every app since Android 11, all-files access
  included. They are shown as unavailable, never guessed at.
- Deleting from the trash removes the directory entry. It is **not** secure erasure: flash
  storage remaps blocks, and only the system's full-disk encryption keys make the old blocks
  unreadable. The app says so in the confirmation.
- Without all-files access, the app offers the Storage Access Framework: the user picks a
  folder, the app keeps a persistable grant to that folder only. Places reached through SAF
  have no trash (a document provider cannot be asked to rename across folders reliably), so
  deleting there is permanent and the dialog says it.
- Media scanning: after an operation the changed paths are handed to `MediaScannerConnection`
  so galleries see the change.
