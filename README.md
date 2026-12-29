# NoteLab

**NoteLab** is an offline-first, high-performance Android note-taking, drawing, and PDF annotation application built in **100% Kotlin**. It is engineered specifically for studying, math, and engineering problem-solving on mid-range Android tablets (benchmarked against the **Samsung Galaxy Tab A7 — 3 GB RAM** baseline) and **passive capacitive styluses** (disc-tip styluses & finger input), with zero subscriptions, zero cloud lock-in, and zero telemetry.

---

## Core Features

### 3 Unified Document Modes
- **Infinite Canvas:** Boundless negative/positive world coordinate space for derivations, circuit diagrams, and mind maps.
- **Traditional Notebooks:** Fixed-size pages (`A4 Portrait`, `A4 Landscape`, `16:9 Wide`, `Letter`), eye-friendly paper tints (`Pure White`, `Warm Cream`, `Soft Dark`), and 5 zero-RAM procedural **Vector Templates** (`Blank`, `Lined`, `Grid`, `Cornell`, `Isometric`), plus *Slide to Add Page* and *Auto Add Page*.
- **Non-Destructive PDF Annotation:** Imports 150+ page lecture slides via `Internal Copy` (offline forever) or `Open without Copy` (SAF link with non-destructive Relink banner), never mutating original external PDFs. Includes **Page Margin Expansion** (anchored `(0, 0)` origin), **Document Overview** grid with multi-select batch actions, **Bookmarks**, **Smart Dark Mode** (PDF layer only), **On-Demand PDF Text Search** (Room FTS4), and **Deleted Pages Trash**.

### Capacitive Stylus UX & Pro Drawing Tools
- **Zero-Latency Capacitive Touch UX:** Anti-Palm-Jump grace window, sticky multi-pointer **Wrist Guard** with 16dp edge buffer + Anti-Teleport Spike Guard, App-Wide Immersive Mode (hiding system nav buttons), and a StarNote-style **Floating Pen Dock** that glides 1:1 and auto-flips Horizontal/Vertical near screen edges.
- **Pure Vector Brushes & Tools:** `Pen`, matte vector `Pencil` (configurable softness), `MULTIPLY` `Highlighter`, `Stroke Eraser` + geometric `Partial Eraser` (`Highlighter Only` option), **Hold-to-Snap Shapes** + dedicated `Shapes` tool (`Line`, `Arrow`, `Double Arrow`, `Rect`, `Circle/Ellipse`, `Triangle`, `XY Axes`, `Semicircle`, `Arc`, `Diamond`, `Parallelogram`), freehand **`Lasso`** (move, scale, rotate, recolor, persistent `Group`/`Ungroup`, cross-document clipboard), **`PDF Select`** (`Select Text` -> Copy / Vector Highlight / Underline / Text Box, plus `Select Region` Slide Snip), **`Laser Pointer`**, **Multi-Layer System** (visibility, lock, opacity, reorder, merge down preserving opacity), **Images & Slide Crop-Paste**, **Arabic/English Rich Text Boxes**, and **In-Place Collapsible Sticky Notes**.

### Study Workflow, Privacy & Localization
- **Virtualized Tabs & Split Screen:** Strict tab virtualization frees inactive tiles/PDF handles immediately; Split Screen splits `MemoryGovernor` budgets 50/50 across both panes.
- **Vector PDF Export & PdfLab Bridge:** Lazy `PDFBox-Android` export outputs lossless vector strokes, shapes, vector templates, images, and HarfBuzz-accurate Arabic/BiDi text. Seamlessly supports `Open With` / `Share` handoff with **PdfLab**.
- **Crash-Safe WAL & Local ZIP Backup:** Every stroke appends immediately to a CRC32-checksummed `.wal` journal with atomic `.nl` compaction and automatic `corrupt_backups/` quarantine protection. Streaming 32 KB ZIP Backup/Restore supports `Merge` and atomic `Replace All`.
- **UI Privacy Document Lock & Study Tools:** PBKDF2-HMAC-SHA256 (120,000 iterations) 4–6 digit PIN + Android `BiometricPrompt`, persistent rate-limited lockout, background auto-relock pane shield, draggable **Study Timer** (Pomodoro / Stopwatch), customizable toolbar shortcuts & multi-finger gestures, and **Fullscreen Focus Mode**.
- **Full Arabic & English Localization:** Instant runtime switching (`System Default` / `English` / `العربية`) with full RTL chrome mirroring while preserving undistorted physical canvas & drag geometry.

---

## Architecture Overview

- **100% Kotlin (Zero NDK/Rust):** Hybrid UI pairing **Jetpack Compose (Material 3)** for chrome/settings/library with a custom hardware-accelerated **`NoteCanvasView`** (`android.graphics.Canvas`) for 60 FPS drawing without triggering Compose recomposition during `ACTION_MOVE`.
- **Async Background Tile Rasterization (`TileCache` + `TileRenderQueue` + `BitmapPool`):** Static ink renders off the UI thread into pooled `512×512` bitmaps governed by **`MemoryGovernor`** (adapting strictly to `ActivityManager.getMemoryClass()` and `onTrimMemory()`), with an optional experimental `FrontBufferedCanvasRenderer` (API 29+ `RenderNode`).
- **Spatial Indexing (`SpatialGrid`):** Fixed-cell spatial grid for O(visible) viewport culling and sub-millisecond eraser/lasso hit-testing.
- **Metadata vs. Ink Separation:** **Room (KSP)** stores lightweight document/page/folder/tag metadata & lazy FTS4 PDF search indices; stroke/element binary payloads live in versioned GZIP `.nl` files + CRC32 `.wal` journals; imported images live in `filesDir/assets/` decoded via bounded `ImageBitmapCache`.

```text
app/src/main/java/com/bodybth/notelab/
├── core/
│   ├── model/       # Document, VirtualPage, Layer, Element, BrushConfig, TabWorkspace
│   ├── engine/      # NoteCanvasView, CanvasRenderer, TileCache, MemoryGovernor, SpatialGrid, TouchInputController
│   ├── pdf/         # PdfDocumentController, PdfExportManager, PdfTextLayoutExtractor, FTS Search
│   ├── security/    # PinSecurityHelper (PBKDF2), PinLockoutPolicy, SessionUnlockCache, BiometricUnlockHelper
│   └── storage/     # Room DB, PageBinarySerializer, WalJournal, PageStorageManager, DataStore, ZIP Backup
└── feature/
    ├── editor/      # WorkspaceScreen, EditorViewModel, MainToolbar, FloatingPenDock, WristGuard, StudyTimer
    ├── library/     # Nested Folders, Tags, Search, Favorites, Direct Export & Share
    ├── security/    # PinLockDialog
    └── settings/    # Split-pane Settings (Touch, Gestures, Tools, Document, Security, Language, Backup, Perf)
```

---

## Build & Test Instructions

### Prerequisites
- JDK 17 (Temurin recommended)
- Android SDK 35 (`compileSdk = 35`, `minSdk = 26`, `targetSdk = 35`)

### Run Unit Tests & Build Debug APK
```bash
./gradlew testDebugUnitTest assembleDebug --no-daemon
```
Output APK: `app/build/outputs/apk/debug/app-debug.apk`

### Build R8-Minified Release APKs (ABI Splits + Universal)
```bash
./gradlew assembleRelease --no-daemon
```
Output APKs (`app/build/outputs/apk/release/`):
- `app-arm64-v8a-release*.apk`
- `app-armeabi-v7a-release*.apk`
- `app-universal-release*.apk`

Optional release signing environment variables (also supported in `.github/workflows/release.yml`):
`RELEASE_KEYSTORE_PATH`, `RELEASE_KEYSTORE_PASSWORD`, `RELEASE_KEY_ALIAS`, `RELEASE_KEY_PASSWORD`.

---

## Screenshots

> *Screenshots from Samsung Galaxy Tab A7 & Galaxy A15 coming soon.*

| Library & Folders | PDF Annotation & Expanded Margins | Split Screen & Arabic RTL |
| :---: | :---: | :---: |
| *(Placeholder)* | *(Placeholder)* | *(Placeholder)* |

---

## License

Released under the [MIT License](LICENSE) — Copyright (c) 2026 Abdelrahman Ehab (`bodybth`).
