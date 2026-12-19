# Niblet


<!-- payhip-funnel -->
> **▶ Get Niblet ready to use:** [Buy on Payhip — instant download](https://payhip.com/b/qiIuU?utm_source=github&utm_medium=readme&utm_campaign=Niblet) · Support: amexsimoes@gmail.com
> Prefer building from source? This repo has you covered — see the install/build docs below.
<!-- /payhip-funnel -->

*Every panel, every page, everywhere.*

Niblet is a local-first Android reader for comics, manga, PDFs and EPUBs. It is designed around files and user-configured sources: no account is required, and the project declares no telemetry SDK.

- **Package:** `com.niblet.app`
- **Current project version:** `0.3.0` (versionCode `1`)
- **Minimum Android:** API 24 (Android 7.0)
- **Compile / target SDK:** 35
- **Language:** Kotlin
- **License:** GPL-3.0

> This repository is under active development. The feature list below describes code currently present in this source snapshot; it is not a claim that every feature has passed device-level acceptance testing.

## Current implementation

### Formats and readers

- **CBZ / ZIP:** image entries from ZIP archives.
- **CBR / RAR:** Junrar-based reader, with a ZIP fallback for mislabeled archives.
- **CB7 / 7z:** Apache Commons Compress SevenZ reader with a bounded, persistent decompressed-page cache for efficient solid-archive navigation.
- **CBT / TAR:** indexed uncompressed TAR reader; page payloads are fetched by recorded file offset rather than rescanning from the beginning for every page.
- **PDF:** Android `PdfRenderer` with bounded render dimensions.
- **EPUB:** OPF manifest/spine-aware image pages and a separate reflowable text reader. Text EPUB assets are extracted into a path-checked private cache so relative images, stylesheets and fonts can resolve.
- **Image folders:** local SAF folders with image-page reading and a bounded private cache.

### Sources

- Local folders through Android's Storage Access Framework (SAF).
- SMB through SMBJ.
- SFTP through JSch.
- WebDAV through OkHttp.
- OPDS catalog source with pagination, acquisition links, catalog search-link support and relative URL resolution. OPDS can now be added from the network-source screen.

Network source configuration is stored locally. Credentials and sync secrets use AndroidX EncryptedSharedPreferences backed by Android Keystore. If encrypted storage cannot initialize or persist, the app fails closed and reports that credentials were not saved; it never writes new secrets to plaintext preferences. A one-time migration copies values left by the older plaintext fallback into encrypted storage and clears the old file only after the encrypted write succeeds.

### Launcher identity

- Adaptive launcher artwork with a midnight-blue field and a stylized comic page.
- Android themed monochrome launcher icon.
- Legacy launcher icon fallback for older Android versions.

### Library and reading features

- Two-column series grid and title search.
- Continue-reading strip based on last-read records.
- Separate local and network series/detail/reader flows.
- LTR, RTL and vertical webtoon reading modes. Webtoon mode retains a bounded page window and can reload earlier pages while scrolling backwards.
- Single-page tap navigation and landscape double-page spread support.
- Pinch zoom, drag/pan and double-tap zoom.
- PAGE, WIDTH and HEIGHT fit modes.
- Per-series reading direction preference.
- Page progress persistence and last-read timestamps. Progress records include per-chapter update timestamps for sync conflict decisions.
- Bookmark list activity with open and delete actions.
- Settings, sync and bookmark entry points in the library activity.
- Sleep timer and panel-detection code; panel mode is connected to `ReaderView` in the current source.

## Known engineering risks and incomplete areas

These are source-review findings and remaining verification requirements. A successful Kotlin source check is not equivalent to a full Android build or device acceptance.

1. **CB7 archive coverage:** Pass 06 decompresses image entries once into a persistent bounded cache (512 MiB per archive, 2 GiB expanded-stream ceiling, 1.5 GiB aggregate cache budget). Real CB7 fixtures, unusual compression methods and device storage behaviour still need profiling.
2. **TAR compatibility:** CBT/TAR page offsets are indexed for uncompressed TAR streams. Runtime fixtures are still required for GNU long names, PAX headers, duplicate names and large archives. Compressed TAR variants are not supported by this reader.
3. **Credential storage lifecycle:** new writes fail closed, and legacy fallback values migrate only after encrypted storage is available. Device-level migration, Keystore invalidation and backup/restore tests remain pending.
4. **OPDS interoperability:** XML parsing now disables DTD/external entities; Atom links use URI resolution, pagination is bounded and repeated URLs are detected. Catalog-specific templates, authentication variants and real-world feed compatibility still need testing.
5. **Sync scope and concurrency:** schema 2 merges per-chapter progress using timestamps and validates the complete snapshot before a single local preferences commit. Sync currently covers page progress only—not bookmarks, last-read history or deletion tombstones. Uploads now use conditional `If-Match`/`If-None-Match` writes with bounded retries to prevent lost updates when the WebDAV server supplies strong ETags. Servers without a strong ETag are rejected for upload rather than silently allowing unsafe concurrent overwrites.
6. **EPUB standards coverage:** manifest and spine order are resolved from XML. Reflowable content now uses a virtual-origin resource bridge, strict path containment, a Content Security Policy, and blocked external/file access. Complex navigation, fixed-layout books, scripted content, audio/video, advanced CSS, SVG rendering and publisher-specific layouts still need validation.
7. **Image and webtoon memory:** common archive/folder readers now enforce a 128 MiB encoded-image ceiling and sample general pages to at most 16 megapixels. Webtoon pages are sampled more aggressively and the adapter retains a bounded ten-page window. Real-device memory and visual-quality testing remain necessary.
8. **Network transport security:** SFTP host keys are now pinned by SHA-256 and strict checking is enabled. HTTP WebDAV/OPDS remains available for compatibility; Basic credentials sent over plain HTTP are not protected in transit and should only be used on trusted networks. HTTPS should be preferred.
9. **Error reporting:** OPDS and WebDAV failures now surface as exceptions with HTTP/parser context, but some existing UI paths still suppress source errors and need consistent user-facing reporting.
10. **Regression coverage:** JVM tests have been added for EPUB path resolution, secure XML parsing and TAR indexing. They still need to run under the project's Android Gradle test task; device/instrumentation coverage remains incomplete.

## Development status

- **Pass 01:** repaired Android Gradle DSL configuration and README; Fedora host build confirmed with Temurin JDK 17.0.21 (`./gradlew assembleDebug`, 37 tasks executed).
- **Pass 02:** replaced eager 7z image-payload retention with on-demand page reads and a per-entry size ceiling. Fedora host compilation confirmed by the user (`BUILD SUCCESSFUL`, 37 actionable tasks; 4 executed, 33 up-to-date). CB7 fixture and device-memory testing remain pending.
- **Pass 03:** refreshed launcher identity with adaptive foreground/background artwork, Android 13+ monochrome themed-icon artwork, and legacy launcher fallbacks. The user reported that the installed launcher continued showing the old icon; icon refresh is not accepted as verified.
- **Pass 04:** removed the silent plaintext credential fallback; added fail-closed encrypted storage, a one-time encrypted migration of legacy fallback values, transactional multi-key writes/removals, and user-facing failure handling in network-source and sync configuration screens. Build and device validation remain pending.
- **Pass 05 — consolidated development batch:** incorporates Pass 04 and adds indexed TAR access; hardened OPDS and WebDAV XML parsing; OPDS URI resolution, pagination and source-screen integration; manifest/spine-aware EPUB readers and bounded local resource extraction; timestamp-based progress merging; explicit archive page-count support; bounded image decoding; and a bounded/reloadable webtoon page window. The user reported the consolidated Gradle build completed and the installed app opened and worked. The individual JUnit result summary was not supplied.

## Verification evidence for Pass 05

- Kotlin compiler checks passed for the secure XML helper, EPUB package/path code, TAR reader, bitmap decoder, EPUB readers, OPDS source and sync/progress code using temporary Android/dependency API stubs where required. These checks validate source syntax/type usage against the supplied stubs; they do not replace the Android Gradle build.
- Secure XML smoke checks: 3 passed (namespace-aware direct-child selection, DTD/external entity rejection, input-size limit).
- EPUB path smoke checks: 4 passed (relative path resolution, root-level path resolution, traversal rejection, external URL rejection).
- JUnit regression tests were added for secure XML, EPUB paths and TAR indexing; the user ran the Gradle test/build task, but did not provide the individual JUnit result summary.
- The user confirmed the Pass 05 APK installed as an update and Niblet opened and worked on the device. This was a smoke test, not exhaustive format/network regression coverage.

## Build

Requirements: JDK 17+, Android SDK Platform 35, and network access for the Gradle wrapper and Maven dependencies on a clean machine.

```bash
cd ~/Desktop/Niblet
./gradlew assembleDebug
```

Install on a connected Android device/emulator:

```bash
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

The first build downloads Gradle 8.7 and project dependencies. If the build fails, retain the complete Gradle output when reporting it.


### RuStore release signing

The installed RuStore build and the verified debug APK currently share the certificate in `~/.android/debug.keystore` (alias `androiddebugkey`). This is the standard Android Debug certificate, not a dedicated production certificate, but it is the currently installed app's signing identity. Replacing it would make Android reject upgrades, so preserve that file and do not regenerate it. The release build type accepts signing values only from Gradle user properties or environment variables, never from committed project files.

For a release that must retain the currently verified signing identity, configure the four values in your local shell (or in `~/.gradle/gradle.properties`, which is outside this repository):

```bash
export NIBLET_RELEASE_STORE_FILE="$HOME/.android/debug.keystore"
export NIBLET_RELEASE_STORE_PASSWORD=android
export NIBLET_RELEASE_KEY_ALIAS=androiddebugkey
export NIBLET_RELEASE_KEY_PASSWORD=android
./gradlew assembleRelease
```

Before uploading any RuStore release, increment `versionCode` above the currently published value, verify its APK certificate with `apksigner verify --print-certs`, and compare the SHA-256 fingerprint against the installed app. Do not upload an unsigned or differently signed APK. This development batch intentionally leaves the published version fields unchanged.

## Suggested validation matrix

- CBZ with mixed image extensions and naturally numbered filenames.
- CBR/RAR, CB7/7z and CBT/TAR, including corrupt and very large archives.
- Image EPUB and reflowable/text EPUB with nested OPF paths, relative images/CSS, encoded paths, and malicious traversal/DOCTYPE entries.
- PDF with multiple pages and large page dimensions.
- Local SAF folder, SMB, SFTP, WebDAV and OPDS sources; OPDS pagination, acquisition media types, relative links and authentication.
- LTR, RTL, webtoon and double-page modes in portrait and landscape.
- Bookmark open/delete, progress restore, sleep timer, sync timestamp conflicts, malformed snapshots, and simultaneous-upload limitations.
- Webtoon scrolling through long chapters in both directions, including bounded page-window behavior and previous-chapter loading.
- Low-memory device/emulator and long webtoon chapters.

## Project structure

```text
app/src/main/java/com/niblet/app/
├── data/       persistence, models, archive readers and source adapters
├── reader/     page loading, page view, panel detection and webtoon adapter
├── ui/         library, detail, reader, settings, bookmarks and sync screens
└── util/       logging and file helpers
```

## Development policy

- Extend the existing application; do not create a parallel replacement.
- Preserve existing user data and working source integrations.
- Add regression tests alongside fixes and features.
- Update this README and the development audit as implementation status changes.
- Do not mark a feature complete without build and test evidence.

## License

GPL-3.0. See [LICENSE](LICENSE) or <https://www.gnu.org/licenses/gpl-3.0.html>.

Niblet is not affiliated with comic or manga publishers, scanlation groups, or aggregators. It is a reader for content users provide or access through sources they configure.


### Development Pass 06 (prepared; validation pending)

- SFTP host-key verification now requires a user-supplied SHA-256 fingerprint, uses strict JSch checking, and rejects missing or changed keys. The pin is stored in encrypted preferences. Existing SFTP source entries without a pin must be re-added with a verified fingerprint.
- CB7 images are decompressed once into a persistent cache keyed by archive identity. Pages are decoded by random access; per-image, per-archive expansion, and aggregate cache limits are enforced. Old inactive cache directories are pruned.
- Progress sync uploads now use strong ETag conditional writes (`If-Match` for updates, `If-None-Match: *` for initial creation) with up to three merge/retry attempts. Uploads fail closed if an existing snapshot has no strong ETag, rather than silently risking a concurrent overwrite.
- Reflowable EPUB documents are capped at 8 MiB each and rendered from a virtual `https://epub.niblet/` origin. Only files beneath the extracted EPUB cache are served; arbitrary file access and external network requests are blocked, with a Content Security Policy. Existing XHTML heads are augmented rather than nested inside a second document wrapper.
- The Android-compatible SecureXml property URIs required by the user's Pass 05 build are retained.
- Added JUnit coverage for SHA-256 SFTP fingerprint normalization, validation, matching and strict repository decisions; execution remains pending.
- Pass 06 has not yet been built or device-tested. Source-level compiler checks with temporary API stubs passed for the new SFTP pin and CB7 reader code; the fingerprint algorithm matched the OpenSSH SHA-256 representation in a deterministic smoke check. XML resources parse successfully, but full Gradle/JUnit/device validation remains pending.

See [`docs/SFTP_HOST_KEY_PINNING.md`](docs/SFTP_HOST_KEY_PINNING.md) for how to obtain and configure a verified SFTP server fingerprint.

### Development Pass 07 — library folder covers (validation pending)

- Fixed asynchronous RecyclerView cover binding so a late cover decode from one folder cannot overwrite another folder's tile after holder reuse. Per-holder cover jobs are cancelled on rebind and recycle, and results are accepted only when the holder still represents the same source/series.
- Replaced punctuation-sanitized cover-cache filenames with SHA-256 identities to prevent distinct folder names from sharing a disk-cache file.
- The Material helper-text XML namespace fix from Pass 06 is retained.
- Full Gradle and device validation for this correction is pending.


## Development Pass 08 — Independent local libraries

Pass 08 replaces the single-root local-folder model with a persistent multi-library registry.

- Each SAF tree is stored as an independent local library entry with a stable SHA-256-derived identity.
- The one-folder preference from older installations is migrated into the new registry on first read.
- The library screen displays horizontally scrollable tabs for **All** and each added local library. Selecting a tab filters the library grid; adding another folder does not replace earlier folders.
- Long-pressing a library tab offers removal from Niblet. This removes the registry entry and persisted permission, not the user's files.
- Series and chapter identities include the library identity and SAF document URI, preventing same-named folders in different roots from colliding in progress, bookmarks, and cover caches.
- Continue Reading resolves series by both source identity and series identity. Legacy single-root Continue Reading entries are resolved against the migrated first library by title.
- Reader launches, chapter navigation, and local bookmarks carry the originating library, series, and chapter URI identities so image-folder chapters can resolve against the correct SAF tree.

### Pass 08 verification status

- Android XML parsing: 24 resource files parsed successfully.
- Added JUnit coverage for stable and distinct local-library identities.
- Full Gradle build and device validation are pending. The build could not be run in the authoring environment because Gradle 8.7 distribution download was unavailable; do not treat this pass as build-verified until the Fedora host completes `testDebugUnitTest assembleDebug`.


### Local library folder layout (Pass 09)

Add the top-level `Comics` folder once. Niblet lists each immediate comic subfolder as a series within that one library and searches recursively inside each series for CBZ/CBR/CB7/CBT/PDF/EPUB and supported image folders. Nested volume/chapter folders are included as chapters; they do not need to be added as separate libraries. Flat files directly under the selected root are supported separately.

## Install

### Download an APK

Download the APK attached to a release on the
[Releases page](https://github.com/SimoesCTT/Niblet/releases), transfer it to
your Android device if needed, and open it to install (you may need to allow
installing from your browser/file manager). Release-workflow APKs are unsigned unless the maintainer configures signing locally; a signed release build requires the maintainer's signing key.

### Build from source

Requirements: Android Studio, or JDK 17 plus the Android SDK.

```bash
git clone https://github.com/SimoesCTT/Niblet.git
cd Niblet
./gradlew assembleDebug
```

The debug APK is written under `app/build/outputs/apk/debug/`. You can also
open the project in Android Studio and run/build it from there.
