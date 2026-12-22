# Planogram Mobile

Android app (Jetpack Compose + Room) for planogram compliance. Compare Online uses
Gemini through a local Node.js service. **[Run the app and configure the key](RUN_ONLINE.md)**.

The sections below describe the original offline baseline and its calibration tests.
The online screen uses stricter placement rules and separate coverage and product metrics.

## App

Three screens, matching the mock-ups:

1. **Displays** - list of displays with a search field and an *Import display* button.
2. **Display details** - approved planogram vs. the employee photo, the planned SKUs, and the
   **COMPARE** button pinned to the bottom.
3. **Comparison result** - compliance summary (Planogram Match %, Expected, Match / Mismatch /
   Unclear / Extra) and one card per planned position with Display ID, Location, App result,
   Approved product and Visible product.

`ComplianceEngine` (`data/Compliance.kt`) is the seam between the UI and the comparison.
`RealComplianceEngine` is the offline baseline: it downloads the planogram, the employee photo and
the SKU images with Coil, feeds them to the OpenCV + ML Kit pipeline described below, and folds
its product-level `ComplianceReport` into the position-level `ComplianceResult` screen 3 draws.
`PendingComplianceEngine` is kept as a no-op for previews and tests.

The engine never guesses. A SKU with no reference image, a display with no employee photo, a
photo the segmenter cannot read and an OpenCV load failure all come back as `UNCLEAR` with the
reason on screen, not as a false `MISMATCH`.

**Accuracy caveat:** there is no `sku_embedder.tflite` in `assets/`, so the visual-embedding
signal is off and matching runs on OCR + ORB keypoints + colour only (`SkuIdentifier` re-spreads
the missing weight over the rest). Dropping a model in turns it on with no code change. The
accept / margin thresholds in `SkuIdentifier.Config` are starting values and should be calibrated
on real photos - see *Calibration* below.

### Data

Two Room tables, seeded on first launch from the two sheets of
`S507 Display and SKU List.xlsx`, shipped as CSV in `app/src/main/assets/seed/`:

| Table | Source sheet | Rows |
|---|---|---|
| `displays` | "Display Level", **Team 4 only** | 114 |
| `display_skus` | "SKU Level", rows of those 114 displays | 3440 |

`category` and `sku_count` on `displays` are rolled up from `display_skus` while seeding, because
the Display Level sheet has neither. The sheets carry no shelf or position numbers, so the list
shows *Category* and *SKUs* instead of the mock-up's *Shelves / Positions*.

```
app/src/main/java/com/impulse/tamimi/tamimimerchandising/planogram/
  data/   Entities.kt, PlanogramDao.kt, PlanogramDatabase.kt, Csv.kt, SeedImporter.kt,
          PlanogramRepository.kt, Compliance.kt (the seam), RealComplianceEngine.kt
  ui/     MainActivity.kt (nav), theme/, displays/ (screen 1), detail/ (screen 2), result/ (screen 3)
```

### Building

Android Studio ships JBR 25, which Gradle 8.11's embedded Kotlin cannot parse
(`IllegalArgumentException: 25.0.4.1`). `gradle.properties` therefore pins
`org.gradle.java.home` to the local JDK 17. Change that line on another machine.

---

# Offline planogram compliance: OpenCV + ML Kit + TFLite

> These sources are in the main source set and ship with the app. The dependencies are
> `org.opencv:opencv:4.12.0`, `com.google.mlkit:text-recognition:16.0.1` (bundled model, no
> network) and `org.tensorflow:tensorflow-lite:2.16.1`. `abiFilters` is limited to `arm64-v8a`
> and `x86_64`; the debug APK is ~128 MB because of the native libraries.
>
> Tesseract was dropped: it needs a ~15 MB `eng.traineddata` shipped with the app and ML Kit
> alone reads the pack fronts well enough. `CombinedOcr` still takes several engines if you
> want it back.

This pipeline compares any planogram with an employee's shelf photo. It works with the data the app
already has for every display:

- the planogram image
- the SKU images
- the SKU names, which include the grams or ml

## Files

```
app/src/main/java/com/impulse/tamimi/tamimimerchandising/compliance/
  Models.kt                SkuInfo, Box, Facing, Identification, ProductResult, ComplianceReport (+ percentages)
  ShelfSegmenter.kt        OpenCV: shelves -> facings
  Features.kt              TFLite embedder, ML Kit OCR, ORB matcher, colour histogram
  SkuIdentifier.kt         SkuCatalog + score fusion -> SKU or "unknown"
  TextMatch.kt             SKU name vs OCR: fuzzy words, brand, pack size (g / ml), variant check
  ComplianceComparator.kt  MATCH / PARTIAL / MISSING / EXTRA, product % and shelf-wise %
  PlanogramAnalyzer.kt     runs everything, writes debug images + CSV
app/src/test/java/.../compliance/
  TextMatchTest.kt, ComplianceComparatorTest.kt      local JVM tests (no device)
app/src/androidTest/java/.../compliance/
  PlanogramComplianceDeviceTest.kt                   full pipeline on a device with your images
```

The app maps the pipeline's four verdicts onto the result screen's four: `MATCH` to Match,
`PARTIAL` and `MISSING` both to Mismatch, `EXTRA` to Extra. `UNCLEAR` is the app's own and means
"could not judge", never "wrong".

What counts as a match (`SkuIdentifier`, `ComplianceComparator`):

- **Any shelf.** A SKU found on any shelf is a Match. A different shelf than the planogram only
  adds a note to the reason and lowers the shelf-wise %, never the product verdict.
- **Same name, different packaging** is a Match: a name read almost completely (`textAccept`)
  identifies the SKU whatever the pack looks like, unless another SKU's name scores as high.
- **Same packaging, Arabic name** is a Match: ORB artwork inliers `>= orbAccept` and clearly more
  than any other SKU identify it without OCR. When OCR matches no SKU name at all (Arabic script,
  glare) its weight is dropped and the visual signals carry the score. Arabic-Indic digits are read
  for pack sizes. The bundled ML Kit model is Latin-only; it does not read Arabic words.
- **Unclear facings are upscaled and re-read.** An unknown facing that got reasonably close to some
  SKU (`retryFloor`) is enlarged up to 3x, sharpened and identified again; the better read wins.
  A photo that yields no shelf at all is reloaded at 3200 px and analysed once more before the
  result becomes UNCLEAR.
- A pack-size conflict (OCR reads 1KG on a 700g SKU) is still Mismatch. Change that in
  `ComplianceComparator` if a different size of the same name should also match.

The headline percentage is `MATCH / (MATCH + MISMATCH)`, and shows `-` when that denominator is
zero. Unclear positions stay out of it on purpose: if a photo cannot be segmented every planned
SKU comes back `MISSING` from the comparator, and counting those as mismatches would publish
"0% compliance" for a shelf the engine never actually read. `RealComplianceEngine` catches that
case up front (`report.actualShelfCount == 0`) and turns the whole result into `UNCLEAR` with the
reason on screen.

## Pipeline

1. **SKU catalog.** Features are computed once for every SKU image of the display:
   - TFLite embedding
   - ORB keypoints
   - HSV histogram
   - the name words, and the pack size taken from the name

   Only the SKUs of this display are candidates.
2. **Shelves** (`ShelfSegmenter.shelfBands`). Rows with little vertical-edge texture are the shelf
   edges and gaps. Their valleys split the image into shelves, and bands that come out too thin are merged.
3. **Facings** (`ShelfSegmenter.facings`). The long vertical edges are the sides of the packs.
   - The expected width of one facing is band height × the median aspect of the SKU images.
   - Pieces that are too wide are split, and slivers are dropped.
   - If you have a TFLite shelf-product detector, use its boxes instead of this step.
4. **Identify every facing** (`SkuIdentifier`). The score is:

   `0.50·embedding + 0.30·OCR name + 0.15·ORB inliers + 0.05·colour`

   The facing is accepted only if the score is ≥ `accept` and it clearly beats the second-best SKU.
   Otherwise the facing is **unknown**. A weak guess is never counted as a match.
5. **Clean up** (`PlanogramAnalyzer.analyse`).
   - Bands with almost nothing recognised are dropped (wall, ceiling, signage), and the remaining
     shelves are numbered from the top.
   - Unknown facings to the left or right of the recognised ones are dropped (next fixture, fridge door).
6. **Compare** (`ComplianceComparator`).
   - **MATCH**: the SKU is recognised on the shelf.
   - **PARTIAL**:
     - the SKU is recognised but OCR shows a different pack size, or
     - an unknown facing shows the same brand and product line (for example "alpro creamy oat"
       against "Alpro Oat Unsweetened").
   - **MISSING**: the SKU is not found.
   - **EXTRA**: unknown facings that are left over.
   - Match % = MATCH / (MATCH + PARTIAL + MISSING).
   - Shelf % = products found on their own shelf number / products planned on that shelf.

## Checked so far

- **Kotlin unit tests (11):** all pass. I compiled them with Kotlin 2.0.
- **Android files:** compiled against stand-ins for the Android, OpenCV, ML Kit, Tesseract and TFLite
  APIs, not against the real SDKs. Run a Gradle build once, because a library version can differ slightly.
- **Shelf and facing segmentation:** run on the plant-milk planogram and photo.
  - Both images: 7 shelves found.
  - Planogram: each shelf split into 14–16 facings.
  - Photo: one extra band at the top, which is the wall. Step 5 drops it.
- **Identification with ORB + colour only:** many wrong answers on the store photo. This is why the
  embedding and OCR carry most of the weight, and why the "unknown" threshold exists.

## Setup

- **Gradle.** You already use these libraries: OpenCV Android SDK, `com.google.mlkit:text-recognition`
  (the bundled model, so it works offline), Tesseract4Android / tess-two, and `org.tensorflow:tensorflow-lite`.
- **Embedding model.** Put it in `app/src/main/assets/sku_embedder.tflite`.
  - Use the model that gives your current "cosine similarity".
  - Any image feature-vector model also works, such as MobileNetV3 or EfficientNet-Lite.
  - If its input is float32, set `mean`/`std` to match how the model was trained.
- **OpenCV.** Call `OpenCVLoader.initDebug()` (or `initLocal()` on 4.9+) before the first call.
- **Threads.** Run it off the main thread. Expect about 100–300 ms per facing with OCR.

## Running and tuning

1. Copy 2–3 displays into `androidTest/assets/compliance/<case>/`:
   - `planogram.jpg`
   - `photo.jpg`
   - `skus/<UPC>__<name>.png`
2. Run `PlanogramComplianceDeviceTest`, then
   `adb pull /sdcard/Android/data/com.impulse.tamimi.tamimimerchandising/files/compliance-debug`.
3. Open `photo-boxes.jpg`:
   - If the boxes are wrong, change `ShelfSegmenter.Config`.
   - Green = recognised, red = unknown.
4. Open `identifications.csv` in Excel and mark each row right or wrong.
   - Set `accept` just above the score of the wrong ones.
   - Set `margin` so that look-alike flavours are not accepted.
   - Do this for about 20–30 photos.
5. Partial vs extra is a business rule. With `ComplianceComparator(partialLineShare = 1.0)`, a different
   variant counts as EXTRA, and the planned SKU then counts as MISSING.
