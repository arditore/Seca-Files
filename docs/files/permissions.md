# Permissions, and what Android does not allow

Seca Files asks for as little as a file manager can work with, and each
permission is listed, with its reason, in the app's settings under Privacy.

## All files access

`MANAGE_EXTERNAL_STORAGE`, which Android shows as "All files access".

Since Android 11, an app sees only its own files and the media it is shown,
unless it holds this permission. A file manager cannot list a folder of PDFs,
copy a folder to a memory card or keep a trash without it. It is granted in the
phone's settings, not in a dialog, and can be taken back there at any time.

The app asks once, on its home screen, and explains why before sending you to
the settings. If you say no, it still works with what you lend it:

- **Folders through Android’s picker.** "Add a place" opens the system picker;
  the app keeps access to that folder only, and to nothing above or beside it.
  Cloud apps and network shares that offer a document provider appear there
  too.
- **No trash for those folders.** A document provider cannot be asked to move a
  file into a hidden folder of its own, so deleting there is for good, and the
  confirmation says so before anything happens.

## Install apps

`REQUEST_INSTALL_PACKAGES`. Used only when you open an APK and tap Install: the
app hands the file to Android's installer, which asks you to allow Seca Files
the first time, and then shows its own confirmation. Nothing is ever installed
in the background, and the app never fetches an APK itself: it has no network.

## Fingerprint or face

`USE_BIOMETRIC`. Used only when you turn on the app lock in the settings, to ask
for your fingerprint, face or phone code when the app opens.

## Seca colors

`com.seca.permission.READ_PROFILES`, a signature permission. Seca Contacts
keeps the palette and the black theme the Seca apps share, and only apps signed
with the same key can read it. Seca Files declares the permission too, because
Android only grants a permission that was defined when the app asking for it
was installed, and the Seca apps can be installed in any order.

## Between Seca apps

`com.seca.permission.BACKUP`, a signature permission declared by every Seca app.
Seca Files uses it for one thing: the "Plain names" and "Simple icons"
switches in the settings, which the Seca apps tell each other so that all their
launcher icons change together. Only apps signed with the same key can send or hear that message. Android does not show
signature permissions, because no other app can hold them.

## What it does not ask for

- **`INTERNET`.** Never. The build fails if any library adds it.
- **Notifications, location, contacts, camera, microphone, phone.** None of
  them have anything to do with files.
- **`READ_MEDIA_*`.** All files access already covers the media, and asking for
  both would only add a second dialog.

## What no permission allows

- **`Android/data` and `Android/obb`** hold other apps' private files. Since
  Android 11 they are closed to every app, all files access included. The index
  leaves them out, so search, categories and the storage chart do not count
  them.
- **Other apps' internal storage** (`/data/data`) is out of reach without root.
  This is why the storage chart has a slice called "System and apps": the part
  of the used space that Seca Files can measure but not see into. The phone's
  storage settings can break it down; the button under the chart opens them.
- **Secure erase.** Deleting frees the space but does not overwrite it, and on
  flash storage the controller decides where data really lives. Only the
  phone's encryption makes deleted data unreadable, which is why the settings
  say so instead of offering a "shred" button that could not keep its word.
- **Files of other users or work profiles** belong to them.
