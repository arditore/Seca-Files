# Contributing to Seca Files

Pull requests are welcome. If you have found something wrong or built
something you think belongs here, send it.

## Before you spend an evening on it

For anything larger than a fix, **open an issue first** and say what you
have in mind. Not for permission: to find out whether it collides with
something already half-built, and whether the shape is one that fits. It is
a short conversation that saves a lot of wasted work.

A change to `core/design`, `core/suite`, `core/model` or `build-logic`
belongs in [Seca](https://github.com/arditore/Seca) first: those directories
are copies of the suite's own, as [docs/shared-modules.md](docs/shared-modules.md)
explains, and a change made only here would drift.

## What the code has to do

Run these before sending; they are the same gates a release goes through,
and `warningsAsErrors` is on, so a warning is a failure:

```sh
./gradlew testDebugUnitTest
./gradlew check
cd rust/file_engine && cargo test && cargo clippy --all-targets
```

Beyond that:

- **Every language, or none.** A string added to `values/strings.xml` has to
  exist in `values-fr`, `values-es`, `values-pl`, `values-de`, `values-tr`,
  `values-zh` and `values-fa`. A test fails otherwise. If you cannot write a
  translation, say so in the pull request and it will be handled; do not
  leave the key out.
- **Nothing is reported done that is not.** An operation on files checks the
  disk afterwards, and a failure names the file it happened to. A screen never
  shows a success for something that did not happen.
- **Comments say why, not what.** The code says what it does. A comment
  earns its place by recording what is not visible: the bug that made this
  necessary, the option that was rejected, the platform behaviour being
  worked around.
- **No new dependency without a reason in the pull request**, and nothing
  from Google Play services: a build check fails on it.
- **No network.** The app has no `INTERNET` permission and a build check
  fails if one appears. A feature that needs the network does not belong in
  this app.
- **No analytics, no telemetry, no crash reporting that leaves the phone.**
  This is not negotiable and it is the whole point of the project.

## The part about ownership

By sending a contribution you agree that:

1. It is yours to give: you wrote it, or you have the right to contribute
   it, and it does not carry anybody else's code under terms that conflict
   with the licence in `NOTICE`.
2. You grant **arditore** a perpetual, worldwide, irrevocable, royalty-free
   licence to use your contribution, to distribute it, and **to license it
   under other terms**, including future versions of the GPL.
3. You keep your own copyright and may do whatever you like with your own
   work elsewhere. You are not signing it away; you are making sure one
   person can keep answering for the whole.

Point 2 is the one that needs explaining, because it is unusual to ask and
easy to read as a grab. It exists so that the project has a single person
able to act: to change licence if a dependency forces it, and, the reason it
was written, **to enforce the licence against a company that takes this code,
closes it and ships it with data collection in it**. A project whose
copyright is spread across a dozen people cannot do that quickly, or
sometimes at all.

Sign your commits off to say you agree:

```sh
git commit -s
```

which adds `Signed-off-by:` with your name and e-mail.

## Style

Written English in code, comments, commit messages and documentation.
Interface text in English, French, Spanish, Polish, German, Turkish, Simplified
Chinese and Persian.

Commit messages say what changed and why, in sentences. A one-line
`fix: bug` is not it.

## What will be turned down

- Anything that sends data off the phone, or needs the network at all
- A dependency on Google Play services or any proprietary library
- A feature that only works on one manufacturer's phone, unless it degrades
  cleanly everywhere else
- Deleting without a way back where a way back was possible: what can go to
  the trash goes to the trash
- Code with no comments where the reasoning is not obvious from reading it
