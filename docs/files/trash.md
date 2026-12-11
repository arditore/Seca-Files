# The trash

Deleting in Seca Files puts things in a trash you can open, restore from and
empty, the way a computer does. Android has had a trash of its own since
Android 11, but only for the files MediaStore indexes, one by one, and not for
folders; a file manager needs one that takes anything.

## Where it is

One folder at the root of each volume, so a file never leaves the storage it
was on:

```text
/storage/emulated/0/.SecaTrash/
    .nomedia
    files/rapport.pdf            the item itself, as it was
    info/rapport.pdf.trashinfo   where it came from, and when
```

Putting something in the trash is a **rename** inside the same volume. It takes
the same time for one file as for a folder of ten thousand photos, and it never
fails for lack of space, which is exactly the moment people delete things. The
other side of that: the space is only freed once the trash is emptied, and the
settings say so.

`.nomedia` keeps galleries and music players from showing what is in the trash.

## The record

Each item has a record written as the
[freedesktop.org Trash specification](https://specifications.freedesktop.org/trash-spec/latest/)
writes them, so a computer reading a memory card understands it too:

```ini
[Trash Info]
Path=/storage/emulated/0/Download/r%C3%A9sum%C3%A9.pdf
DeletionDate=2026-12-11T09:41:07
X-Seca-DeletedAt=1797061267000
X-Seca-Size=48213
```

`Path` is percent-encoded and `DeletionDate` is local time, as the
specification asks. The two `X-Seca-` keys are additions the specification
allows: the exact moment, so "deleted 30 days ago" is not off by a time zone,
and the size, so a large folder is not measured again every time the trash
opens.

Two items with the same name never share a record: the second is kept as
`rapport (1).pdf`, and the record is claimed before the item moves.

## The folder is the truth

Nothing about the trash is kept anywhere else. The list is read from the disk
each time it is shown, so it cannot disagree with it:

- an item deleted from the trash by another app disappears from the list, and
  its record is tidied away;
- an item found in the trash without a record is still shown, with its origin
  unknown, and restored at the top of its volume;
- the trash survives the app being reinstalled or its data being cleared.

## Restoring

An item goes back to where it was. If its folder has gone since, the folder is
made again, and the message says so. If something else now has its name, you
choose: keep both (the restored one gets a number), replace (the other one goes
to the trash in turn, so nothing is lost), or leave it.

## Emptying

- **By hand**: one item, a selection, or everything, from the trash screen.
- **On its own**: items older than the number of days set in the settings (30
  by default) are deleted when the app opens, and when the setting changes.
  "Until I empty it" turns this off.

Deleting from the trash removes the item for good, and the record only once the
item is really gone: an item that could only partly be deleted stays in the
list with what is left of it.

## What cannot go to the trash

- **Files reached through Android's picker** (a cloud app, a USB drive lent to
  the app). A document provider cannot be asked to keep a trash, so deleting
  there is for good, and the confirmation says so first.
- **The root of a volume**, and what is already in the trash.
- **A volume the app cannot write to**, such as a card mounted read-only.

In each case the app asks before deleting for good; it never deletes outright
something it could not put in the trash without telling you.
