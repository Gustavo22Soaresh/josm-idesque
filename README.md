# iDesque

A [JOSM](https://josm.openstreetmap.de) plugin that makes the map look and feel like the [iD editor](https://github.com/openstreetmap/iD).

> [!WARNING]
> **This plugin is in testing.** Expect bugs and changes between versions. It changes how you select, drag and connect objects, so review your edits before uploading them to OpenStreetMap, and please report anything odd in the issues.

![JOSM with iDesque: roads, shops with pins, a selected school with iD's red halo and two cameras with direction cones, over aerial imagery](docs/screenshot.webp)

*Map data © [OpenStreetMap contributors](https://www.openstreetmap.org/copyright). Aerial imagery © Microsoft Bing.*

iDesque is an independent project. It is not affiliated with the iD or JOSM projects.

## Features

### Look

- **Complete iD style:** colors, widths, dashes, area textures, direction arrows, pins with preset icons, and labels. The style is bundled with the plugin; there is nothing else to install.
- **Fewer points on screen:** only tagged points, line ends and connections between ways are shown. The others appear on the way or area that is selected or under the mouse. A standalone point without tags is a white pin.
- **Directions:** up close, cameras, benches, signs, traffic signals and anything else with a direction get iD's cone, pointing to where they face. It reads `direction` and tags such as `camera:direction`, as degrees (`90`), cardinal points (`NW`) or relative to the way (`forward`, `backward`), as well as `side`.
- **iD's halo** behind lines, areas, points and icons under the mouse or selected, instead of JOSM's red lines, arrows and boxes. Members of the selected relation are highlighted in yellow.
- **Smooth arrows and triangles** on lines, drawn as vectors.
- **Adwaita cursors**, from GNOME, in the map tools.

### Editing

| Action | What it does |
|---|---|
| Click anywhere on a pin | Selects the point, from the head of the pin to its tip. Also works with the delete tool. |
| Double-click a line | Adds a point there, shared by all the ways that have that segment. |
| Shift + drag | Draws a freehand area and adds what is inside to the selection. Without Shift, you still get JOSM's rectangle. |
| Drag a point close to another point or line | Snaps to it and connects on release. Hold Alt to avoid connecting. |
| C with areas selected | Merges them into a multipolygon: inner areas become holes and the outer area's tags move to the relation. |
| C with a point and a line or area selected | Merges the point into it: the tags and relations move to the line or area. A point already in OSM becomes one of its nodes, to keep its history. If a tag has different values, you choose which one to keep. |
| M or right-click with any of these selected | Opens a menu with the same option. |

These work with the select tool. Areas that cross, share a side or have conflicting tags are refused with a message. With any other selection, C and M keep their usual JOSM behavior.

## How it differs from other iD-like styles

JOSM already has good map paint styles inspired by iD: [iD](https://josm.openstreetmap.de/wiki/Styles/iD), by Leif Rasmussen; [Better-iD](https://github.com/Maerek/Better-iD), by Maerek, based on it; and [Better JOSM](https://github.com/Yukiroshi/Clean-JOSM), by Yukiro. They are styles only, so they can change how the map is drawn but not how it behaves. iDesque is a plugin with a style inside, so it can do both.

| | iDesque | iD and Better-iD | Better JOSM |
|---|---|---|---|
| **What it is** | Plugin with its own style | Style | Style |
| **Where the look comes from** | Generated from iD's source code and presets | Written by hand, with iD's colors for roads | Written by hand, with its own colors |
| **Icons** | iD's, in pins and circles | Mostly JOSM's | JOSM's and others |
| **Points in the middle of lines, up close** | Hidden until the line is selected or under the mouse | Always shown | Always shown |
| **Selection and mouse highlight** | iD's halo | JOSM's | JOSM's |
| **Direction cones** | Yes | No | Yes |
| **Editing** | Freehand selection, connecting by dragging, merging areas and points | Not changed | Not changed |
| **Cursors** | Adwaita | JOSM's | JOSM's |
| **Speed limits on the map** | No | On traffic signs | On ways |
| **Warnings on the map** | No | `fixme` and `note` tags | Several checks, can be turned off |

**Which one to choose?** Use iDesque if you want JOSM to feel like iD. Use one of the others if you only want a different look, prefer not to install a plugin still in testing, or need speed limits and warnings on the map.

*Compared in December 2026 with iD 0.104, Better-iD 1.0 and Better JOSM 1.2. If something is wrong or out of date, please open an issue.*

## Installing

Requires JOSM 19700 or later and Java 17 or later. Download `idesque.jar` from the [releases page](https://github.com/Gustavo22Soaresh/josm-idesque/releases), or [build the plugin](#building) yourself.

1. Close JOSM.
2. Copy `idesque.jar` to the JOSM plugins folder:
   - Windows: `%APPDATA%\JOSM\plugins`
   - Linux: `~/.local/share/JOSM/plugins`
   - macOS: `~/Library/JOSM/plugins`
3. Open JOSM, check **idesque** in *Preferences > Plugins* and restart if asked to.

If you used the earlier version of this plugin, called **temaid**, uncheck it and delete `temaid.jar`. The two must not run together.

### What changes in your JOSM

The first time it runs, the plugin:

- activates the **iDesque** map paint style and deactivates the others, without removing them from the list;
- turns off JOSM's own highlight under the mouse (`draw.target-highlight`), which would paint red over the halo;
- turns off virtual nodes, the small yellow crosses in the middle of segments (`mappaint.node.virtual-size`).

It does this only once. After that, whatever you choose in the preferences is respected. These settings are not restored when the plugin is removed: turn them back on in the preferences.

## Options

| Where | Option |
|---|---|
| Map paint style settings | **Fill only the border of areas, as in iD** |
| Tools menu | **Connect points when dragging** (`idesque.dragconnect`) |
| Advanced preferences | `idesque.vertices.hover`: set to `false` to show the other points only on selection |
| Advanced preferences | `idesque.cursors`: set to `false` to go back to JOSM's cursors (requires a restart) |

## Known limitations

- Icons of presets that iD limits to certain countries are only included for Brazil.
- iD only edits up close. At far zoom levels the lines are thinner than iD's, to keep the map readable.
- The lasso and the cursors rely on JOSM internals. If a JOSM update changes them, those features fall back to JOSM's own.

## Building

You need a JDK 17 or later, with `JAVA_HOME` pointing to it. In this folder:

```sh
./gradlew build
```

This runs the tests and creates `build/libs/idesque.jar`. See [docs/DEVELOPMENT.md](docs/DEVELOPMENT.md) for how the code is organized and how to regenerate the style when iD changes.

## Translating

The plugin follows the language set in JOSM. It is available in **English** and **Portuguese**.

To add a language, copy [`po/pt_BR.po`](po/pt_BR.po) to `po/<language>.po`, using JOSM's code for it (`de`, `fr`, `es`), and translate the `msgstr` lines. The build picks it up on its own. Write `’` instead of `'`, which JOSM treats as a special character.

## License

Copyright © 2026 Gustavo Soares

iDesque is free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either [version 2](LICENSE) of the License, or (at your option) any later version. This is the same license as JOSM. It comes with no warranty.

The parts that come from other projects keep their own licenses, listed in [THIRD-PARTY-NOTICES.md](THIRD-PARTY-NOTICES.md). Some of them are only compatible with version 3 of the GPL, so the compiled `idesque.jar`, which includes them, is distributed under [version 3](https://www.gnu.org/licenses/gpl-3.0.html) or later.
