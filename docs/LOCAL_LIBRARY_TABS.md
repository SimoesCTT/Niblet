# Local library tabs

## User behaviour

- **Add local** opens Android's Storage Access Framework folder picker.
- Each selected tree is registered independently; selecting a second tree never overwrites the first.
- A selected root such as `Comics/` is one library. Its immediate child folders are listed as comic series in that library; users do not need to add each child separately.
- Each series folder is scanned recursively for archives and image directories, supporting layouts such as `Comics/Series/Volume/Chapter.cbz`. Nested volume folders become chapters of their parent series, not additional library tabs.
- Archives and images placed directly in the selected root remain available in a separate root-level series.
- The library strip contains **All** and one tab per registered tree.
- Selecting a local tab filters the main grid and Continue Reading cards to that library.
- Long-press a library tab to remove its registration. Niblet does not delete the underlying folder or files.
- The selected tab is persisted and restored after app restart.

## Identity model

`LocalLibraryIdentity` derives a stable 96-bit display/cache-safe ID from the normalized tree URI using SHA-256. `TreeStore` stores the ID, display name, and tree URI in a versioned JSON preference. The original `niblet_tree/root` preference is migrated once into the registry.

A local `ComicSource` uses `local:<library-id>` as its source ID. A series ID is scoped to that source and the exact SAF document URI. A chapter ID is scoped to the series and exact chapter document URI. This prevents same-named folders in different local roots from sharing progress, bookmarks, or cover-cache entries.

## Reading and cover resolution

`SeriesAdapter` resolves a local source by the series' source ID before extracting a cover. Both the main grid and Continue Reading use the same adapter and identity-aware cover cache. Local detail and reader intents carry source ID and series ID so image-folder chapters resolve against the correct tree. Bookmarks persist the local chapter URI and series identity. Older bookmarks without a URI are resolved by their legacy chapter ID.

For old one-library data, Continue Reading resolves a legacy `sourceId=local` entry against the migrated first library by title. Legacy chapter IDs are also passed as fallback keys for existing page progress and page-count records.

## Storage and permissions

The registry stores only SAF tree URIs and labels. Removing a library releases Niblet's persisted read grant where Android permits it; it does not modify user files. Adding the same URI twice selects the existing entry instead of creating duplicate tabs.


## Nested local comic folders (Pass 09)

The local source treats the selected SAF tree as the library boundary. Every readable first-level child directory is a series, even when its supported files are stored deeper in volume/chapter subdirectories. Chapter discovery walks that series subtree and records each archive by its actual document URI and relative display path. Direct image files in any nested directory are exposed as image-folder chapters for that series. The selected root itself is scanned only for direct files, so a root-level flat series does not duplicate content already assigned to child series.

Traversal is bounded to 32 directory levels and 10,000 directories, and visited document URIs prevent provider cycles. The same URI-based lookup resolves nested image folders when opening their cached pages.
