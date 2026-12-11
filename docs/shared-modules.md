# The modules shared with Seca

Seca Files lives in its own repository, but it is one of the Seca apps: it uses
the suite's design system and its common settings code without changing them.
Those modules are **copies** of the ones in
[arditore/Seca](https://github.com/arditore/Seca), not a library both
repositories download. A copy can drift, so this page says which directories
are copies, how they differ today, and how to bring them back in step.

## Which directories are copies

| Directory | What it is | Owned by |
|---|---|---|
| `core/model` | Plain data shared by the apps: contacts, calendars, backup encryption | Seca |
| `core/design` | The design system: theme, palettes, components, icons, app identities | Seca |
| `core/suite` | Settings sections and helpers every Seca app shows: language, suite order, backups, crash notice | Seca |
| `build-logic` | The Gradle convention plugins | Seca, plus what Files adds |
| `gradle/wrapper` | The Gradle version | Seca |

Everything else belongs to this repository: `apps/files`, `core/files`,
`rust/file_engine`, `gradle/libs.versions.toml` (trimmed to what Files uses)
and `settings.gradle.kts`.

## How they differ from Seca today

These are the changes a sync must keep, and the ones worth sending to Seca so
that the copies become identical again.

**`core/design`**

- `SecaAppIdentity.Files`, its hue step in `SecaPalettes.kt` (one step back
  round the wheel, the hue kept within 0 to 360), its folder icon in
  `SecaIcons.kt` and its name in the strings of every language: the fourth app
  of the family.
- `SecaSwipeAway.kt`: the deprecated `confirmValueChange` of
  `rememberSwipeToDismissBoxState` is kept, with a local `@Suppress` and the
  reason, because it is what stops a thrown swipe from deleting (Seca #92) and
  Material 3 offers no replacement yet.
- Tests: `createComposeRule` from `androidx.compose.ui.test.junit4.v2`, and no
  needless `!!` in `SecaThemeTest`, so they compile without warnings.
- `values-it/strings.xml`: the `many` form Italian plurals need.

**`core/suite`**

- `AndroidManifest.xml`: `<queries>` lists `com.seca.files`, so the suite bar
  can find it.
- `values/strings.xml`: `auto_keep_count` is marked as not needing a plural (it
  is only ever 3, 7, 14 or 30).
- `AutoBackupSection.kt`: the number of copies kept is held in a
  `mutableIntStateOf`, as lint suggests.

**`build-logic`**

- `seca.android.offline`: fails the build when a merged manifest asks for the
  network (`VerifyNoNetworkPermission`).
- `seca.ksp`: KSP for Room.
- `CargoAndroidBuild`: builds `rust/file_engine` with the NDK, for each ABI.
- Lint treats warnings as errors in the libraries too, and leaves out the
  "newer version available" checks, as the apps already did.

The suite side of the integration (the other three apps opening Seca Files
from their bar) is a change to Seca itself, not to this repository. It lives on
the local branch `feat/seca-files` until it is proposed there.

## Syncing

The Seca repository is set up as a second remote:

```sh
git remote add seca https://github.com/arditore/Seca.git   # once
git fetch seca
```

See what changed upstream since the last sync, module by module:

```sh
git diff HEAD seca/main -- core/design core/suite core/model build-logic
```

The output shows the local changes listed above as well; anything else is new
in Seca. Bring a module over, then put the local changes back:

```sh
git checkout seca/main -- core/design
git diff --cached core/design      # check what came in
```

Then, before committing:

1. Put back the changes listed in the previous section that Seca does not
   have yet.
2. Run the build and every test, which also checks that no string is missing
   in any language:
   ```sh
   ./gradlew :apps:files:assembleDebug testDebugUnitTest lintDebug
   ```
3. Update the list above if a change has been taken into Seca, or a new one
   was needed.

Commit the sync on its own, naming the Seca commit it brings in, for example
`Sync core/design with Seca 1a2b3c4`.

## Why copies

The alternative was to build Seca Files inside the Seca repository. It would
have shared these modules for free, but tied every Files release to the suite's
and every suite release to Files. A copy costs a sync now and then, which this
page keeps short.
