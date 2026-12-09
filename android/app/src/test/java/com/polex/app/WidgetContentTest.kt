package com.polex.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Widget display settings — the render logic (WidgetContent.kt) the widget
 * applies at every offered placement (1×1/2×1 everywhere, plus 1×2/2×2 on
 * short-row launchers):
 *
 *  - column modes: 1 column (default) = one row per server, 2 columns =
 *    dot + name pairs per row; the grid renders the FULL server list — no
 *    cell budget, no "+N more" overflow count (that truncation is gone);
 *  - the Glance 10-child layout cap (children beyond it are silently
 *    truncated from the widget output — which would hide servers): the
 *    rows render directly in the root layout only while hero +
 *    [freshness] + rows ≤ 10 ([widgetGridFitsRootLayout]); beyond that a
 *    nested grid column carries them, split into 10-row group columns
 *    when the row count itself exceeds the cap ([widgetGridRowGroups]);
 *  - short-cell fit: the per-render vertical layout against the host's
 *    vertical budget — the full layout when it fits, the compact layout
 *    (secondary freshness line dropped) when it doesn't; the grid rows
 *    are NEVER dropped (the full list always renders) — a host allocation
 *    too short for the full list is clipped at the bottom by the launcher
 *    (the 34dp non-optional parts — 4dp top padding + 18dp hero + one
 *    12dp row — fit the 40 dp declared cell floor, so the hero and at
 *    least one server row stay visible at every legal allocation); the
 *    budget itself is the host-reported allocation (OPTION_APPWIDGET_SIZES,
 *    API 31+) with the IMPLAUSIBLE-READ GUARD (a launcher cannot allocate
 *    below the widget's declared 40 dp floor, so a sub-floor read is
 *    rejected) and the 89 dp default fallback when the host reports
 *    none;
 *  - full-name render (no ellipsis): the cell's name font scales from the
 *    10 sp base to the 6 sp floor against the pinned cell width budget
 *    (89dp tightest 1×1: 66dp one column, 27dp two columns), and the wrap
 *    line count is the name's REAL wrapped count at the rendered font
 *    size — the tests inject a deterministic word-pack [NameMeasurer]
 *    stub (the production render lays out the real text with StaticLayout
 *    word-wrap at the budget width, sp→px carrying the system font scale,
 *    so a wider glyph run, an enlarged font scale, or word-boundary waste
 *    wraps into the priced lines instead of clipping — and the font steps
 *    down while the measured count exceeds the two-line wrapped row) —
 *    and the rows price their line boxes at the rendered size (font ×
 *    font scale) into the budget arithmetic (the six-server
 *    live-inventory worst case in the two-column shape is 84 dp at the
 *    default scale and the 89 dp default budget — in the one-column
 *    shape it is six rows: 108 dp full / 98 dp compact at uniform row
 *    heights);
 *  - server selection: `null` = all servers (the default), an explicit set
 *    = only those, in live-list order;
 *  - stale-selection handling: ids of removed servers are dropped silently
 *    — never rendered, never a crash (the widget filters the LIVE list).
 */
class WidgetContentTest {

    private fun srv(id: Int, online: Boolean = true, name: String = "s$id"): SrvStatus =
        SrvStatus(
            id = id,
            name = name,
            ip = "10.0.0.$id",
            mac = "",
            port = 22,
            check = "tcp",
            sshUser = "",
            sshKeyPath = "",
            sshPassword = "",
            poweroffCommand = "",
            online = online,
            latencyMs = 1L,
            lastChecked = "",
            lastWolAt = "",
            lastShutdownAt = "",
        )

    /**
     * The deterministic JVM stand-in for the production measurement: a
     * word-pack model — words pack greedily into lines of `floor(budget /
     * (advance × font × scale))` chars, and a token longer than the line
     * wraps character by character — the same wrap the render's TextView
     * performs (word-wrap, char-wrap). [advanceEm] is the average char
     * advance in hundredths of an em (60 = the pinned 0.6em model),
     * [scale] the system font scale baked into the rendered size.
     */
    private fun wordPackMeasure(advanceEm: Int, scale: Double = 1.0): NameMeasurer =
        NameMeasurer { name, font, budget ->
            val perLine = (budget / (advanceEm / 100.0 * font * scale)).toInt().coerceAtLeast(1)
            var lines = 1
            var used = 0
            for (word in name.split(' ')) {
                when {
                    word.isEmpty() -> Unit
                    word.length > perLine -> {
                        if (used > 0) lines++
                        lines += (word.length - 1) / perLine
                        used = word.length % perLine
                    }
                    used == 0 -> { used = word.length }
                    used + 1 + word.length <= perLine -> { used += 1 + word.length }
                    else -> { lines++; used = word.length }
                }
            }
            lines
        }

    /** The pinned 0.6em advance at the default font scale. */
    private val modelMeasure: NameMeasurer = wordPackMeasure(60)

    /** A wider-glyph render at the default scale: 0.63em advance (the wide-glyph case the 0.6em font-fit model underestimates). */
    private val wideGlyphMeasure: NameMeasurer = wordPackMeasure(63)

    /** A default-glyph render at a 1.3× system font scale (0.6 × 1.3 = 0.78em advance). */
    private val fontScale13Measure: NameMeasurer = wordPackMeasure(60, scale = 1.3)

    /**
     * The documented TIGHT short-row case, dp — the Samsung S26 Ultra's
     * One UI launcher row pitch (under 80 dp), pinned conservatively
     * against the 64 dp tightest documented short row. The production
     * budget is the host-reported allocation ([widgetBudgetDp]); this pin
     * is the worst case the fit rules are checked against in the tests
     * and the `polex_widget_info.xml` metadata comment.
     */
    private val WIDGET_HOST_BUDGET_SHORT_DP = 64

    /** The uniform 12dp per-row heights ([WIDGET_GRID_ROW_HEIGHT_DP] per row). */
    private fun uniformRows(gridRows: Int): List<Int> = List(gridRows) { WIDGET_GRID_ROW_HEIGHT_DP }

    /** The pinned full-layout height for [rows] uniform rows: 18 hero + 10 freshness + 12/row + 8 padding. */
    private fun fullUniformDp(rows: Int): Int = WIDGET_HERO_HEIGHT_DP + WIDGET_FRESHNESS_HEIGHT_DP + rows * WIDGET_GRID_ROW_HEIGHT_DP + WIDGET_VERTICAL_PADDING_DP

    /** The pinned compact-layout height for [rows] uniform rows (no freshness line): 18 hero + 12/row + 8 padding. */
    private fun compactUniformDp(rows: Int): Int = WIDGET_HERO_HEIGHT_DP + rows * WIDGET_GRID_ROW_HEIGHT_DP + WIDGET_VERTICAL_PADDING_DP

    /**
     * The non-optional parts of any render, dp — 4dp top padding + the
     * 18dp hero + one uniform 12dp grid row: this always fits the 40dp
     * declared cell floor, so the hero and at least one server row are
     * visible at every legal allocation even when the full list exceeds
     * the allocation (the launcher clips the bottom).
     */
    private val TOP_VISIBLE_PARTS_DP = 34

    // --- column modes ---

    @Test
    fun normalizeClampsToTheSupportedModes() {
        assertEquals(WIDGET_COLUMNS_1, normalizeWidgetColumns(WIDGET_COLUMNS_1))
        assertEquals(WIDGET_COLUMNS_2, normalizeWidgetColumns(WIDGET_COLUMNS_2))
        // Anything else (a corrupted/corruptable stored value) falls back
        // to the one-column default rather than an unknown mode.
        assertEquals(WIDGET_COLUMNS_1, normalizeWidgetColumns(0))
        assertEquals(WIDGET_COLUMNS_1, normalizeWidgetColumns(3))
        assertEquals(WIDGET_COLUMNS_1, normalizeWidgetColumns(-1))
    }

    @Test
    fun defaultLayoutIsOneColumn() {
        assertEquals(WIDGET_COLUMNS_1, WIDGET_COLUMNS_DEFAULT)
    }

    @Test
    fun gridRowsAreTheFullListInBothModes() {
        // No cell budget, no truncation: every server becomes a row
        // (1 column) or pairs up into rows (2 columns — an odd count
        // keeps a trailing single cell).
        val live = (1..9).map { srv(it) }
        val one = widgetGridRows(live, WIDGET_COLUMNS_1)
        assertEquals(9, one.size)
        assertEquals(live.map { it.id }, one.map { row -> row.single().id })
        val two = widgetGridRows(live, WIDGET_COLUMNS_2)
        assertEquals(5, two.size)
        assertEquals(listOf(1, 2), two[0].map { it.id })
        assertEquals(listOf(7, 8), two[3].map { it.id })
        // An odd count in 2 columns keeps a trailing single cell.
        assertEquals(1, two.last().size)
        assertEquals(9, two.last().single().id)
        // Nothing dropped in either mode.
        assertEquals(9, one.sumOf { it.size })
        assertEquals(9, two.sumOf { it.size })
        // An empty list is an empty grid (the "no data" render).
        assertEquals(0, widgetGridRows(emptyList(), WIDGET_COLUMNS_1).size)
        assertEquals(0, widgetGridRows(emptyList(), WIDGET_COLUMNS_2).size)
    }

    // --- Glance 10-child layout cap (children beyond it are silently
    // truncated from the widget output — which would hide servers) ---

    @Test
    fun theLayoutChildCapIsPinned() {
        // The documented app-widget limit: a Glance Column/Row supports up
        // to 10 children; the render keeps every layout inside it.
        assertEquals(10, WIDGET_MAX_LAYOUT_CHILDREN)
    }

    @Test
    fun rowsFitTheRootLayoutDirectlyWhileTheCapHolds() {
        // Hero (1) + the optional freshness line (1) + rows ≤ 10: so up
        // to 9 rows fit without the freshness line, up to 8 with it.
        for (rows in 0..(WIDGET_MAX_LAYOUT_CHILDREN - 1)) {
            assertTrue(
                "$rows rows without the freshness line fit the root layout",
                widgetGridFitsRootLayout(rows, freshness = false),
            )
        }
        for (rows in 0..(WIDGET_MAX_LAYOUT_CHILDREN - 2)) {
            assertTrue(
                "$rows rows with the freshness line fit the root layout",
                widgetGridFitsRootLayout(rows, freshness = true),
            )
        }
        // The edges: 10 rows without the line would be the 11th child, and
        // 10 rows with the line the 12th.
        assertFalse(widgetGridFitsRootLayout(WIDGET_MAX_LAYOUT_CHILDREN, freshness = false))
        assertFalse(widgetGridFitsRootLayout(WIDGET_MAX_LAYOUT_CHILDREN, freshness = true))
        assertFalse(widgetGridFitsRootLayout(WIDGET_MAX_LAYOUT_CHILDREN + 1, freshness = false))
    }

    @Test
    fun rowGroupsChunkAtTheLayoutChildCap() {
        // ≤10 rows: a single group (the wrapped grid renders them directly
        // inside the grid wrapper column).
        val single = widgetGridRowGroups(List(9) { listOf(srv(it + 1)) })
        assertEquals(1, single.size)
        assertEquals(9, single[0].size)
        // 10 rows: still one group (exactly at the cap).
        assertEquals(1, widgetGridRowGroups(List(10) { listOf(srv(it + 1)) }).size)
        // 12 rows: 10 + 2.
        val twelve = widgetGridRowGroups(List(12) { listOf(srv(it + 1)) })
        assertEquals(listOf(10, 2), twelve.map { it.size })
        // 100 rows: 10 groups of 10 (the wrapper's own cap — every row
        // renders; 100 grid rows = 100 servers in 1 column / 200 in 2).
        val hundred = widgetGridRowGroups(List(100) { listOf(srv(it + 1)) })
        assertEquals(10, hundred.size)
        assertEquals(List(10) { 10 }, hundred.map { it.size })
        // The groups are consecutive slices of the rows (order kept — the
        // render prices the group's rows with the GLOBAL row heights).
        val rows = List(12) { i -> listOf(srv(i + 1)) }
        val groups = widgetGridRowGroups(rows)
        assertEquals(rows.subList(0, 10), groups[0])
        assertEquals(rows.subList(10, 12), groups[1])
        // Empty grid: no groups.
        assertEquals(0, widgetGridRowGroups(emptyList()).size)
    }

    // --- short-cell (compact) vertical layout ---

    @Test
    fun layoutHeightArithmeticIsPinnedPerComponent() {
        // 18 hero + [10 freshness] + 12/row + 8 padding (uniform 12dp
        // rows).
        assertEquals(72, widgetLayoutHeightDp(uniformRows(3), true))  // full, 3 rows
        assertEquals(62, widgetLayoutHeightDp(uniformRows(3), false)) // compact, 3 rows
        assertEquals(50, widgetLayoutHeightDp(uniformRows(2), false))
        assertEquals(48, widgetLayoutHeightDp(uniformRows(1), true))
        assertEquals(38, widgetLayoutHeightDp(uniformRows(1), false))
        assertEquals(26, widgetLayoutHeightDp(uniformRows(0), false)) // hero + padding only
        // The per-row-height form prices wrapped rows the same way
        // (18 + [10] + Σrows + 8): the six-server live-inventory shape
        // (18/12/18 — two wrapped rows) is 84dp full / 74dp compact.
        assertEquals(84, widgetLayoutHeightDp(listOf(18, 12, 18), true))
        assertEquals(74, widgetLayoutHeightDp(listOf(18, 12, 18), false))
        // uniformRows is the uniform 12dp per-row form (12 × rows).
        assertEquals(
            widgetLayoutHeightDp(listOf(12, 12, 12), true),
            widgetLayoutHeightDp(uniformRows(3), true),
        )
    }

    // --- full list, no truncation: the compact layout keeps every row ---

    @Test
    fun theFitDecisionNeverDropsGridRows() {
        // Every shape, every budget: the layout renders ALL rows (the
        // "+N more" row-drop is gone). The allocation either holds the
        // chosen shape (allocatedHeightDp ≤ budget) or the compact shape
        // exceeds it — the launcher then clips the bottom of the render
        // (allocatedHeightDp reports the pinned compact height).
        for (budget in 40..160) {
            for (rows in 1..12) {
                val layout = widgetVerticalLayout(uniformRows(rows), budget)
                assertEquals("$budget dp / $rows rows: all rows render", rows, layout.gridRows)
                val full = fullUniformDp(rows)
                val compact = compactUniformDp(rows)
                if (full <= budget) {
                    assertTrue("$budget dp: full layout keeps the freshness line", layout.showFreshness)
                    assertEquals(full, layout.allocatedHeightDp)
                } else if (compact <= budget) {
                    assertFalse(layout.showFreshness)
                    assertEquals(compact, layout.allocatedHeightDp)
                } else {
                    // Clipped: all rows render, the compact height exceeds
                    // the allocation, and the top-visible parts fit it.
                    assertFalse(layout.showFreshness)
                    assertEquals(compact, layout.allocatedHeightDp)
                    assertTrue(
                        "$budget dp: the $TOP_VISIBLE_PARTS_DP dp non-optional parts fit the allocation",
                        TOP_VISIBLE_PARTS_DP <= budget,
                    )
                }
            }
        }
        // The empty grid (no servers — the "no data" render) keeps fitting
        // every allocation.
        for (budget in 40..160) {
            val layout = widgetVerticalLayout(uniformRows(0), budget)
            assertEquals(0, layout.gridRows)
            assertTrue("$budget dp: empty render exceeds the allocation", layout.allocatedHeightDp <= budget)
        }
    }

    @Test
    fun shortBudgetDropsOnlyTheFreshnessLineAndKeepsEveryRow() {
        // 3 rows at the 64 dp tight case: full 72 dp > 64 → compact 62 dp
        // ≤ 64 — the secondary line drops, ALL three rows stay (the old
        // behavior dropped one row into "+1 more").
        val layout = widgetVerticalLayout(uniformRows(3), WIDGET_HOST_BUDGET_SHORT_DP)
        assertEquals(3, layout.gridRows)
        assertFalse(layout.showFreshness)
        assertEquals(62, layout.allocatedHeightDp)
        // 4 rows at 64 dp: compact 74 dp > 64 — all four rows still
        // render; the 10dp excess is what the launcher clips (the top
        // 34dp — hero + first row — stays visible).
        val tight = widgetVerticalLayout(uniformRows(4), WIDGET_HOST_BUDGET_SHORT_DP)
        assertEquals(4, tight.gridRows)
        assertFalse(tight.showFreshness)
        assertEquals(74, tight.allocatedHeightDp)
        assertTrue(tight.allocatedHeightDp > WIDGET_HOST_BUDGET_SHORT_DP) // the clip
    }

    @Test
    fun budgetIsTheHostReportedAllocationWithTheDefaultFallback() {
        // A reported allocation (the host's allocated height in dp) is the
        // budget, whatever it is — the fit rules then decide the layout.
        assertEquals(84, widgetBudgetDp(84))
        assertEquals(64, widgetBudgetDp(64))
        assertEquals(116, widgetBudgetDp(116))
        // No allocation (the host didn't report one — pre-API 31, or a
        // host that never pushes OPTION_APPWIDGET_SIZES) → the 89dp
        // default, which holds the two-column shape's full layout (the
        // six-server worst case, 84dp — 3 rows); the default 1-column
        // shape is 108dp full / 98dp compact at six uniform rows, so it
        // renders compact there and clips the 9dp bottom excess.
        assertEquals(WIDGET_HOST_BUDGET_DEFAULT_DP, widgetBudgetDp(null))
    }

    @Test
    fun subFloorAllocationsAreImplausibleAndFallBackToTheDefault() {
        // The launcher cannot allocate a widget below its declared 40 dp
        // height floor (minHeight/minResizeHeight in polex_widget_info.xml),
        // so any read below the floor is implausible — a corrupted or
        // misinterpreted report — and gets the 89 dp default budget
        // instead of a degenerate fit. The degenerate non-positive reads
        // are sub-floor too and fall back the same way.
        assertEquals(WIDGET_HOST_BUDGET_DEFAULT_DP, widgetBudgetDp(WIDGET_CELL_FLOOR_DP - 1))
        assertEquals(WIDGET_HOST_BUDGET_DEFAULT_DP, widgetBudgetDp(34))
        assertEquals(WIDGET_HOST_BUDGET_DEFAULT_DP, widgetBudgetDp(0))
        assertEquals(WIDGET_HOST_BUDGET_DEFAULT_DP, widgetBudgetDp(-12))
        // The floor itself is LEGAL — a host that reports the widget's
        // declared minimum as its candidate allocation is at the floor,
        // not below it: the read is trusted, and the fit rules keep the
        // hero and the earliest server rows visible at it.
        assertEquals(WIDGET_CELL_FLOOR_DP, widgetBudgetDp(WIDGET_CELL_FLOOR_DP))
        // Every legal allocation at/above the floor passes through as the
        // budget, unchanged.
        for (dp in WIDGET_CELL_FLOOR_DP..160) assertEquals("$dp dp", dp, widgetBudgetDp(dp))
    }

    @Test
    fun s26CollapseAllocationPinsTheRegression() {
        // The S26 Ultra report (the PR #15 build): the placed 1-row widget
        // rendered only the hero row ("6/6 UP") + "+6 more" — ZERO server
        // rows, with six servers live. Its One UI launcher reports a
        // sub-48 dp allocation for the 1-row placement — the minimal one
        // is the 40 dp declared floor itself (a launcher can't allocate
        // below the widget's declared minimum, so the smallest report it
        // can push is 40 dp). The fix that pinned the regression: the
        // implausible-read guard (sub-floor reads rejected to the 89dp
        // default) — and now, with the truncation gone entirely, the
        // render at the 40 dp floor keeps ALL rows (no row-drop at all):
        // the compact layout (all three rows, no freshness line, 62dp)
        // exceeds the 40dp allocation by 22dp — the launcher clips the
        // bottom, but the hero + the first row of two servers are visible
        // (the 34dp non-optional parts fit the floor), and a sub-floor
        // read (e.g. 39 dp) is rejected to the 89dp default, where the
        // full layout — all three rows — renders unclipped.
        val servers = (1..6).map { srv(it) }
        val rows = widgetGridRows(servers, WIDGET_COLUMNS_2)
        assertEquals(3, rows.size)
        assertEquals(6, rows.sumOf { it.size })
        val layout = widgetVerticalLayout(uniformRows(rows.size), widgetBudgetDp(40))
        assertEquals("all rows render at the 40dp floor (no truncation)", 3, layout.gridRows)
        assertFalse(layout.showFreshness)
        assertEquals(widgetLayoutHeightDp(uniformRows(3), false), layout.allocatedHeightDp) // 62dp
        // Every allocation the S26 plausibly reports — 40..47 dp, all
        // below the 62dp compact render — keeps ALL rows: the bottom
        // clips, the top 34dp (hero + first row) stays visible.
        for (budget in 40..47) {
            val l = widgetVerticalLayout(uniformRows(rows.size), widgetBudgetDp(budget))
            assertEquals("$budget dp must keep all three rows", 3, l.gridRows)
            assertTrue("$budget dp: the top-visible parts fit", TOP_VISIBLE_PARTS_DP <= widgetBudgetDp(budget))
        }
        // The implausible-read guard still holds: 39 dp is rejected to
        // the 89dp default, where the full layout renders.
        assertEquals(WIDGET_HOST_BUDGET_DEFAULT_DP, widgetBudgetDp(39))
        val defaultLayout = widgetVerticalLayout(uniformRows(rows.size), widgetBudgetDp(39))
        assertEquals(3, defaultLayout.gridRows)
        assertTrue(defaultLayout.showFreshness)
    }

    @Test
    fun theFullListRendersAtEveryLegalAllocation() {
        // The offer matrix can produce exactly these allocations: a 1-row
        // cell of 40..80dp (the declared height range) or a 2-row cell of
        // 2×pitch on a short-row launcher (pitch 40..79dp → 80..158dp).
        // At EVERY allocation from the 40dp declared floor up, the grid
        // renders ALL of its rows (never a dropped row, never a "+N more"
        // line), and at every allocation ≥ the compact shape the render
        // fits the allocation; below it the launcher clips the bottom —
        // the hero and the earliest server rows stay visible.
        val budgets = (40..80).toSet() + (40..79).map { 2 * it }.toSet()
        for (budget in budgets) {
            for (rows in 1..12) {
                val layout = widgetVerticalLayout(uniformRows(rows), budget)
                assertEquals("$budget dp / $rows rows: the full list renders", rows, layout.gridRows)
                val compact = compactUniformDp(rows)
                if (budget >= compact) {
                    assertTrue(
                        "$budget dp: the ${layout.allocatedHeightDp}dp render exceeds the allocation",
                        layout.allocatedHeightDp <= budget,
                    )
                } else {
                    // Clipped at the bottom: the pinned compact height is
                    // reported, and the top-visible parts fit.
                    assertEquals(compact, layout.allocatedHeightDp)
                    assertTrue(
                        "$budget dp: the $TOP_VISIBLE_PARTS_DP dp non-optional parts fit the allocation",
                        TOP_VISIBLE_PARTS_DP <= budget,
                    )
                }
            }
        }
    }

    @Test
    fun sixServersTwoColumnsFitThreeRowsWithNoOverflow() {
        // Six servers, the 2-column mode: 3 rows of two cells — all six
        // listed (the full list), so NO "+N more" line — in the 89dp-class
        // 1×1 cell and in every stretched (2-row) cell.
        val servers = (1..6).map { srv(it) }
        val rows = widgetGridRows(servers, WIDGET_COLUMNS_2)
        assertEquals(3, rows.size)
        assertEquals(6, rows.sumOf { it.size })
        // 89 dp-class 1×1 (A52; the Pixel measures ≈116 dp — the same
        // default-budget class): the full layout — 72 dp, freshness line
        // kept — holds, and all three rows render.
        for (budget in intArrayOf(89, 116)) {
            val layout = widgetVerticalLayout(uniformRows(rows.size), budget)
            assertEquals("$budget dp: all six must fit as 3 rows", 3, layout.gridRows)
            assertTrue("$budget dp: the full layout keeps the freshness line", layout.showFreshness)
            assertEquals(widgetLayoutHeightDp(uniformRows(3), true), layout.allocatedHeightDp)
            // All servers listed → nothing hidden, no overflow line.
            assertEquals(0, servers.size - rows.take(layout.gridRows).sumOf { it.size })
        }
        // Every stretched (2-row) allocation — 2×pitch, pitch 40..79dp →
        // 80..158dp, short-row launchers: all six still fit as 3 rows
        // (without the overflow line the full layout is 72dp, so even the
        // 80-81dp edge keeps it — freshness line included).
        for (pitch in 40..79) {
            val budget = 2 * pitch
            val layout = widgetVerticalLayout(uniformRows(rows.size), budget)
            assertEquals("stretched ${budget}dp: all six must fit as 3 rows", 3, layout.gridRows)
            assertEquals(
                "stretched ${budget}dp: no servers hidden",
                0, servers.size - rows.take(layout.gridRows).sumOf { it.size },
            )
            assertTrue("stretched ${budget}dp: the render fits", layout.allocatedHeightDp <= budget)
            if (budget >= fullUniformDp(3)) assertTrue("stretched ${budget}dp: full layout kept", layout.showFreshness)
        }
    }

    @Test
    fun sixServersOneColumnAt1x1ListsAllSixAndClipsTheBottom() {
        // Six servers, 1-column mode, 1×1 (89dp-class): the full list is
        // six rows — full layout 108dp, compact 98dp, both past the 89dp
        // default budget: the compact shape renders ALL six rows and the
        // launcher clips the 9dp bottom excess (the hero + the first rows
        // stay visible). No truncation, no "+3 more".
        val servers = (1..6).map { srv(it) }
        val rows = widgetGridRows(servers, WIDGET_COLUMNS_1)
        assertEquals(6, rows.size)
        assertEquals(listOf(1, 2, 3, 4, 5, 6), rows.map { it.single().id })
        val layout = widgetVerticalLayout(uniformRows(rows.size), WIDGET_HOST_BUDGET_DEFAULT_DP)
        assertEquals("all six servers render", 6, layout.gridRows)
        assertFalse(layout.showFreshness) // 108dp full > 89dp budget
        assertEquals(98, layout.allocatedHeightDp) // compact 26 + 72
        assertTrue("the 9dp bottom clips", layout.allocatedHeightDp > WIDGET_HOST_BUDGET_DEFAULT_DP)
        // No servers hidden behind an affordance.
        assertEquals(0, servers.size - rows.take(layout.gridRows).sumOf { it.size })
        // A taller allocation (the 2×1/2×2 stretched cells, ≥108dp) keeps
        // the full layout — all six rows AND the freshness line.
        val tall = widgetVerticalLayout(uniformRows(rows.size), 116)
        assertEquals(6, tall.gridRows)
        assertTrue(tall.showFreshness)
        assertEquals(108, tall.allocatedHeightDp)
    }

    @Test
    fun twoRowCellAllocationsKeepTheFullLayoutOrClipTheBottom() {
        // A 2-row offer (short-row launchers only) allocates 2×pitch ≥
        // 2×40dp = 80dp (the 40dp minResize floor). All rows always
        // render; the allocation holds the full layout when ≥ full, the
        // compact shape when ≥ compact, and clips the bottom below that.
        for (pitch in 40..79) {
            val budget = 2 * pitch
            for (rows in 0..8) {
                val layout = widgetVerticalLayout(uniformRows(rows), budget)
                assertEquals("$budget dp: all $rows rows render", rows, layout.gridRows)
                val full = fullUniformDp(rows)
                val compact = compactUniformDp(rows)
                if (budget >= full) {
                    assertTrue("$budget dp: full layout must be kept", layout.showFreshness)
                    assertEquals(full, layout.allocatedHeightDp)
                } else if (budget >= compact) {
                    assertFalse(layout.showFreshness)
                    assertEquals(compact, layout.allocatedHeightDp)
                } else {
                    assertEquals(compact, layout.allocatedHeightDp) // the clip
                }
            }
        }
    }

    // --- full-name render (no ellipsis) ---

    @Test
    fun nameWidthBudgetIsPinnedToTheTightestCell() {
        // 89dp tightest 1×1: content 77dp; 1 column takes it all (minus
        // the dot + spacer, 11dp), 2 columns a half (floor).
        assertEquals(66, widgetNameWidthBudgetDp(WIDGET_COLUMNS_1))
        assertEquals(27, widgetNameWidthBudgetDp(WIDGET_COLUMNS_2))
        // Out-of-range modes budget the default (one-column, wider) side.
        assertEquals(66, widgetNameWidthBudgetDp(7))
    }

    @Test
    fun nameFontScalesWithinThePinnedRangeForTheLiveInventory() {
        // Live inventory (2026-10-15): i7-13700k(9), ai(2), dev200(6),
        // dev400(6), homelab420(10), prod480(7) — the longest names are
        // 10 chars.
        // 2 columns (27dp budget): short names keep the base, long names
        // scale toward the 6 sp floor.
        assertEquals(10, widgetNameFit("ai", WIDGET_COLUMNS_2, modelMeasure).fontSp)
        assertEquals(7, widgetNameFit("dev200", WIDGET_COLUMNS_2, modelMeasure).fontSp)
        assertEquals(7, widgetNameFit("dev400", WIDGET_COLUMNS_2, modelMeasure).fontSp)
        assertEquals(6, widgetNameFit("prod480", WIDGET_COLUMNS_2, modelMeasure).fontSp)
        assertEquals(6, widgetNameFit("i7-13700k", WIDGET_COLUMNS_2, modelMeasure).fontSp)
        assertEquals(6, widgetNameFit("homelab420", WIDGET_COLUMNS_2, modelMeasure).fontSp)
        // 1 column (66dp budget): the whole live inventory fits at the
        // 10 sp base on a single line.
        for (name in listOf("i7-13700k", "ai", "dev200", "dev400", "homelab420", "prod480")) {
            assertEquals("$name font", 10, widgetNameFit(name, WIDGET_COLUMNS_1, modelMeasure).fontSp)
            assertEquals("$name lines", 1, widgetNameFit(name, WIDGET_COLUMNS_1, modelMeasure).lines)
        }
        // The clamp: nothing below the 6 sp floor, nothing above the base.
        assertEquals(6, widgetNameFit("x".repeat(60), WIDGET_COLUMNS_2, modelMeasure).fontSp)
        assertEquals(10, widgetNameFit("x", WIDGET_COLUMNS_2, modelMeasure).fontSp)
        assertEquals(10, widgetNameFit("", WIDGET_COLUMNS_2, modelMeasure).fontSp)
        assertEquals(1, widgetNameFit("", WIDGET_COLUMNS_2, modelMeasure).lines)
    }

    @Test
    fun longestLiveNamesRenderInFullWithoutEllipsis() {
        // The longest live names (10 chars — i7-13700k, homelab420):
        // 1 column: one line at the 10 sp base (55dp ≤ 66dp budget).
        val oneCol = widgetNameFit("i7-13700k", WIDGET_COLUMNS_1, modelMeasure)
        assertEquals(10, oneCol.fontSp)
        assertEquals(1, oneCol.lines)
        // 2 columns: they overrun the 27dp budget at the 6 sp floor, so
        // they WRAP to two lines instead of ellipsizing — and the row
        // prices both lines (18dp at the default scale), so no line is
        // clipped.
        for (name in listOf("i7-13700k", "homelab420")) {
            val fit = widgetNameFit(name, WIDGET_COLUMNS_2, modelMeasure)
            assertEquals(6, fit.fontSp)
            assertEquals(2, fit.lines)
            assertEquals(18, widgetCellRowHeightDp(fit.lines, fit.fontSp, 1f))
        }
        // The pinned contract behind "no ellipsis": at the chosen font
        // the FULL name renders in its measured lines at the rendered
        // size for every live name, in both modes — the shorter names
        // stay one line in both budgets, the 9-10 char names wrap to two
        // lines only in the narrow 2-column budget.
        for (name in listOf("prod480", "dev200", "dev400", "ai")) {
            assertEquals(1, widgetNameFit(name, WIDGET_COLUMNS_2, modelMeasure).lines)
            assertEquals(10, widgetNameFit(name, WIDGET_COLUMNS_1, modelMeasure).fontSp)
            assertEquals(1, widgetNameFit(name, WIDGET_COLUMNS_1, modelMeasure).lines)
        }
    }

    @Test
    fun wrappedRowHeightsArePinned() {
        // Priced at the RENDERED size (font × system font scale): at the
        // default scale 1.0 the figures are the pinned ones — a single
        // line keeps the pinned 12dp row whatever the font (the shipped
        // row height), a wrapped row prices its line boxes at the pinned
        // 1.5× factor: ceil(1.5 × lines × font).
        assertEquals(12, widgetCellRowHeightDp(1, 10, 1f))
        assertEquals(12, widgetCellRowHeightDp(1, 6, 1f))
        assertEquals(18, widgetCellRowHeightDp(2, 6, 1f))
        assertEquals(21, widgetCellRowHeightDp(2, 7, 1f))
        assertEquals(24, widgetCellRowHeightDp(2, 8, 1f))
        assertEquals(30, widgetCellRowHeightDp(2, 10, 1f))
        assertEquals(27, widgetCellRowHeightDp(3, 6, 1f))
        // Scale 1.3 (an enlarged system font): the price is what the
        // render draws — the wrapped row's line boxes at the rendered
        // 7.8dp size (1.5 × 2 × 6 × 1.3 = 23.4 → 24dp, not the
        // scale-blind 18dp), the single-line pin scaled by the font
        // scale (12 × 1.3 = 15.6 → 16dp — the ≈1.2× row factor stays
        // ≈1.2× the rendered 13sp font, so the glyph span and its
        // descenders stay inside the row), and the floor-exception
        // three-line row (1.5 × 3 × 6 × 1.3 = 35.1 → 36dp).
        assertEquals(24, widgetCellRowHeightDp(2, 6, 1.3f))
        assertEquals(16, widgetCellRowHeightDp(1, 10, 1.3f))
        assertEquals(16, widgetCellRowHeightDp(1, 6, 1.3f))
        assertEquals(36, widgetCellRowHeightDp(3, 6, 1.3f))
    }

    @Test
    fun pathologicalNamesWrapInsteadOfEllipsizing() {
        // Far past the live inventory: a 40-char name prices 3 lines at
        // the 6 sp floor in 1 column (18 chars per line: 66dp / 3.6dp —
        // 18/18/4), row 27dp; a 16-char name prices 3 lines at the floor
        // in 2 columns (7 chars per line: 7/7/2), row 27dp. The budget
        // arithmetic prices those rows like any other — the name never
        // clips or ellipsizes and the row layout never breaks.
        val long = widgetNameFit("x".repeat(40), WIDGET_COLUMNS_1, modelMeasure)
        assertEquals(6, long.fontSp)
        assertEquals(3, long.lines)
        assertEquals(27, widgetCellRowHeightDp(long.lines, long.fontSp, 1f))
        val mid = widgetNameFit("x".repeat(16), WIDGET_COLUMNS_2, modelMeasure)
        assertEquals(6, mid.fontSp)
        assertEquals(3, mid.lines)
        assertEquals(27, widgetCellRowHeightDp(mid.lines, mid.fontSp, 1f))
        // End to end: a single 27dp wrapped row keeps the FULL layout at
        // the 64dp tight case (63dp ≤ 64dp) and holds the top-visible
        // parts at the 40dp floor (one row renders, priced at 53dp — the
        // bottom clips, the hero + row stay visible).
        val wrapped = listOf(27)
        val short = widgetVerticalLayout(wrapped, WIDGET_HOST_BUDGET_SHORT_DP)
        assertEquals(1, short.gridRows)
        assertTrue(short.showFreshness)
        assertEquals(63, short.allocatedHeightDp)
        val floor = widgetVerticalLayout(wrapped, WIDGET_CELL_FLOOR_DP)
        assertEquals(1, floor.gridRows)
        assertFalse(floor.showFreshness)
        assertEquals(53, floor.allocatedHeightDp) // 18 hero + 27 wrapped row + 8 padding
        assertTrue(TOP_VISIBLE_PARTS_DP <= WIDGET_CELL_FLOOR_DP)
    }

    @Test
    fun wideGlyphNameAtDefaultScaleWrapsInsteadOfClipping() {
        // The wide-glyph case the 0.6em font-fit model underestimates: a
        // 12-char name averaging 0.63em/char, 1 column. The model font
        // fit lands at 9 sp (model width 65dp ≤ the 66dp budget), but the
        // MEASURED wrap at the rendered 9 sp is two lines (11 chars per
        // line: 66dp / 5.67dp — 11/1) — the name WRAPS to the two-line
        // row (27dp) instead of clipping at maxLines=1 — the
        // pre-measurement failure mode.
        val name = "m".repeat(12)
        val fit = widgetNameFit(name, WIDGET_COLUMNS_1, wideGlyphMeasure)
        assertEquals(9, fit.fontSp)
        assertEquals(2, fit.lines)
        assertEquals(27, widgetCellRowHeightDp(fit.lines, fit.fontSp, 1f))
    }

    @Test
    fun nameAtEnlargedFontScaleWrapsInsteadOfClipping() {
        // The font-scale case the 0.6em font-fit model underestimates:
        // "i7-13700k" (9 chars) at a 1.3× system font scale, 1 column.
        // The model font fit keeps the 10 sp base (model width 54dp ≤ the
        // 66dp budget), but the MEASURED wrap at the rendered 13sp size
        // (sp→px carries the 1.3 scale — 8 chars per line: 66dp / 7.8dp —
        // 8/1) overruns the 66dp budget: the name WRAPS to the two-line
        // row, priced at the rendered size (1.5 × 2 × 10 × 1.3 = 39.0 →
        // 39dp) instead of clipping at maxLines=1 — the
        // pre-measurement failure mode.
        val fit = widgetNameFit("i7-13700k", WIDGET_COLUMNS_1, fontScale13Measure)
        assertEquals(10, fit.fontSp)
        assertEquals(2, fit.lines)
        assertEquals(39, widgetCellRowHeightDp(fit.lines, fit.fontSp, 1.3f))
    }

    @Test
    fun threeWordNameAtEnlargedScaleFallsBackToTheFloorLineCount() {
        // The word-boundary case the old ceil(width / budget) price
        // under-priced: "rack one nas" (12 chars, 3 words) at the 1.3×
        // font scale, 2 columns. The model fit clamps to the 6 sp floor,
        // and the MEASURED word wrap at the rendered 7.8dp size — 5 chars
        // per line (27dp / 4.68dp) — is 3 lines: 'rack' / 'one' / 'nas'
        // (a word pair + the space overruns the 27dp budget, so every
        // word takes its own line — the width model priced ceil(47.3dp /
        // 27dp) = 2, a clipped third line). At the floor the name keeps
        // its full measured line count — the single
        // physically-necessary exception — and the row prices all three
        // lines at the rendered size (1.5 × 3 × 6 × 1.3 = 35.1 → 36dp),
        // so the third word renders instead of clipping at maxLines=2.
        val fit = widgetNameFit("rack one nas", WIDGET_COLUMNS_2, fontScale13Measure)
        assertEquals(6, fit.fontSp)
        assertEquals(3, fit.lines)
        assertEquals(36, widgetCellRowHeightDp(fit.lines, fit.fontSp, 1.3f))
    }

    @Test
    fun threeWideWordsAtDefaultScaleWrapToThreeLines() {
        // The default-scale sibling — no font-scale change needed:
        // 'wwww wwww wwww' (14 chars) in 2 columns. The old price was 2
        // lines (ceil(43.2dp / 27dp)), but the real word wrap at the 6 sp
        // floor is 3 lines: a word pair + the space (9 chars = 32.4dp)
        // overruns the 27dp budget (7 chars per line), so each word takes
        // its own line. The row prices all three (27dp) — the third word
        // renders instead of clipping at maxLines=2.
        val fit = widgetNameFit("wwww wwww wwww", WIDGET_COLUMNS_2, modelMeasure)
        assertEquals(6, fit.fontSp)
        assertEquals(3, fit.lines)
        assertEquals(27, widgetCellRowHeightDp(fit.lines, fit.fontSp, 1f))
    }

    @Test
    fun fontFitStepsDownWhileTheMeasuredCountExceedsTwoLines() {
        // The clamp step: the model fit keeps the 10 sp base, but the
        // measured wrap is 3 lines until the font steps down to 7 sp (2
        // lines there) — the fit must price the name at 7 sp, not the
        // model's 10 sp (whose third line would clip at maxLines=2).
        val step = NameMeasurer { _, font, _ -> if (font > 7) 3 else 2 }
        val fit = widgetNameFit("x", WIDGET_COLUMNS_2, step)
        assertEquals(7, fit.fontSp)
        assertEquals(2, fit.lines)
        // And it never steps below the 6 sp floor: a name that measures
        // 3 lines at every font keeps the floor font and its full
        // measured count (the documented floor fallback).
        val never = NameMeasurer { _, _, _ -> 3 }
        val floor = widgetNameFit("rack one nas", WIDGET_COLUMNS_2, never)
        assertEquals(6, floor.fontSp)
        assertEquals(3, floor.lines)
    }

    @Test
    fun sixServerLiveInventoryGeometry() {
        // The live six (2026-10-15): i7-13700k, ai, dev200, dev400,
        // homelab420, prod480. 2 columns: rows (i7-13700k|ai),
        // (dev200|dev400), (homelab420|prod480) → heights 18/12/18:
        // the 9-10 char names wrap at the 6 sp floor (2 lines → 18dp
        // rows); prod480 fits one line at 6 sp (26dp ≤ 27dp).
        val live = listOf(
            srv(1, name = "i7-13700k"), srv(2, name = "ai"), srv(3, name = "dev200"),
            srv(5, name = "dev400"), srv(10, name = "homelab420"), srv(11, name = "prod480"),
        )
        val columns = WIDGET_COLUMNS_2
        val rows = widgetGridRows(live, columns)
        assertEquals(3, rows.size)
        val rowHeights = widgetRowHeightsDp(rows, columns, 1f, modelMeasure)
        assertEquals(listOf(18, 12, 18), rowHeights)
        // 89dp-class 1×1: the full layout (84dp — the two wrapped rows
        // price 18dp each instead of 12dp) fits: all six listed,
        // freshness kept.
        val layout = widgetVerticalLayout(rowHeights, WIDGET_HOST_BUDGET_DEFAULT_DP)
        assertEquals(3, layout.gridRows)
        assertTrue(layout.showFreshness)
        assertEquals(84, layout.allocatedHeightDp)
        assertEquals(0, live.size - rows.take(layout.gridRows).sumOf { it.size })
        // Every stretched (2-row) allocation (80..158dp): all six still
        // list as three rows (the 80dp edge keeps the 74dp compact —
        // freshness drops, the rows stay).
        for (pitch in 40..79) {
            val budget = 2 * pitch
            val l = widgetVerticalLayout(rowHeights, budget)
            assertEquals("$budget dp: all six list as 3 rows", 3, l.gridRows)
            assertEquals(0, live.size - rows.take(l.gridRows).sumOf { it.size })
        }
        // 1×1 at the 40dp floor: all three rows render (no row-drop, no
        // "+4 more") — the 62dp compact shape exceeds the 40dp
        // allocation by 22dp, the launcher clips the bottom, and the
        // hero + the first (wrapped, 18dp) row stay visible (34dp of
        // non-optional parts fit the floor).
        val floor = widgetVerticalLayout(rowHeights, WIDGET_CELL_FLOOR_DP)
        assertEquals(3, floor.gridRows)
        assertEquals(0, live.size - rows.take(floor.gridRows).sumOf { it.size })
        // 1 column, 1×1 (89dp-class): the live names all fit one line at
        // the 10 sp base (12dp rows) — the full list is SIX rows (no
        // "+3 more"): the 98dp compact shape exceeds the 89dp default
        // budget by 9dp — all six render, the bottom clips.
        val oneColHeights = widgetRowHeightsDp(widgetGridRows(live, WIDGET_COLUMNS_1), WIDGET_COLUMNS_1, 1f, modelMeasure)
        assertEquals(List(6) { 12 }, oneColHeights)
        val oneCol = widgetVerticalLayout(oneColHeights, WIDGET_HOST_BUDGET_DEFAULT_DP)
        assertEquals(6, oneCol.gridRows)
        assertFalse(oneCol.showFreshness) // 108dp full > 89dp
        assertEquals(98, oneCol.allocatedHeightDp) // 26 + 72
        assertEquals(0, live.size - widgetGridRows(live, WIDGET_COLUMNS_1).take(oneCol.gridRows).sumOf { it.size })
        // The same inventory at the 1.3× font scale: the rendered size
        // carries the scale (7.8dp for the 6 sp floor — 5 chars per line
        // at the 27dp budget; 5.46dp for the 7 sp dev200/dev400 — 4), so
        // the 9-10 char names wrap to two lines at 6 sp (24dp rows —
        // 1.5 × 2 × 6 × 1.3 = 23.4 → 24, not the scale-blind 18dp) and
        // the 6-char dev200/dev400 wrap at their 7 sp model fit (28dp —
        // 1.5 × 2 × 7 × 1.3 = 27.3 → 28). The 89dp default host's full
        // layout (112dp) no longer fits and neither does the compact
        // (102dp) — all three rows still render; the launcher clips the
        // 13dp bottom excess (the hero + the first rows stay visible).
        val scaleHeights = widgetRowHeightsDp(rows, columns, 1.3f, fontScale13Measure)
        assertEquals(listOf(24, 28, 24), scaleHeights)
        val scaleLayout = widgetVerticalLayout(scaleHeights, WIDGET_HOST_BUDGET_DEFAULT_DP)
        assertEquals(3, scaleLayout.gridRows)
        assertFalse(scaleLayout.showFreshness)
        assertEquals(102, scaleLayout.allocatedHeightDp)
        assertTrue(scaleLayout.allocatedHeightDp > WIDGET_HOST_BUDGET_DEFAULT_DP) // the clip
    }

    @Test
    fun defaultBudgetKeepsTheFullLayoutForCommonInventories() {
        // 89 dp default (the tightest historically measured cell): the
        // full layout fits up to 4 uniform rows (84dp) — the common
        // home-lab inventory (≤4 rows in 2 columns, ≤4 servers in 1
        // column) keeps the historical render on the Pixel 7 Pro
        // (≈116 dp cells), the A52 and every unknown host. Past that the
        // rows are never dropped — the compact layout renders them all
        // (5 rows: the 86dp compact fits; 6 rows: the 98dp compact clips
        // the 9dp bottom excess).
        for (rows in 0..4) {
            val layout = widgetVerticalLayout(uniformRows(rows), WIDGET_HOST_BUDGET_DEFAULT_DP)
            assertEquals(rows, layout.gridRows)
            assertTrue(layout.showFreshness)
            assertEquals(fullUniformDp(rows), layout.allocatedHeightDp)
        }
        val five = widgetVerticalLayout(uniformRows(5), WIDGET_HOST_BUDGET_DEFAULT_DP)
        assertEquals(5, five.gridRows)
        assertFalse(five.showFreshness)
        assertEquals(86, five.allocatedHeightDp)
        val six = widgetVerticalLayout(uniformRows(6), WIDGET_HOST_BUDGET_DEFAULT_DP)
        assertEquals(6, six.gridRows)
        assertEquals(98, six.allocatedHeightDp)
        assertTrue(six.allocatedHeightDp > WIDGET_HOST_BUDGET_DEFAULT_DP) // the clip
    }

    @Test
    fun shortBudgetKeepsTheFreshnessLineOnlyWhenTheFullLayoutFits() {
        // 64 dp tight case: 1 row full (48 dp) and 2 rows full (60 dp)
        // fit — small widgets keep the freshness line on the short host
        // too. 3 rows: full 72 dp > 64 → compact 62 dp (the secondary
        // line drops, the rows stay).
        val one = widgetVerticalLayout(uniformRows(1), WIDGET_HOST_BUDGET_SHORT_DP)
        assertTrue(one.showFreshness)
        assertEquals(1, one.gridRows)
        assertEquals(48, one.allocatedHeightDp)
        val two = widgetVerticalLayout(uniformRows(2), WIDGET_HOST_BUDGET_SHORT_DP)
        assertTrue(two.showFreshness)
        assertEquals(2, two.gridRows)
        assertEquals(60, two.allocatedHeightDp)
        val three = widgetVerticalLayout(uniformRows(3), WIDGET_HOST_BUDGET_SHORT_DP)
        assertFalse(three.showFreshness)
        assertEquals(3, three.gridRows)
        assertEquals(62, three.allocatedHeightDp)
    }

    // --- server selection ---

    @Test
    fun unsetSelectionShowsAllServersInLiveOrder() {
        val live = listOf(srv(2, name = "b"), srv(1, online = false, name = "a"), srv(3))
        assertEquals(live.map { it.id }, resolveWidgetServers(live, null).map { it.id })
    }

    @Test
    fun explicitSelectionShowsOnlyTheSelectedInLiveOrder() {
        // Selection order must NOT reorder the widget: live order wins.
        val live = listOf(srv(1), srv(2), srv(3), srv(4))
        val shown = resolveWidgetServers(live, setOf(4, 1))
        assertEquals(listOf(1, 4), shown.map { it.id })
    }

    @Test
    fun staleSelectionIdsAreDroppedSilently() {
        // Server 7 was removed: its id is still stored in the selection.
        // The render filters the LIVE list, so 7 is dropped — never rendered,
        // never a crash — and the live servers keep their positions.
        val live = listOf(srv(1), srv(2), srv(3))
        val shown = resolveWidgetServers(live, setOf(1, 7, 3, 99))
        assertEquals(listOf(1, 3), shown.map { it.id })
    }

    @Test
    fun emptySelectionRendersNoServers() {
        val live = listOf(srv(1), srv(2))
        assertEquals(emptyList<Int>(), resolveWidgetServers(live, emptySet()).map { it.id })
        // And an all-stale selection behaves like an empty one.
        assertEquals(emptyList<Int>(), resolveWidgetServers(live, setOf(42)).map { it.id })
    }

    @Test
    fun selectionAndFullListCompose() {
        // Selection first (what to show), full list second (everything
        // shown renders): 7 of 9 selected → 2-column grid of 4 rows (the
        // last a single cell), all seven listed — no truncation.
        val live = (1..9).map { srv(it) }
        val selected = (1..7).toSet()
        val rows = widgetGridRows(resolveWidgetServers(live, selected), WIDGET_COLUMNS_2)
        assertEquals(4, rows.size)
        assertEquals(7, rows.sumOf { it.size })
        assertEquals(1, rows.last().size)
    }
}
