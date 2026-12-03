# Reaction Drawer

Reaction Drawer is a free, offline Android library for reaction images, GIFs, videos, and the links you save them from. The dark thumbnail browser keeps search, tag filters, and Inbox review within reach. Each item has its own description, tags, source history, and share history. Version 0.1 uses Kotlin, Jetpack Compose, and a local Room/SQLite database. The application ID is `app.reactiondrawer`.

## Install

Use Android 9 (API 28) or later. Open the signed **ReactionDrawer-0.1.0.apk** on your device. If Android prompts you, allow the app opening the APK to install it. You can also install it from a computer.

```sh
adb install -r ReactionDrawer-0.1.0.apk
```

For in-place updates, install a newer APK signed with the same key. Make a library backup before uninstalling or switching between development and release builds. Uninstalling clears the app's private library. English is the default resource language. Simplified Chinese follows the device language and can also be selected in Android 13 or later under per-app language settings.

## Use your drawer

1. **Import.** Choose **Import** and select local photos, videos, or files. You can also share attachments, a link, or text to Reaction Drawer from another app. The library keeps its own copy. A photo or video can be removed from the phone’s gallery after a successful import.
2. **Review.** Open **Inbox**, pick an item, and choose **Edit details**. Add a title, a multiline description, and tags such as `reaction:disbelief` or `character:fry`. Long-press a tile to tag or review several items together. **Mark reviewed** takes them out of the Inbox and keeps them in Library.
3. **Find.** Search titles, descriptions, source context, and tags. In **Search filters**, include or exclude a tag, choose the tag sources to search, or sort by date added, last shared, or times shared. **My tags** are editable. **Automatic tags** come from file and source metadata, such as `format:gif`, `kind:remix`, or `source:reddit.com`. Text and descriptions remain searchable in each mode.
4. **Remix.** Open a still image and select **Remix**. Crop, rotate, or add a caption, then save. The remix gets its own library entry, links to the original, and keeps the edit recipe. Reopening the remix lets you revise the recipe against the original.
5. **Share.** Choose **Original** to send the stored bytes, **Messaging** for a still copy up to 1,000,000 bytes and 1280 pixels on the longest edge, or **Choose format** for a custom JPEG, PNG, or WebP. Messaging uses PNG for images with transparent pixels and JPEG for opaque images. Preview the encoded size before choosing an app. The selected messaging app and carrier may apply their own limits. Links and text notes can also be shared.

A duplicate import compares the SHA-256 of the entire file. Identical bytes share one original and accumulate distinct supplied sources. Visually similar crops, recompressions, and screenshots count as separate images. A shared Reddit link can include the post title or caption if the sender includes it. If the sender provides only a URL, it becomes a link item. Use **Attach media** later. No page scraping or remote lookup takes place.

Share history counts Android share-sheet target selections. It cannot report message delivery or whether you finished sending the draft. Canceling the chooser leaves the count unchanged. The library records the item and timestamp. Recipient names and conversations stay with the receiving app.

## Back up or move phones

Open **More options → Backup and restore → Save backup**, then choose a destination in the system file picker. On the other phone, install Reaction Drawer and choose **Restore backup**. Restoring replaces the contents of that library after confirmation. Back up the destination first if you want to keep its current contents.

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

Image and video support follows the codecs on the device. Animated GIF/WebP and video share as originals. The still-image editor bounds working resolution to 4 megapixels and 2560 pixels on the longest edge. The messaging preset creates a separate file and preserves the library original. AI tagging, generated descriptions, bring-your-own-key providers, remote upload/download, and visual near-duplicate matching are outside 0.1.

This is an independently implemented Android app inspired by Hydrus Network and the OhMyMeme project. It uses its own database and backup format. Existing Hydrus or OhMyMeme backups need a future importer. The original OhMyMeme Android authors include TNTXZ, Adsicmes, RhoPaper, FrZ, and other contributors. Reaction Drawer source is licensed under GPL-3.0. [License](LICENSE) · [OhMyMeme](https://github.com/OhMyMeme/OhMyMeme-Android) · [Hydrus Network](https://github.com/hydrusnetwork/hydrus)
