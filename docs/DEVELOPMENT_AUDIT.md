# Niblet — Consolidated Development Audit

## Verified baseline evidence

- Pass 01 baseline: Fedora 45 host `./gradlew assembleDebug` reported `BUILD SUCCESSFUL in 3m 3s`; 37 actionable tasks executed.
- Pass 02: Fedora host `./gradlew assembleDebug` reported `BUILD SUCCESSFUL in 5s`; 37 actionable tasks, 4 executed and 33 up-to-date.
- Java runtime used by the user: Temurin JDK 17.0.21 at `/usr/lib/jvm/java-17-temurin-jdk`.
- Gradle wrapper: 8.7; Android Gradle Plugin: 8.5.2; Kotlin Android plugin: 2.0.20.
- Installed RuStore app and current debug APK were both verified by the user to have the same SHA-256 signing certificate: `9b68a328aee523ec3930f73b4c13343e4f319ffc3d20d6a7dff2904ab8a37b4f`. The corresponding local `~/.android/debug.keystore` is a critical signing asset and must not be regenerated or committed.

## Pass 04 — encrypted credential storage

- Removed the silent plaintext SharedPreferences fallback.
- Encrypted storage initialization/persistence failures now fail closed.
- Added migration from the legacy plaintext fallback file: encrypted commit first, plaintext clear only after success, and no overwrite of existing encrypted values.
- Added transactional multi-key writes/removals and user-facing errors.
- Build and device migration tests were not completed for this pass.

## Pass 05 — consolidated development batch

### Archive and image pipeline

- TAR/CBT reader now indexes entry data offsets during one archive scan and seeks directly for requested pages rather than rescanning from byte zero on every page. Image-entry payloads are capped at 128 MiB.
- Added a shared bitmap decoder with a 128 MiB encoded-input ceiling and 16-megapixel general decode target. Webtoon decode requests use a 2-megapixel target.
- Applied bounded decoding to CBZ, CBR, CB7, CBT, EPUB, image-folder, cover-cache and network-page paths. Local image-only folders are now read through a cached SAF-backed image-folder reader with per-image and total-cache limits.
- Webtoon adapter now retains at most ten pages. Earlier pages in the current chapter can be fetched again while scrolling backwards; previous-chapter page-count discovery uses an explicit source page-count method instead of probing up to 1,000 page indexes.
- Pass 06 replaces per-page solid-stream rescans with a persistent bounded cache. Real CB7 fixture and device profiling remain pending.

### OPDS and WebDAV

- Added `SecureXml` with namespace-aware parsing, bounded input, DTD prohibition, external-entity restrictions and a rejecting parser error handler.
- OPDS uses secure XML parsing, URI-based relative-link resolution, search-template expansion, bounded pagination with loop detection, acquisition MIME-type detection and exact OPDS series IDs.
- OPDS is now selectable in the Add Network Source screen.
- OPDS archive downloads use a temporary file, a 512 MiB limit and rename-on-success; archive pages and page counts use `UniversalArchive` rather than assuming every acquisition is CBZ.
- WebDAV PROPFIND now uses the hardened XML helper and reports HTTP/parser failures rather than silently converting every failure into an empty listing. WebDAV archive downloads are bounded and staged before replacement.

### EPUB

- Added a shared OPF parser for container rootfile, manifest and spine order.
- Image-oriented EPUB reading now follows spine XHTML image references and retains a manifest-image fallback.
- Text EPUB reading extracts a bounded archive tree into app-private cache with path traversal checks, per-entry/total expansion limits and a completion marker.
- Pass 06 serves relative images, CSS, fonts and other package resources through a virtual HTTPS origin mapped only to files under the extracted EPUB cache. Arbitrary file access and external requests are blocked; a Content Security Policy is applied, and each XHTML document is capped at 8 MiB.
- Complex EPUB features still require real-world fixture testing.

### Progress sync

- Progress entries now record update timestamps alongside page indexes in the same SharedPreferences edit.
- Sync schema 2 merges entries by per-chapter timestamp; local wins ties.
- Download validates the entire snapshot before committing page/timestamp updates in one preferences transaction.
- Pass 06 uploads use strong ETag conditional writes (`If-Match`/`If-None-Match`) and retry a merge up to three times after precondition conflicts. A missing or weak ETag causes a safe failure rather than an unconditional overwrite.
- Scope is page progress only. There are no tombstones for deleted progress or bookmarks/last-read sync.

### Network source lifecycle

- Added explicit source-manager close-by-ID support.
- Source deletion now removes encrypted credentials before removing source metadata, so a Keystore failure does not silently orphan a source record.
- Network source screen now exposes OPDS and uses a stable draft ID between Test and Save.

## Pass 05 verification actually performed

- Kotlin compiler checks passed for `SecureXml`, `EpubPackage`, `TarReader`, `BitmapDecoder`, `EpubReader`, `EpubTextRenderer`, `OpdsSource`, `ProgressStore` and `SyncStore`. Android and external library APIs were represented by temporary local stubs where the tool environment lacked the Android SDK/dependency cache.
- Secure XML smoke checks: 3 passed.
- EPUB path smoke checks: 4 passed.
- JUnit tests were added for secure XML, EPUB path resolution and TAR indexing but were not executed with Gradle.
- The user reported that `./gradlew clean testDebugUnitTest assembleDebug` completed successfully after the Android-compatible SecureXml property correction. The individual JUnit result summary was not supplied.
- The user installed the Pass 05 APK as an update and confirmed Niblet opened and worked. This is a device smoke test, not exhaustive protocol/format coverage.
- Encrypted migration, real network protocol, archive fixture and device memory tests: **pending**.

## Remaining high-priority work / known risks

1. Validate TAR offsets with real GNU/PAX/long-name fixtures and duplicate filenames.
2. Profile 7z solid archives and CBZ/CBR/CB7/TAR decoding on Android devices.
3. Run populated legacy SecureStore migration and Keystore failure/recovery tests on device.
4. Test OPDS feeds from multiple catalog providers, including OpenSearch templates, pagination and authentication variants.
5. Test WebDAV PROPFIND behavior and URL-encoded names against real servers.
6. Test EPUB reflowable and fixed-layout books, relative assets, CSS, fonts, SVG, malformed XHTML and archive-bomb limits.
7. Sync remains progress-only; deletion/bookmark semantics are not implemented. Conditional ETag uploads now protect concurrent progress writes when the server provides a strong ETag; servers without one are rejected for upload.
8. Pass 06 adds SHA-256 SFTP host-key pinning and strict JSch verification. Existing SFTP sources need to be re-added with a verified fingerprint. Cleartext HTTP remains enabled for WebDAV/OPDS compatibility; Basic credentials must not be sent over untrusted HTTP networks.
9. Some UI source-loading paths still suppress errors.
10. Run `./gradlew clean test assembleDebug`, then a single consolidated device regression round.

## Compatibility invariants

- `applicationId` and namespace remain `com.niblet.app`.
- `versionCode=1`, `versionName="0.3.0"` remain unchanged in this development batch.
- Release signing is environment/Gradle-user-property based; no key or password is embedded in the project. The installed APK's certificate matched the local `~/.android/debug.keystore` fingerprint during the user's check. Preserve that file; do not infer other RuStore signing arrangements from this observation or commit the key.
- User data is not intentionally cleared or migrated destructively; legacy plaintext cleanup occurs only after encrypted migration succeeds.
- The project remains the existing single Android application; no parallel replacement project was created.


## Development Pass 06 (prepared after Pass 05 device smoke test)

- SFTP now requires an explicit SHA-256 server host-key fingerprint and uses strict JSch host-key checking. Unknown or changed keys are rejected; there is no trust-on-first-use or disabled-checking fallback. The pin is stored through the existing encrypted SecureStore. Existing SFTP source entries without a pin need to be re-added with a verified fingerprint.
- CB7 image entries are decompressed once into a persistent cache keyed by archive identity. The cache enforces 128 MiB per image, 512 MiB total image data per archive, a 2 GiB expanded-stream ceiling, and a 1.5 GiB aggregate cache budget. It is reused across reader instances and stale cache directories are pruned.
- Carried forward the Android-compatible SecureXml attribute URIs required by the user's Pass 05 build.
- Progress sync uploads now use strong ETag conditional writes (`If-Match` for updates, `If-None-Match: *` for initial creation) with up to three merge/retry attempts. Uploads fail closed if an existing snapshot has no strong ETag, rather than silently risking a concurrent overwrite.
- Reflowable EPUB documents are capped at 8 MiB and served from a virtual HTTPS origin mapped only to the extracted EPUB cache. Arbitrary file access and external requests are blocked, a Content Security Policy is applied, and existing XHTML structure is preserved.
- These changes are source-level prepared only. Full Gradle build, automated tests, SFTP host-key integration tests, CB7 fixture tests, and device runtime validation remain pending.

## Development Pass 07 — library folder cover binding correction

- Fixed a RecyclerView holder-reuse race in `SeriesAdapter`: asynchronous cover extraction is now cancelled on rebind/recycle, and a result is applied only if the holder is still bound to the same source/series identity.
- Each bind clears the prior image before loading the new series cover, preventing an old cover from remaining visible while a new cover is extracted.
- Disk cover-cache filenames now use SHA-256 of the complete source/series key. This avoids collisions caused by replacing punctuation in distinct folder identities with underscores.
- Retained the Android Material `app:helperText` namespace correction in `activity_add_network_source.xml` that was required for the user's successful Pass 06 build.
- This is a source-level correction. The full Android build and device confirmation of distinct folder covers remain pending; no runtime success is claimed for Pass 07.


## Pass 08 — Multi-library identity and Continue Reading correction

**Implemented in source; full Android build/device validation pending.**

The previous local-folder implementation persisted only one tree URI (`niblet_tree/root`), exposed one `LocalFolderSource` with the fixed ID `local`, and generated series IDs from folder names. This meant a later Add local operation replaced the earlier root and same-named folders could share source/series/cache identity. Continue Reading matched entries by `sourceId` and `seriesId`, so the fixed `local` source also could not distinguish multiple local roots.

Pass 08 introduces:

- `LocalLibraryIdentity`: deterministic SHA-256 identity from the normalized SAF tree URI.
- `TreeStore`: JSON-backed multi-library registry, selected-tab persistence, add/select/remove operations, and one-time migration of the old `root` preference.
- Per-library `LocalFolderSource` IDs (`local:<library-id>`); series IDs include the source ID and document URI; chapter IDs include the series and chapter document URI.
- Main-screen **All** and per-library tabs, with long-press removal that does not delete user content.
- A source-ID-aware `SeriesAdapter`, so Continue Reading and library covers are extracted from the correct local source and keyed by distinct identities.
- Correct source and series identity propagation through local detail, reader, previous/next chapter navigation, and local bookmarks, including URI-based restore and legacy bookmark resolution.
- Legacy chapter IDs are retained as read-only fallback keys for progress and cached page counts after the new IDs take effect.
- Legacy Continue Reading fallback for old `sourceId=local` entries against the migrated first library.
- JUnit tests for deterministic identity, distinct URI separation, and safe key format.

**Validation:** 24 XML resources parse successfully. The local authoring environment could not download the Gradle 8.7 distribution (`UnknownHostException: services.gradle.org`), so Gradle compilation, unit tests, and Android device behaviour remain unverified. The user's Fedora/JDK 17 environment must run `./gradlew clean testDebugUnitTest assembleDebug` before installation.


## Development Pass 09 — recursive Comics-root discovery

- Clarified the local-library model: one selected root (for example, `Comics/`) is one library; its first-level subdirectories are series.
- Series discovery now searches recursively below each first-level folder, so volume and chapter subfolders are included without registering each folder as a separate library.
- Chapter discovery returns nested archive files with relative-path titles and URI-based chapter identities. Direct image files in nested folders become image-folder chapters resolved by their exact document URI.
- Root-level loose archives/images are exposed only as a root-level series; nested child series are not duplicated into that root series.
- Traversal is bounded to 32 levels and 10,000 directories and uses visited URI tracking.
- Full Android Gradle build and device validation are pending. The local environment cannot download Gradle 8.7 (`UnknownHostException: services.gradle.org`), so no build or runtime pass is claimed.
