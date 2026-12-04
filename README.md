# Retort

Retort is a free, offline Android library for reaction images, GIFs, videos, and links. Organize media with tags, descriptions, and saved searches, then find and share it from one library.

[Download the latest signed APK](https://github.com/ytypo123/retort/releases/latest) · [Report a bug or request a feature](https://github.com/ytypo123/retort/issues)

## Install

Use Android 9 (API 28) or later. Under **Assets** on the release page, choose the smaller `arm64-v8a` APK for a phone that supports 64-bit ARM apps, or choose the `universal` APK if you are unsure. Open the downloaded APK on your device. If Android prompts you, allow the app opening the APK to install it.

```sh
adb install -r Retort-0.5.6-universal.apk
```

Install either compatible signed APK over v0.5.5 to keep your library. To move to another phone or switch between development and release builds, [save a backup and restore it](#back-up-or-move-phones). Uninstalling clears the app’s private library. English is the default. Simplified Chinese follows the device language and can also be selected in Android 13 or later under per-app language settings.

To follow GitHub releases from your phone, add `https://github.com/ytypo123/retort` in [Obtainium](https://github.com/ImranR98/Obtainium). Use the APK filter to match `arm64-v8a` or `universal`, depending on which APK you want to install.

## Get started

1. Tap **Import** in the library or share a photo, GIF, or video to Retort from another app.
2. Open an item, choose **Edit details**, and add a tag such as `reaction:surprise`.
3. Search for the tag in **Library**, or use **Search filters** to include it.

To try the optional sample pack, open **Navigation menu → Library views → Example**. Tap **Download sample library** to open the [sample ZIP](https://github.com/ytypo123/retort/releases/download/test-library-v1/Retort-Test-Library-20.zip) in your browser. Return to Retort, choose **Import a downloaded copy**, and select the ZIP. The import review lets you decide whether to add the sample media to your library.

## Use your drawer

1. **Import.** Choose **Import** and select local photos, videos, or files. Choose **Import → Import folder** to preview and import the media in an Android document folder, with an option to include subfolders. You can also share attachments, a link, or text to Retort from another app. The library keeps its own copy. A photo or video can be removed from the phone’s gallery after a successful import.
2. **Review.** Open **Inbox** from the navigation drawer, pick an item, and choose **Edit details**. Add a title, a multiline description, and tags such as `reaction:disbelief` or `character:fry`. Long-press a tile to tag or review several items together. **Mark reviewed** takes them out of the Inbox and keeps them in Library.
3. **Find.** Search titles, descriptions, source context, and tags. In **Search filters**, include or exclude a tag, choose the tag sources to search, or sort by date added, last shared, or times shared. **My tags** are editable. **Automatic tags** come from file and source metadata, such as `format:gif`, `kind:remix`, or `source:reddit.com`. Text and descriptions remain searchable in each mode.
4. **Remix.** Open a still image and select **Remix**. Drag the corners to crop, drag inside the frame to reposition it, or use an aspect preset. **Adjust crop edges** gives you labeled sliders for precise changes. Rotate or add a caption and save. The saved remix opens automatically. **Versions** shows related media. Deleting an original keeps the rendered versions. Future edits of those versions start from their rendered images.
5. **Share.** Tap **Share** to open the Android share sheet with the original file or saved text. Tap **Convert & share** for a **Messaging** still copy up to 1,000,000 bytes and 1280 pixels on the longest edge, or choose a custom JPEG, PNG, or WebP. Messaging uses PNG for images with transparent pixels and JPEG for opaque images. Preview the encoded size before choosing an app. The selected messaging app and carrier may apply their own limits. Links and text notes can also be shared.

A duplicate import compares the SHA-256 of the entire file. Identical bytes share one original and accumulate distinct supplied sources. Visually similar crops, recompressions, and screenshots count as separate images. A shared Reddit link can include the post title or caption if the sender includes it. If the sender provides only a URL, it becomes a link item. Use **Attach media** later. No page scraping or remote lookup takes place.

Share history counts Android share-sheet target selections. It cannot report message delivery or whether you finished sending the draft. Canceling the chooser leaves the count unchanged. The library records the item and timestamp. Recipient names and conversations stay with the receiving app.

## Layout and organization

Open the hamburger menu for Library, Inbox, Collections, Duplicates, Backup and restore, or Settings. **Settings → Layout** offers Compact, Comfortable, and List, along with image fit, tile labels, startup view, and an optional Inbox tab. Pinch the gallery to resize tiles. A **View options** shortcut is available in the gallery menu. Thumbnails are cached privately on disk and regenerate as you browse.

Long-press a gallery item and choose **More options → Delete selected items** from the selection bar. Unselected remixes remain. The tile menu and details provide sharing, collection membership, and file information. For new imports, File info lists original filenames and lets you copy them and the SHA-256. Search with `filename:example` to match known filenames directly. Search with `sha256:` followed by the full file hash, or paste the hash into **Duplicates → Find by SHA-256**. A source picker may omit the filename.

Open the full-screen video viewer for play, pause, seek, mute, and loop. GIF and animated WebP have pause and restart controls. Playback controls sit below the media and wrap when the text is large. Animation playback follows Android’s decoder behavior when resumed.

Open **Navigation menu → Library views** to switch between **All media**, **Example**, and your saved searches. Use **Back to All media** to return from a view. **Example** shows items tagged `library:retort-test`, including your own items if you apply the tag. To create a view such as Normie or Weeb, set your filters in **All media** and use **More options → Save search as collection**. Searches and extra filters stay inside the selected view. An item can match multiple views while occupying one place in the library.

## Collections and image text

- **Manual collections.** Create a collection from the Collections tab or choose **Add to collection** from an item or long-press selection. Open a manual collection’s menu and choose **Auto-include tag** to include items matching a tag or namespace alongside manual picks. Items can belong to multiple collections. Removing a membership or deleting a collection leaves the media in the library.
- **Smart collections.** Set a query, tag filters, image text, or sort, then choose **More options → Save search as collection**. For example, put `series:*` under **Include tags** and save it as **TV Shows**. Smart collections update as matching media and tags change. Additional filters inside a collection apply to that view.
- **Image text.** Text recognized in still images is searchable by default. Toggle **Image text** in Search filters. Under **More options → Image text**, you can see index progress and queue files already in your library. New imports are indexed automatically. Indexing runs while the app process is alive and resumes when you reopen it. The bundled engine targets English and common Latin-script captions.
- **Suggestions.** Available suggestions appear in an item's details. They reuse your existing tags based on words in image text or supplied source context. A blank description can be filled from recognized text or source text. Review, edit, or dismiss suggestions before adding them to your metadata.
- **Similar images.** Use **Duplicates** in the navigation drawer to scan indexed still images, or choose **Review similar images** on an item with a candidate. Retort compares still-image fingerprints, approximate aspect ratios, and recognized captions. Review the pair, group it in a manual collection, or dismiss the match. Similarity can miss variants or flag unrelated images, especially when text recognition misses a caption.

## Animation conversion

Open a GIF or MP4 and choose **Convert & share**. Set the start time, clip length, output size, and frame rate. **Prepare clip** creates a copy and reports its size. **Choose app** opens the Android share sheet. Clips can cover up to 10 seconds at 5, 10, or 15 frames per second, with a longest edge up to 640 pixels. GIF to MP4 uses H.264 and fills transparent pixels and any alignment padding with white. MP4 to GIF drops audio. Encoder availability and the destination app’s file limits vary by device.

## Transfer selected media

Open a media item and choose **Export library items**, or long-press gallery tiles and use the share icon on the selection bar. The portable ZIP contains media and a versioned `transfer.json` manifest. For a single PNG or MP4, you can also embed the selected metadata in a copy. By default, the export includes manual tags. You can opt in to titles and descriptions, source links and text, or original filenames. Existing EXIF and other metadata embedded by the source file may remain. A messaging app may rewrite a PNG and remove its embedded metadata.

Open an item's details and tap **Share tagged PNG** or **Share tagged MP4**. Retort embeds manual tags and opens the Android share sheet. Use **Export library items** if you want to include other fields or save a copy. If the receiving app offers file or document attachments, use that option to preserve the original file and tags.

Tagged MP4 adds a Retort metadata box to a playable copy without re-encoding any tracks. Retort removes that box on explicit transfer import so it can match the exact original file hash. Tagged MP4 supports MP4 containers up to 512 MiB with explicit top-level box lengths. Use the ZIP for other video formats or MP4 files that cannot accept an appended box.

Choose **Save copy** or **Share** in the full export flow, then open **Import → Import transfer or tagged media** on the receiving device. A ZIP can also arrive through the Android share sheet. Review the metadata to import and confirm. Files with matching SHA-256 receive the selected tags and optional metadata. The merge preserves existing titles and descriptions, filling in blanks. A transferred remix is imported as an independent media item. Transfers omit relationships, collections, automatic tags, and share history. Use library backup for a complete copy.

A ZIP can contain up to 200 items and 512 MiB of media. The format also caps metadata field lengths and the manifest size. Folder scans include media made visible by the Android document provider and stop at 10,000 files or 3,000 folders. Folder import runs on demand.

## Back up or move phones

Open **Navigation menu → Backup and restore → Save backup**, then choose a destination in the system file picker. On the other phone, install Retort and choose **Restore backup**. Restoring replaces the contents of that library after confirmation. Back up the destination first if you want to keep its current contents.

A full backup contains `library.json` and a `media/<sha256>` entry for each distinct stored file. Version 0.5.6 uses the same library database and backup format as v0.5.5. Backups include originals, remixes and recipes, editable metadata, source context, Inbox status, and share events. Store your backup somewhere you trust because its contents are unencrypted. Restore checks the archive and file hashes before replacing the library. Allow extra free space for a temporary copy of the archive and its expanded media.

## Build and test

Install JDK 17 and Android SDK Platform 36 with Build Tools 36.0.0. Set `JAVA_HOME` and `ANDROID_HOME`, or point Android Studio at those installations. The repository includes the Gradle 9.1.0 wrapper. A first build needs network access for build tools and Maven dependencies.

```sh
sdkmanager 'platforms;android-36' 'build-tools;36.0.0' 'platform-tools'
./gradlew testDebugUnitTest lintDebug assembleDebug
```

For a quick edit-and-run cycle, connect a dedicated emulator or a phone with USB or wireless debugging and run `./gradlew installDebug`. It builds and installs the debug APK in one step. Use a device that already runs a build signed with the same debug key or has no Retort installation. The public signed release has the same app ID and requires the release key for in-place updates.

Run Android instrumentation against a connected emulator or device with `./gradlew connectedDebugAndroidTest`. The device suite exercises imports, tagging, share tracking, image and animation conversion, metadata transfers, duplicate handling, remix edits, database upgrades, and backup recovery. Use a dedicated test device or emulator.

For a signed release, set the following variables in the build environment and run `./gradlew assembleRelease`.

| Variable | Value |
| --- | --- |
| `RD_KEYSTORE` | Absolute path to the private release keystore |
| `RD_KEY_ALIAS` | Signing key alias |
| `RD_STORE_PASSWORD` | Keystore password |
| `RD_KEY_PASSWORD` | Key password |

Find the signed APK in `app/build/outputs/apk/release/app-release.apk`. To produce both the ARM64 and universal APKs, run `./gradlew assembleRelease -PretortReleaseApks=true`. The two files are named `app-arm64-v8a-release.apk` and `app-universal-release.apk` in the same folder. Keep the signing key and passwords in private storage. Builds without signing configuration produce unsigned releases.

GitHub Actions runs unit tests and lint and publishes a debug APK on branch pushes. Pull requests, tags, and manual runs also run the full Android device suite. New commits cancel older runs for the same branch or pull request. For signed builds on tags or manual runs, set the three alias/password secrets above and `RD_KEYSTORE_BASE64` containing the encoded keystore.

## Scope and privacy

Retort requests no Internet or broad photo-library permission. Imports use Android URI grants. Exports hand the receiving app read access to a temporary copy. Android cloud backup is disabled. All core functions work in airplane mode. The app contains no accounts, ads, subscriptions, analytics, or hosted services.

Image and video support follows the codecs on the device. Animated GIF/WebP and video share as originals. The still-image editor bounds working resolution to 4 megapixels and 2560 pixels on the longest edge. The messaging preset creates a separate file and preserves the library original. Background folder watching, a starter library, direct peer-to-peer transfer, custom AI endpoints, and online link retrieval are outside this release. The local text recognition engine uses the bundled Tesseract English model. [OCR credits](app/src/main/assets/tessdata/NOTICE). GIF export uses [Square GIF Encoder](https://github.com/square/gifencoder), licensed under Apache 2.0.

Retort is an independently implemented Android app inspired by Hydrus Network. It uses its own database and backup format. Importing Hydrus backups would require a future importer. Retort is licensed under GPL-3.0. Read the license offline under **Settings → About**. [License](LICENSE) · [Hydrus Network](https://github.com/hydrusnetwork/hydrus)
