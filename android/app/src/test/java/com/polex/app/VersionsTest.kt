package com.polex.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * JVM unit tests for the version helpers (Versions.kt): the app-only
 * dotted-version compare (the self-update check), the API contract-gap
 * warning (the settings footer's only warning), and the backend build-stamp
 * label.
 */
class VersionsTest {

    // ---- compareVersions ----------------------------------------------------

    @Test
    fun equalVersionsCompareZero() {
        assertEquals(0, compareVersions("1.0", "1.0"))
        assertEquals(0, compareVersions("1.2.3", "1.2.3"))
    }

    @Test
    fun differentVersionsCompareByValue() {
        assertEquals(-1, compareVersions("1.0", "1.1"))
        assertEquals(1, compareVersions("2.0", "1.9"))
        assertEquals(-1, compareVersions("1.9", "2.0"))
    }

    @Test
    fun numericNotLexicographic() {
        // "1.10" > "1.9" numerically even though "1.10" < "1.9" as strings.
        assertEquals(1, compareVersions("1.10", "1.9"))
        assertEquals(-1, compareVersions("1.9", "1.10"))
    }

    @Test
    fun multiPartVersions() {
        assertEquals(1, compareVersions("2.0.1", "1.9.9"))
        assertEquals(-1, compareVersions("1.0.1", "1.0.2"))
        assertEquals(0, compareVersions("1.0", "1.0.0"))   // trailing zeros
        assertEquals(0, compareVersions("1", "1.0"))
        assertEquals(1, compareVersions("1.0.1", "1.0"))
    }

    // ---- contractBelowMinimum / contractGapWarning -----------------------

    @Test
    fun contractAtOrAboveTheMinimumIsNoGap() {
        assertFalse(contractBelowMinimum(1))   // the current contract = the minimum
        assertFalse(contractBelowMinimum(2))
        assertFalse(contractBelowMinimum(10))
    }

    @Test
    fun aContractBelowTheMinimumIsAGap() {
        assertTrue(contractBelowMinimum(0))
        assertTrue(contractBelowMinimum(-1))
    }

    @Test
    fun anUnknownContractIsNotAGap() {
        // Unreachable backend, legacy response without the field, or a
        // non-numeric value: null is "unknown", not a gap.
        assertFalse(contractBelowMinimum(null))
    }

    @Test
    fun theWarningNamesTheGapAndOnlyForAGap() {
        assertEquals(
            "Backend is on API contract v0, but this app needs v1 or newer. Update the backend.",
            contractGapWarning(0),
        )
        assertNull(contractGapWarning(1))
        assertNull(contractGapWarning(2))
        assertNull(contractGapWarning(null))
    }

    @Test
    fun aHigherMinimumRaisesTheFloor() {
        // The floor is a parameter so a future app release can require a
        // newer contract without renaming the helper.
        assertFalse(contractBelowMinimum(1, minimum = 1))
        assertTrue(contractBelowMinimum(1, minimum = 2))
        assertEquals(
            "Backend is on API contract v1, but this app needs v2 or newer. Update the backend.",
            contractGapWarning(1, minimum = 2),
        )
    }

    // ---- backendBuildLabel ------------------------------------------------

    @Test
    fun aFullStampRendersShortShaAndDate() {
        assertEquals(
            "949685f · 2026-01-15T12:34:56Z",
            backendBuildLabel("949685f0a1b2c3d4e5f6", "2026-01-15T12:34:56Z"),
        )
    }

    @Test
    fun aLongShaIsShortenedToSevenChars() {
        assertEquals("949685f", backendBuildLabel("949685f0a1b2c3d4e5f6", null))
    }

    @Test
    fun aShortShaRendersVerbatim() {
        // The "dev" fallback (an unset build stamp) is shorter than 7 chars.
        assertEquals("dev · 2026-01-15T12:34:56Z", backendBuildLabel("dev", "2026-01-15T12:34:56Z"))
    }

    @Test
    fun aPartialStampRendersWhatIsThere() {
        assertEquals("2026-01-15T12:34:56Z", backendBuildLabel(null, "2026-01-15T12:34:56Z"))
        assertEquals("949685f", backendBuildLabel("949685f0a1b2c3d4e5f6", ""))
    }

    @Test
    fun aMissingStampRendersNothing() {
        assertNull(backendBuildLabel(null, null))
        assertNull(backendBuildLabel("", "  "))
    }
}
