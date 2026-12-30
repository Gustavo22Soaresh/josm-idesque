# Development

## Layout

| Path | What it is |
|---|---|
| `src/main/kotlin` | The plugin. |
| `src/main/resources/idesque/idesque.mapcss` | The map style. **Generated**, do not edit by hand. |
| `src/main/resources/images/idesque` | Textures and icons of the style. **Generated**: the script deletes any file it did not write. |
| `src/main/resources/idesque/cursor` | Cursors. Edited by hand. |
| `po` | Translations. The `compileTranslations` task in `build.gradle.kts` turns them into JOSM's `.lang` format. |
| `scripts/update.sh` | Downloads iD's sources to `.sources/` (not in git) and generates the style. Needs `git`, `curl` and Python 3. |
| `scripts/generate_theme.py` | Translates iD's CSS, textures and presets into MapCSS. |
| `scripts/id_css.py` | Reads iD's CSS and holds the tag lists copied from iD. |

## Code

| File | Responsibility |
|---|---|
| `IdesquePlugin.kt` | Entry point. Connects everything below to the map. |
| `BundledStyle.kt` | Activates the bundled style the first time. |
| `VertexRules.kt` | Decides which vertices still have to be shown. **Must mirror** the "Points and vertices" section of `generate_theme.py`. |
| `SelectionOverlay.kt` | Paints those vertices, the halo and the selected icons on top of the map. |
| `Halo.kt` | Shapes and painting of iD's halo. |
| `ThemeLook.kt` | Asks the style how an object is drawn, so that the halo fits it. |
| `SmoothMapRenderer.kt` | Replaces JOSM's renderer to paint line arrows as vectors and direction cones. |
| `Directions.kt` | Works out where a node faces from its tags and ways. Same rules as `osmNode.directions` in iD. |
| `ViewCone.kt` | Shape of the direction cone. `SmoothMapRenderer` paints it under the node's icon, from zoom 18. |
| `LineMarker.kt` | Reads the SVGs in `oneway/` and `sided/`, which can therefore only have simple paths. |
| `CursorTheme.kt`, `MapCursor.kt` | Replace JOSM's map cursors. |
| `PinGrab.kt` | Makes the whole pin respond to the mouse, by shifting the event to the node's position before JOSM sees it. |
| `DragConnect.kt` | Snaps and connects a dragged point. Also shifts the event, so it must be installed after `PinGrab`. |
| `AddPoint.kt` | Adds a point by double-clicking a line. |
| `Lasso.kt` | Turns on JOSM's own lasso during Shift + drag. |
| `MergeAreas.kt` | Merges areas into a multipolygon. |
| `MergePoints.kt` | Merges points into a line or area. Same rules as `actionMerge` in iD, except for tags with different values. |
| `MergeAction.kt` | The keys, the menu item and the pop-up menu for both, and the dialog for tags with different values. |

## How the style is generated

- Rules are sorted by CSS specificity, since MapCSS applies them in order.
- MapCSS classes stand in for iD's classes: `.A` (is an area), `.MP` (outline without tags of a multipolygon), `.P_<key>` (primary tag), `.ST_<status>` (lifecycle), `.SF_<surface>` and `.DIR` (standalone point with a direction, drawn as a circle instead of a pin up close).
- Icons follow iD's rule (`shouldSkipIcon` in `modules/svg/labels.js`): buildings, land use and natural areas only get an icon when they are also a point of interest.

## Texts

Wrap every text the user sees in `tr("...")`, both in Kotlin and in the MapCSS, and add it to `po/pt_BR.po`. A test fails when a text is missing from there. Pass values as arguments (`tr("Cannot merge: {0}", reason)`) and avoid single quotes, which `MessageFormat` treats as an escape character.

## Testing the style without opening JOSM

```sh
JOSM.exe render --input map.osm --style src/main/resources/idesque/idesque.mapcss --zoom 19 --bounds=... --output out.png
```

The command fails on syntax errors. It does not simulate selection, and it uses JOSM's regular renderer, so the smooth arrows do not show. To try the plugin without touching your own JOSM settings, run JOSM with `-Djosm.home=<some folder>`.

## Things to know about JOSM

### Style

- JOSM caches the style of each object, and the cache of a node depends only on the node's **own** selection state. So `way:selected > node` does not update when the way is selected; that is why the plugin draws those vertices.
- Only **one** `>` is allowed per selector. `relation > way > node` is a syntax error, and JOSM drops the whole rule without any sign on the map.
- A layer (`::casing` and so on) that does not exist yet cannot see classes set on `::*`: `!.A` is true. Create the layers before the classes.
- Mentioning `:selected` in a rule for each layer turns off the red of the selection; `way-direction-arrows: false` removes the arrows. Areas with `fill-color` turn red anyway; those with `fill-image` do not.
- Selected icons always get a red rectangle. For areas, `SmoothMapRenderer` removes it. For points, the style drops the icon on selection (keeping it in `idesque-icon`) and the plugin draws it.
- Node symbols in extra layers turn red on selection, even when `:selected` is mentioned.
- The text of a line uses the `z-index` of its own layer. Line names are in `::label` so that arrows and bridges do not cover them.
- `repeat-image` becomes an image a few pixels wide, rotated without smoothing and cut at bends.
- A node with a transparent symbol can still be clicked and highlighted.
- `prop("icon-image")` returns an icon reference, not the file name; take the name out of it with `regexp_match`.
- A positive `icon-offset-y` moves the icon down; a positive `text-offset-y` moves the text up.
- MapCSS regular expressions do not accept `\-`.
- `fill-extent` and transparent round symbols are expensive at far zoom levels.

### Plugin

- A style at `resource://` inside a plugin requires `Plugin-Early: true`; otherwise JOSM reads the styles before loading the plugin.
- With `Plugin-Early`, the plugin loads before the menu exists: add menu items only in `mapFrameInitialized`.
- The `bbox` that JOSM 19700 passes to `MapViewPaintable.paint` for temporary layers is empty. Use `mv.realBounds`.
- JOSM paints its highlight under the mouse once per layer of the line, and it saturates. The plugin turns off `draw.target-highlight` and paints the halo itself.
- Turning wireframe view off reactivates `StyledMapRenderer`; the plugin listens to `mappaint.renderer-class-name` to come back.
- Every map cursor goes through `mapView.cursorManager`. The `Cursor` only keeps the name of its base (`normal`, `crosshair`), so the plugin recognizes each one by the tool field that holds it.
- On Windows, Java cannot make partially transparent cursors: half-transparent pixels turn opaque, blended with black. That is why the cursors have no shadow.
- Consecutive moves of the same point are **one** `MoveCommand`. Connecting undoes it and takes its place, so that a single Ctrl+Z undoes everything.
- `MapImage.getImage` loads in the background; until then `getWidth()` returns -1.
- In `SelectAction`, double-clicking a **node** switches to drawing mode; on a line it does nothing.
- In automated tests, set `prefer.ipv6=false` in the preferences, or JOSM may restart on its own.
