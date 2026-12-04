# Reaction Drawer

Reaction Drawer is a free, offline Android library for reaction images, GIFs, videos, and the links you save them from. The dark thumbnail browser keeps search, tag filters, and Inbox review within reach. Each item has its own description, tags, source history, and share history. Version 0.3 uses Kotlin, Jetpack Compose, and a local Room/SQLite database. The application ID is `app.reactiondrawer`.

## Install

Use Android 9 (API 28) or later. Open the signed **ReactionDrawer-0.3.0.apk** on your device. If Android prompts you, allow the app opening the APK to install it. You can also install it from a computer.

```sh
adb install -r ReactionDrawer-0.3.0.apk
```

For in-place updates, install a newer APK signed with the same key. Make a library backup before uninstalling or switching between development and release builds. Uninstalling clears the app's private library. English is the default resource language. Simplified Chinese follows the device language and can also be selected in Android 13 or later under per-app language settings.

## Use your drawer

1. **Import.** Choose **Import** and select local photos, videos, or files. You can also share attachments, a link, or text to Reaction Drawer from another app. The library keeps its own copy. A photo or video can be removed from the phone’s gallery after a successful import.
2. **Review.** Open **Inbox** from the navigation drawer, pick an item, and choose **Edit details**. Add a title, a multiline description, and tags such as `reaction:disbelief` or `character:fry`. Long-press a tile to tag or review several items together. **Mark reviewed** takes them out of the Inbox and keeps them in Library.
3. **Find.** Search titles, descriptions, source context, and tags. In **Search filters**, include or exclude a tag, choose the tag sources to search, or sort by date added, last shared, or times shared. **My tags** are editable. **Automatic tags** come from file and source metadata, such as `format:gif`, `kind:remix`, or `source:reddit.com`. Text and descriptions remain searchable in each mode.
4. **Remix.** Open a still image and select **Remix**. Drag the corners to crop, drag inside the frame to reposition it, or use an aspect preset. Rotate or add a caption and save. The saved remix opens automatically. **Versions** shows related media. Deleting an original keeps the rendered versions. Future edits of those versions start from their rendered images.
5. **Share.** Tap **Share** to open the Android share sheet with the original file or saved text. Tap **Convert & share** for a **Messaging** still copy up to 1,000,000 bytes and 1280 pixels on the longest edge, or choose a custom JPEG, PNG, or WebP. Messaging uses PNG for images with transparent pixels and JPEG for opaque images. Preview the encoded size before choosing an app. The selected messaging app and carrier may apply their own limits. Links and text notes can also be shared.

A duplicate import compares the SHA-256 of the entire file. Identical bytes share one original and accumulate distinct supplied sources. Visually similar crops, recompressions, and screenshots count as separate images. A shared Reddit link can include the post title or caption if the sender includes it. If the sender provides only a URL, it becomes a link item. Use **Attach media** later. No page scraping or remote lookup takes place.

Share history counts Android share-sheet target selections. It cannot report message delivery or whether you finished sending the draft. Canceling the chooser leaves the count unchanged. The library records the item and timestamp. Recipient names and conversations stay with the receiving app.

## Layout and organization

Open the hamburger menu for Library, Inbox, Collections, Duplicates, Backup and restore, or Settings. **Settings → Layout** offers Compact, Comfortable, and List, along with image fit, tile labels, startup view, and an optional Inbox tab. Pinch the gallery to resize tiles. A **View options** shortcut is available in the gallery menu. Thumbnails are cached privately on disk and regenerate as you browse.

Long-press a gallery item and use the selection bar to delete the selected items. Unselected remixes remain. The tile menu and details provide sharing, collection membership, and file information. For new imports, File info lists original filenames and lets you copy them and the SHA-256. Search with `filename:example` to match known filenames directly. A source picker may omit the filename.

Open the full-screen video viewer for play, pause, seek, mute, and loop. GIF and animated WebP have pause and restart controls. Animation playback follows Android’s decoder behavior when resumed.

## Collections and image text

- **Manual collections.** Create a collection from the Collections tab or choose **Add to collection** from an item or long-press selection. Open a manual collection’s menu and choose **Auto-include tag** to include items matching a tag or namespace alongside manual picks. Items can belong to multiple collections. Removing a membership or deleting a collection leaves the media in the library.
- **Smart collections.** Set a query, tag filters, image text, or sort, then choose **More options → Save search as collection**. For example, put `series:*` under **Include tags** and save it as **TV Shows**. Smart collections update as matching media and tags change. Additional filters inside a collection apply to that view.
- **Image text.** Text recognized in still images is searchable by default. Toggle **Image text** in Search filters. Under **More options → Image text**, you can see index progress and queue files already in your library. New imports are indexed automatically. Indexing runs while the app process is alive and resumes when you reopen it. The bundled engine targets English and common Latin-script captions.
- **Suggestions.** Available suggestions appear in an item's details. They reuse your existing tags based on words in image text or supplied source context. A blank description can be filled from recognized text or source text. Review, edit, or dismiss suggestions before adding them to your metadata.
- **Similar images.** Use **Duplicates** in the navigation drawer to scan indexed still images, or choose **Review similar images** on an item with a candidate. Reaction Drawer compares still-image fingerprints, approximate aspect ratios, and recognized captions. Review the pair, group it in a manual collection, or dismiss the match. Similarity can miss variants or flag unrelated images, especially when text recognition misses a caption.

A v0.3 APK signed with the same key updates v0.1 or v0.2 in place. Android migrates the database on first use. v0.3 restores earlier backup ZIPs. It writes version 3 ZIPs with filenames, collection rules, and remix relationships as well as the existing library data. Keep a backup made by the older version if you plan to reinstall that version. The image text and thumbnail caches can regenerate locally.

## Back up or move phones

Open **Navigation menu → Backup and restore → Save backup**, then choose a destination in the system file picker. On the other phone, install Reaction Drawer and choose **Restore backup**. Restoring replaces the contents of that library after confirmation. Back up the destination first if you want to keep its current contents.

The portable ZIP contains `library.json` and a `media/<sha256>` entry for each distinct stored file. It includes originals, remixes and recipes, editable metadata, source context, Inbox status, and share events. Store it somewhere you trust because its contents are unencrypted. Restore checks the archive and file hashes before committing the replacement. Allow extra free space for a temporary copy of the archive and its expanded media.

## Build and test

Install JDK 17 and Android SDK Platform 36 with Build Tools 36.0.0. Set `JAVA_HOME` and `ANDROID_HOME`, or point Android Studio at those installations. The repository includes the Gradle 9.1.0 wrapper. A first build needs network access for build tools and Maven dependencies.

```sh
sdkmanager 'platforms;android-36' 'build-tools;36.0.0' 'platform-tools'
./gradlew testDebugUnitTest lintDebug assembleDebug assembleDebugAndroidTest
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

Run Android instrumentation against a connected emulator or device with `./gradlew connectedDebugAndroidTest`. The device suite exercises imports, tagging, share tracking, image conversion, animation preservation, remix edits, duplicate handling, and backup recovery. Use a dedicated test device or emulator.

For a signed release, set the following variables in the build environment and run `./gradlew assembleRelease`.

| Variable | Value |
| --- | --- |
| `RD_KEYSTORE` | Absolute path to the private release keystore |
| `RD_KEY_ALIAS` | Signing key alias |
| `RD_STORE_PASSWORD` | Keystore password |
| `RD_KEY_PASSWORD` | Key password |

Find the signed APK in `app/build/outputs/apk/release/app-release.apk`. Keep the signing key and passwords in private storage. Builds without signing configuration produce an unsigned release. The GitHub Actions workflow builds a development APK on pushes and pull requests and runs tests on an emulator. For signed builds on tags or manual runs, set the three alias/password secrets above and `RD_KEYSTORE_BASE64` containing the encoded keystore.

## Scope and privacy

Reaction Drawer requests no Internet or broad photo-library permission. Imports use Android URI grants. Exports hand the receiving app read access to a temporary copy. Android cloud backup is disabled. All core functions work in airplane mode. The app contains no accounts, ads, subscriptions, analytics, or hosted services.

Image and video support follows the codecs on the device. Animated GIF/WebP and video share as originals. The still-image editor bounds working resolution to 4 megapixels and 2560 pixels on the longest edge. The messaging preset creates a separate file and preserves the library original. GIF/MP4 conversion, folder watching, library transfer, metadata sidecars, and online features are deferred. The local text recognition engine uses the bundled Tesseract English model. [OCR credits](app/src/main/assets/tessdata/NOTICE)

This is an independently implemented Android app inspired by Hydrus Network and the OhMyMeme project. It uses its own database and backup format. Existing Hydrus or OhMyMeme backups need a future importer. The original OhMyMeme Android authors include TNTXZ, Adsicmes, RhoPaper, FrZ, and other contributors. Reaction Drawer source is licensed under GPL-3.0. [License](LICENSE) · [OhMyMeme](https://github.com/OhMyMeme/OhMyMeme-Android) · [Hydrus Network](https://github.com/hydrusnetwork/hydrus)
