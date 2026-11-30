# Org Cards

A card-style note-taking app for Android (minSdk **25** / Android 7.1) where every note is
written in **Org mode**, like in Emacs.

## Features

- **Card grid** (staggered, or one column) with ten card colours, pinned section, search,
  and a coloured "spine" plus a checklist progress bar on each card.
- **Org editor** with live syntax highlighting (headlines, TODO/DONE, priorities, tags,
  checkboxes, `*bold*` `/italic/` `_underline_` `=verbatim=` `~code~` `+strike+`, links,
  timestamps, `#+BEGIN_SRC` blocks, drawers, tables).
- **Org toolbar**: headline / new sibling, promote «, demote », cycle TODO, toggle checkbox,
  list item, `[/]` progress cookies (kept up to date automatically), emphasis, link, date
  stamps, `SCHEDULED:` / `DEADLINE:`, source block.
- Lists and checklists continue when you press Enter; pressing Enter on an empty item ends the list.
- **Reading view**: markup hidden, tap a checkbox to tick it, tap TODO to cycle it, tap a
  headline to fold/unfold its subtree, tap links to open them.
- Hardware keyboard chords: `C-c C-t` (cycle TODO), `C-c C-c` (toggle checkbox),
  `M-←` / `M-→` (promote/demote), `M-RET` (new headline/item).
- Drawer: Notes, Open tasks (notes with TODOs or unticked boxes), tags (from `#+FILETAGS`
  and headline tags), Archive, Trash, **Import .org file**.
- Share a note, save it as an `.org` file, or "Share to" Org Cards from other apps.
- Light and dark themes.

## Storage

Each note is a plain `.org` file in the app's private storage (`files/notes/<id>.org`).
App metadata is stored as ordinary in-buffer keywords, so the file opens cleanly in Emacs:

```org
#+TITLE: Groceries
#+FILETAGS: :home:
#+CREATED: [2026-11-30 Mon 12:50]
#+CARD_COLOR: sage
#+PINNED: t

* Shopping [1/2]
- [X] bread
- [ ] milk
```

## Build

You need the Android SDK (platform 37) and JDK 17+ (the one bundled with Android Studio is fine).

```bash
export JAVA_HOME=~/.local/share/JetBrains/Toolbox/apps/android-studio/jbr   # or another JDK
echo "sdk.dir=$HOME/Android/Sdk" > local.properties
./gradlew testDebugUnitTest assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

Or open the folder in Android Studio.
