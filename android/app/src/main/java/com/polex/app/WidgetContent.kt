package com.polex.app

import kotlin.math.ceil

/**
 * Widget display + fit arithmetic — the pure render logic (no Android
 * imports, so it is testable on the JVM without a device or Robolectric).
 *
 * [ServerWidget] applies it at render time for every offered placement
 * (1×1/2×1 on every launcher, plus 1×2/2×2 on short-row launchers — the
 * offer matrix, 40×40 dp floor and 190×80 dp caps, is declared in
 * `res/xml/polex_widget_info.xml`). The widget cannot read its own span
 * from the stable options API, so every rule here is pinned to the
 * tightest 1×1 cell and must hold at every offered size.
 *
 * Display settings (Settings → Widget, stored in [Prefs]; the settings
 * pane edits them and refreshes the widget on change):
 *  - grid columns: 1 (the default) = one row per server,
 *    2 = dot + name pairs per row;
 *  - server selection: `null` = all servers (the default), otherwise only
 *    the selected ids — stale ids are dropped silently, never rendered.
 *
 * Full list, no truncation: the grid renders EVERY server (no cell
 * budget, no "+N more" line). The render's Glance layouts keep the rows
 * inside the documented 10-child cap ([WIDGET_MAX_LAYOUT_CHILDREN] —
 * children beyond it are silently truncated from the widget output,
 * which would hide servers): rows that fit the root layout render
 * directly there ([widgetGridFitsRootLayout]); beyond that a nested grid
 * column carries them, split into 10-row group columns when the row
 * count itself exceeds the cap ([widgetGridRowGroups]) — so every
 * server renders at every offered size, and a host allocation too short
 * for the full list has its BOTTOM CLIPPED by the launcher (the hero and
 * the earliest servers stay visible: 4dp top padding + 18dp hero + one
 * 12dp row = 34dp ≤ the 40dp declared height floor), never a server
 * hidden behind an affordance.
 *
 * Full-name render (no ellipsis): the cell shows the name in FULL — the
 * font scales from the 10 sp base to the 6 sp floor against the cell's
 * pinned width budget, and a name that still overruns at the floor wraps
 * to its MEASURED line count ([NameMeasurer] seam — the production
 * implementation lays out the real text at sp→px, which carries the
 * device density AND the system font scale) and the row prices those line
 * boxes at the rendered size ([widgetCellRowHeightDp]).
 *
 * Short-cell fit: the vertical budget is the tightest host-reported
 * candidate allocation (API 31+ `OPTION_APPWIDGET_SIZES`, converted to dp
 * by [ServerWidget]) with the [WIDGET_HOST_BUDGET_DEFAULT_DP] fallback for
 * hosts that report none and for implausible reads below the 40 dp
 * declared height floor ([WIDGET_CELL_FLOOR_DP]). [widgetVerticalLayout]
 * fits the render into the budget: keep the full layout, otherwise drop
 * the secondary freshness line (the hero verdict and the server grid
 * carry the state) — the grid rows are NEVER dropped (the full list
 * renders, see above); when the compact layout still exceeds the budget
 * the launcher clips the bottom of the render.
 */

// ---------------------------------------------------------------------------
// Grid columns + server selection
// ---------------------------------------------------------------------------

/** Server grid: one column (one row per server) — the default. */
const val WIDGET_COLUMNS_1 = 1

/** Server grid: two columns (dot + name pairs per row). */
const val WIDGET_COLUMNS_2 = 2

/** Default grid layout: one row per server. */
const val WIDGET_COLUMNS_DEFAULT = WIDGET_COLUMNS_1

/** Clamps any persisted raw value into the supported modes (the default when out of range). */
fun normalizeWidgetColumns(raw: Int): Int =
    if (raw == WIDGET_COLUMNS_1 || raw == WIDGET_COLUMNS_2) raw else WIDGET_COLUMNS_DEFAULT

/**
 * Which servers the widget renders, given the live (status-cache) list and
 * the stored selection: `null` = all (the default), otherwise the live
 * servers whose id is in the selection, in live-list order (the backend's
 * server order), so a re-render after a re-add keeps the same position.
 * Stale ids — selected servers that no longer exist — are dropped
 * silently (filtering the LIVE list can never render a removed server),
 * so the widget never crashes on or renders a stale entry.
 */
fun resolveWidgetServers(live: List<SrvStatus>, selected: Set<Int>?): List<SrvStatus> =
    if (selected == null) live else live.filter { selected.contains(it.id) }

/**
 * Grid rows for the render — the FULL list (no cell budget, no
 * truncation): 1 column = one row per server, 2 columns = dot + name
 * pairs (rows of two). Every server renders; a host allocation too short
 * for the full list is clipped at the bottom by the launcher (see the
 * class KDoc) — never a "+N more" line.
 */
fun widgetGridRows(items: List<SrvStatus>, columns: Int): List<List<SrvStatus>> =
    if (normalizeWidgetColumns(columns) == WIDGET_COLUMNS_1) items.chunked(1) else items.chunked(2)

/**
 * The maximum number of child elements a Glance layout (a widget-mode
 * `Column`/`Row`) supports: the documented app-widget limit — any
 * children beyond it are TRUNCATED from the output (silently dropped,
 * which would hide servers). The full-list render therefore keeps every
 * layout inside this cap: [widgetGridFitsRootLayout] decides whether the
 * rows fit the root layout directly, and [widgetGridRowGroups] splits
 * the overflowing rows into nested 10-row group columns.
 */
const val WIDGET_MAX_LAYOUT_CHILDREN = 10

/**
 * Whether [rows] grid rows render directly in the widget's ROOT layout:
 * hero (1) + the optional secondary freshness line (1) + the rows must
 * be ≤ [WIDGET_MAX_LAYOUT_CHILDREN].
 */
fun widgetGridFitsRootLayout(rows: Int, freshness: Boolean): Boolean =
    1 + (if (freshness) 1 else 0) + rows <= WIDGET_MAX_LAYOUT_CHILDREN

/**
 * The [rows] split into groups of at most [WIDGET_MAX_LAYOUT_CHILDREN] —
 * the nested group columns of the wrapped grid (when the rows exceed the
 * root layout's cap): the grid wrapper column carries ≤10 group columns
 * and each group column ≤10 rows, so every row still renders for any
 * server count (up to 100 grid rows — 100 servers in 1 column, 200 in 2
 * columns — far beyond any home-lab inventory).
 */
fun widgetGridRowGroups(rows: List<List<SrvStatus>>): List<List<List<SrvStatus>>> =
    rows.chunked(WIDGET_MAX_LAYOUT_CHILDREN)

// ---------------------------------------------------------------------------
// Full-name render (no ellipsis) — the grid cell shows the server name in
// FULL: the font scales down from the 10 sp base to the 6 sp floor so the
// name fits the cell's width budget, and a name that still overruns the
// budget at the floor WRAPS to more lines, growing its row (the row prices
// the line boxes at the rendered size and the short-cell budget below
// prices the sum). The wrap decision is MEASURED, not modeled:
// [NameMeasurer] reports the name's REAL wrapped line count at its
// RENDERED font size and the budget width — the production implementation
// (see [ServerWidget]) lays out the real text (word-wrap, char-wrap for a
// token longer than the line) at sp→px, which carries the device density
// AND the system font scale — so a name the 0.6em font-fit model calls a
// single line (an enlarged font scale, a wider glyph run, word-boundary
// waste) measures its real lines, the font steps down until it fits the
// two-line wrapped row, and the row prices every measured line instead of
// clipping one; the JVM tests stub a deterministic word-pack measurer.
// The width budget is pinned to the tightest 1×1 cell width (A52 ≈89 dp —
// the same pin class as the vertical [WIDGET_HOST_BUDGET_DEFAULT_DP]): a
// span-agnostic fit, exactly like the vertical budget — the name that fits
// the 89 dp cell fits every wider placement (2×1, stretched cells).
// ---------------------------------------------------------------------------

/** Pinned tightest 1×1 cell WIDTH, dp (A52 ≈89 dp — same pin class as the vertical default budget). */
const val WIDGET_CELL_1X1_WIDTH_DP = 89

/** Widget root horizontal padding, dp (6dp left + 6dp right). */
const val WIDGET_H_PADDING_DP = 12

/** Dot glyph ("●", 8 sp) allocated width, dp. */
const val WIDGET_CELL_DOT_WIDTH_DP = 8

/** Dot-to-name spacer, dp. */
const val WIDGET_CELL_SPACER_DP = 3

/** Baseline name font, sp (the historical 10 sp grid-cell type). */
const val WIDGET_NAME_BASE_FONT_SP = 10

/** Name font scale floor, sp — a name that doesn't fit at the floor wraps instead of shrinking further. */
const val WIDGET_NAME_MIN_FONT_SP = 6

/**
 * The width budget (dp) a server name has in one grid cell — pinned to
 * the tightest 1×1 cell ([WIDGET_CELL_1X1_WIDTH_DP]): content width
 * 89 - 12 (horizontal padding); 1 column takes the whole content width,
 * 2 columns a half (floor); minus the dot + spacer (11dp). 1 column:
 * 66dp; 2 columns: 27dp.
 */
fun widgetNameWidthBudgetDp(columns: Int): Int {
    val content = WIDGET_CELL_1X1_WIDTH_DP - WIDGET_H_PADDING_DP
    val half = if (normalizeWidgetColumns(columns) == WIDGET_COLUMNS_1) content else content / 2
    return half - WIDGET_CELL_DOT_WIDTH_DP - WIDGET_CELL_SPACER_DP
}

/**
 * The REAL wrapped line count of a name — the seam the wrap decision
 * ([widgetNameFit]) goes through. Production (see [ServerWidget]) lays
 * out the real text at its RENDERED size (sp→px, which carries the device
 * density AND the system font scale) wrapped at [budgetDp] (word-wrap,
 * char-wrap for a token longer than the line) — the exact layout the
 * render draws; the JVM tests stub a deterministic word-pack model. A
 * measured WIDTH cannot express the space word boundaries waste (the real
 * count can exceed `ceil(width / budget)`), so the count itself is
 * measured, not derived from the width.
 */
fun interface NameMeasurer {
    /** The lines [name] wraps to, rendered at [fontSp] sp inside [budgetDp] dp of width. */
    fun lineCount(name: String, fontSp: Int, budgetDp: Int): Int
}

/**
 * The maximum lines a name row targets at the rendered size — the font
 * fit steps down (toward [WIDGET_NAME_MIN_FONT_SP]) while the measured
 * line count exceeds it, so a name fits the two-line wrapped row instead
 * of clipping a third line. The single physically-necessary exception:
 * a name that still exceeds it AT THE FLOOR keeps its full measured line
 * count — the row prices every line ([widgetCellRowHeightDp]) and the
 * short-cell fit prices the space — never a clip or an ellipsis.
 */
const val WIDGET_NAME_MAX_LINES = 2

/** The measured fit of the FULL name in its cell (no ellipsis). */
data class WidgetNameFit(
    /** The name font (sp) — see [widgetNameFit]. */
    val fontSp: Int,
    /** The real wrapped line count at the rendered size — see [widgetNameFit]. */
    val lines: Int,
)

/**
 * The font and the measured lines of the FULL name in its cell —
 * measured, not modeled:
 *
 *  - the font starts at the model fit — the largest font at which the
 *    name fits the width budget in the pinned 0.6em model (average
 *    character advance 0.6em), clamped to
 *    [WIDGET_NAME_MIN_FONT_SP, [WIDGET_NAME_BASE_FONT_SP]]: short names
 *    stay at the 10 sp base (the historical render), long names scale
 *    toward the 6 sp floor, where they wrap instead of shrinking
 *    further;
 *  - it then steps down (1 sp at a time, never below the floor) while
 *    the MEASURED line count ([measure]) at the rendered size exceeds
 *    [WIDGET_NAME_MAX_LINES] — a name the model calls a single line (an
 *    enlarged system font scale, a wider glyph run, word-boundary wrap)
 *    shrinks to fit the two-line wrapped row at the size the render
 *    actually draws, instead of clipping a third line at `maxLines`;
 *  - only a name that still exceeds [WIDGET_NAME_MAX_LINES] lines AT THE
 *    FLOOR keeps its full measured count (the documented exception): the
 *    row prices every line and the short-cell fit prices the space, so
 *    the name renders in full — never clipped or ellipsized.
 */
fun widgetNameFit(name: String, columns: Int, measure: NameMeasurer): WidgetNameFit {
    if (name.isEmpty()) return WidgetNameFit(WIDGET_NAME_BASE_FONT_SP, 1)
    val budget = widgetNameWidthBudgetDp(columns)
    var font = (100 * budget / (60 * name.length))
        .coerceIn(WIDGET_NAME_MIN_FONT_SP, WIDGET_NAME_BASE_FONT_SP)
    while (font > WIDGET_NAME_MIN_FONT_SP && measure.lineCount(name, font, budget) > WIDGET_NAME_MAX_LINES) {
        font--
    }
    return WidgetNameFit(font, measure.lineCount(name, font, budget))
}

/**
 * The allocated row height (dp) for a cell needing [lines] name lines at
 * [fontSp] sp, priced at the RENDERED size — [fontScale] (the system font
 * scale, which sp→px carries) multiplies the font, so the price is
 * exactly what the render draws at every font scale:
 *
 *  - a single-line row scales the pinned 12dp
 *    ([WIDGET_GRID_ROW_HEIGHT_DP] — the shipped row height, ≈1.2× the
 *    10 sp base at scale 1.0, where the glyph span and its descenders
 *    fit with the row centered) by the font scale;
 *  - a wrapped row prices its line boxes at the pinned 1.5× factor
 *    (Glance type's ≈1.4-1.5× line box) so every line stays visible:
 *    `ceil(1.5 × lines × font × scale)`.
 *
 * At the default scale 1.0 the prices are the pinned figures (12dp
 * single-line, `ceil(1.5 × lines × font)` wrapped).
 */
fun widgetCellRowHeightDp(lines: Int, fontSp: Int, fontScale: Float): Int =
    if (lines <= 1) ceil(WIDGET_GRID_ROW_HEIGHT_DP * fontScale.toDouble()).toInt()
    else ceil(1.5 * lines * fontSp * fontScale.toDouble()).toInt()

/**
 * The pinned per-row heights (dp) of the full grid [rows] (see
 * [widgetGridRows]) — per row, the tallest cell (a
 * two-column row is two cells with possibly different fonts/wrap),
 * priced at the rendered size ([fontScale], see
 * [widgetCellRowHeightDp]): the input to the short-cell budget
 * arithmetic (a wrapped row prices more than the uniform 12dp pin).
 */
fun widgetRowHeightsDp(
    rows: List<List<SrvStatus>>,
    columns: Int,
    fontScale: Float,
    measure: NameMeasurer,
): List<Int> =
    rows.map { row ->
        row.maxOf { s ->
            val fit = widgetNameFit(s.name, columns, measure)
            widgetCellRowHeightDp(fit.lines, fit.fontSp, fontScale)
        }
    }

// ---------------------------------------------------------------------------
// Short-cell vertical fit (the 1-row placement every launcher can make
// with the 40dp declared height floor — see polex_widget_info.xml).
//
// The budget is the tightest of the HOST-REPORTED CANDIDATE allocations:
// launchers on API 31+ push them into the stable widget options
// (`OPTION_APPWIDGET_SIZES`, a list of px sizes, delivered via
// `updateAppWidgetOptions` / `onAppWidgetOptionsChanged`) — [ServerWidget]
// converts them to dp and takes the minimum. Hosts that don't report an
// allocation (pre-API 31, or a host that doesn't push sizes) fall back to
// [WIDGET_HOST_BUDGET_DEFAULT_DP] — as do implausible reads below the
// widget's declared 40dp height floor ([WIDGET_CELL_FLOOR_DP]): a
// launcher cannot allocate a widget below its declared minimum, so a
// sub-floor read is rejected rather than trusted (the S26 Ultra collapse:
// a sub-48dp allocation drove the pre-guard fit to the hero-only render —
// "N/M UP" + "+N more" with zero server rows).
// ---------------------------------------------------------------------------

/** Hero row ("N/M UP") allocated height, dp — shared by the render and the budget checks below. */
const val WIDGET_HERO_HEIGHT_DP = 18

/** Secondary data-freshness line ("updated HH:mm") allocated height, dp. */
const val WIDGET_FRESHNESS_HEIGHT_DP = 10

/** One server-grid row allocated height, dp, at the default font scale — [widgetCellRowHeightDp] scales the pin by the system font scale for single-line rows. */
const val WIDGET_GRID_ROW_HEIGHT_DP = 12

/** Widget root vertical padding, dp (4dp top + 4dp bottom). */
const val WIDGET_VERTICAL_PADDING_DP = 8

/**
 * The widget's DECLARED height floor, dp (`minHeight` / `minResizeHeight`
 * in `res/xml/polex_widget_info.xml`): a launcher cannot allocate a
 * widget below its declared minimum, so any reported allocation below
 * this floor is implausible — [widgetBudgetDp] rejects it (89 dp default
 * budget).
 */
const val WIDGET_CELL_FLOOR_DP = 40

/**
 * Allocated height (dp) of a render with the given per-row grid heights
 * and the optional secondary [freshness] line — the pinned arithmetic the
 * budgets below are checked against:
 *
 *   18 (hero) + [10 (freshness)] + Σ rowHeights + 8 (padding)
 *
 * A single-line name row is the pinned 12dp ([WIDGET_GRID_ROW_HEIGHT_DP]);
 * a wrapped name row is its line-box price ([widgetCellRowHeightDp]) —
 * both priced at the rendered size (the system font scale included), so
 * the figures are the default-scale (1.0) pins: e.g. the six-server
 * live-inventory in the two-column shape (3 rows, two wrapped at 18dp,
 * freshness) is 84 dp, against the 89 dp default budget
 * ([WIDGET_HOST_BUDGET_DEFAULT_DP]).
 * At the 40 dp declared cell floor ([WIDGET_CELL_FLOOR_DP]) the
 * non-optional parts — 18 + one row + 8 — always fit, so the hero and
 * at least one server row are visible at every legal allocation even
 * when the full list exceeds the allocation (the launcher clips the
 * bottom; see [widgetVerticalLayout]).
 */
fun widgetLayoutHeightDp(rowHeights: List<Int>, freshness: Boolean): Int =
    WIDGET_HERO_HEIGHT_DP +
        (if (freshness) WIDGET_FRESHNESS_HEIGHT_DP else 0) +
        rowHeights.sum() +
        WIDGET_VERTICAL_PADDING_DP

/**
 * Vertical budget (dp) for every host that does NOT report its
 * allocation (pre-API 31 hosts, or a host that never pushes
 * `OPTION_APPWIDGET_SIZES`). 89 dp is the tightest historically measured
 * 1×1 cell (A52; the Pixel 7 Pro's AOSP launcher measures ≈116 dp). What
 * fits in it is shape-dependent (the pinned default-scale arithmetic of
 * [widgetLayoutHeightDp]):
 *  - two columns (3 rows for the six-server live inventory, worst case
 *    84 dp): the full layout fits — such hosts keep the unchanged
 *    full-layout render, never a clip;
 *  - one column (the default; 6 rows for the six-server live inventory,
 *    108 dp full / 98 dp compact at uniform row heights): inventories
 *    past 4 rows render compact (the freshness line dropped), and the
 *    compact shape exceeds the budget from six uniform rows — six rows
 *    clip their 9 dp bottom excess, a wrapped 18 dp row bringing the
 *    clip one row earlier (five rows with one wrapped row already
 *    exceed it): the launcher clips the bottom on the ≈89 dp physical
 *    cell (the hero and the earliest rows stay visible; the ≈116 dp
 *    Pixel-class cell holds the 98 dp uniform render whole). A
 *    reporting host's ≥108 dp allocation keeps the uniform full layout
 *    (wrapped rows price above it).
 */
const val WIDGET_HOST_BUDGET_DEFAULT_DP = 89

/**
 * The vertical budget (dp) for a render, from the tightest
 * host-reported candidate allocation ([allocatedHeightDp] — the smallest
 * reported allocation in dp, see [ServerWidget]'s budget read from
 * `OPTION_APPWIDGET_SIZES`). A missing allocation (the host didn't
 * report one) falls back to [WIDGET_HOST_BUDGET_DEFAULT_DP]; so does any
 * allocation BELOW the widget's declared 40 dp height floor
 * ([WIDGET_CELL_FLOOR_DP]) — the implausible-read guard: a launcher
 * cannot allocate a widget below its declared minimum, so a sub-floor
 * read is rejected rather than trusted. (A host that reports the 40 dp
 * declared minimum itself is AT the floor, not below it: the 40 dp read
 * is legal, and the fit rules keep the hero and the earliest server rows
 * visible at it — [widgetVerticalLayout].)
 */
fun widgetBudgetDp(allocatedHeightDp: Int?): Int =
    allocatedHeightDp?.takeIf { it >= WIDGET_CELL_FLOOR_DP } ?: WIDGET_HOST_BUDGET_DEFAULT_DP

/**
 * The vertical layout decided per render against the host's vertical
 * budget ([widgetBudgetDp]). The render is span-agnostic (the widget
 * cannot read its own span from the stable options API), so the whole
 * render — hero + [showFreshness] line + the full grid — must fit that
 * tightest candidate. Rules:
 *
 *  1. the FULL layout (the secondary freshness line kept) when it fits
 *     the budget — at the 89 dp default budget, at the pinned uniform
 *     12 dp row price, that holds the two-column six-server worst case
 *     (84 dp) and one-column inventories up to 4 rows (a 4-row
 *     inventory with one wrapped 18 dp row prices 90 dp and renders
 *     compact); past 4 rows one-column inventories render compact
 *     there, clipping the bottom from six uniform rows (98 dp; a
 *     wrapped 18 dp row brings the clip to five rows — 92 dp);
 *  2. otherwise the COMPACT layout — the secondary freshness line is
 *     dropped; it is the secondary line (the hero verdict and the server
 *     grid carry the state), so dropping it loses the least.
 *
 * The grid rows are NEVER dropped — the full list always renders (see
 * the class KDoc): [gridRows] is always the full row count, and when the
 * compact layout still exceeds the budget (a host allocation too short
 * for the full list) the launcher CLIPS the bottom of the render: the
 * non-optional parts — 4dp top padding + 18 + one 12dp row = 34 dp —
 * always fit the 40 dp declared floor, so the hero and at least one
 * server row stay visible at every legal allocation. [allocatedHeightDp]
 * is the pinned height of the chosen shape, which may exceed [budgetDp]
 * in that case (the excess is what the launcher clips).
 *
 * [rowHeights] is the pinned per-row heights of the full grid
 * ([widgetRowHeightsDp]).
 */
data class WidgetVerticalLayout(
    /** The server-grid rows to render — always the FULL row count (no truncation). */
    val gridRows: Int,
    /** Whether the secondary data-freshness line is rendered. */
    val showFreshness: Boolean,
    /** The allocated total height of the render, dp (see [widgetLayoutHeightDp]); may exceed the budget when the compact layout doesn't fit (the launcher clips the bottom). */
    val allocatedHeightDp: Int,
)

/** The decision for [widgetVerticalLayout] — see its KDoc for the rules. */
fun widgetVerticalLayout(rowHeights: List<Int>, budgetDp: Int): WidgetVerticalLayout {
    val full = widgetLayoutHeightDp(rowHeights, freshness = true)
    if (full <= budgetDp) return WidgetVerticalLayout(rowHeights.size, true, full)
    return WidgetVerticalLayout(rowHeights.size, false, widgetLayoutHeightDp(rowHeights, freshness = false))
}
