# The product identity folder

`PRODUCT-IDENTITY` 0.4 (STRMOB-0167, 2026-11-21; the vector master STRMOB-0193, 2026-11-23). The one picture of the
product, the same in the store, on the device, on the site, in the help and in the README.

- **Master (vector):** `master/mark.svg` - the vector master of StreamsPlayer for Windows
  (`assets/identity/master/mark.svg` there, STRWIN-0301), copied byte for byte (owner, 2026-11-19: the product symbol
  is the Windows one, copied, never redrawn here) and pinned by SHA-256 in `tools/store/brand-mark.ps1`. Declared as
  `master.svg` in `identity-manifest.json`. One rounded rectangle - the navy plate, whose fill `#092749` is the
  declared background - and the paths of the mark: the mint sound wave and the white play triangle. A new Windows
  master is taken by copying the file again and updating the pinned hash; it is a source, never edited here.
- **Mono form:** `master/mark-mono.svg` - the declared derived form (section 2), written by the generator from the
  master: every shape but the plate, its path data as the master writes it, in one tone (`currentColor`), framed in
  a square around the mark with a margin of 1/24 a side. Never edited by hand. The notification small icon and the
  About header show it as 24 dp vector drawables, and the system renders it as an alpha silhouette.
- **Generator:** `pwsh -NoProfile -File tools/identity/build-identity.ps1` - the one command that writes every
  rendition and this folder's manifest; `-Check` proves a rerun changes no byte. It runs the three existing store
  scripts (launcher foregrounds, watch face assets, listing graphics), cuts the favicon ICO, the help head and the
  256 px head picture from the master, writes the master's bytes as the SVG favicon of the site (rule 37), the mono
  SVG, the two notification drawables and the launcher background colour of phone and wear (the plate colour), and
  copies the glyphs below into the help image folder. `tools/store/brand-mark.ps1` reads the master for all of them:
  it draws the subset the master uses (one `rect`; `path` with the commands M L H V C Z; flat `#RRGGBB` fills) and
  stops, naming the part, on anything else.
- **Glyphs:** `glyphs/<vocabulary id>.svg` - vendored copies of the `ICON-SET` catalog drawings
  (`P:\Contracts\iconography\glyphs\`, copied by file, never redrawn), each pinned by SHA-256 in
  `tools/identity/build-identity.ps1` and shown beside an element's name on the help pages
  (`CONTEXT-HELP` 0.6 item R). A glyph is vocabulary artwork (`ICON-SET`), not a rendition of the master.
- **Manifest:** `identity-manifest.json` - written by the generator, never by hand; the reference checker
  (`P:\Contracts\product-identity\reference\Test-ProductIdentity.ps1 -RepoRoot .`) reads it.

Licence for every picture here: the product's own (MIT), the owner's work. The watch face's capture-derived assets
are recorded in the manifest as `other.` rows with their source; the help screenshots are script captures named in
the help generator's documentation (`CONTEXT-HELP` rule 14, `PRODUCT-IDENTITY` rule 16).
