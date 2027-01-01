package com.moho778.famanyamat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EqualizerTest {
    private val fiveBands = listOf(60, 230, 910, 3600, 14000)
    private val tenBands = listOf(31, 62, 125, 250, 500, 1000, 2000, 4000, 8000, 16000)

    // ---------- پریست‌ها ----------
    @Test fun presets_allHaveFiveReferenceGainsAndUniqueIds() {
        assertEquals(8, EqPresets.size)
        assertTrue(EqPresets.all { it.gainsDb.size == EqReferenceFreqs.size })
        assertEquals(EqPresets.size, EqPresets.map { it.id }.toSet().size)
    }

    @Test fun presetLevels_normalIsFlat() {
        val normal = EqPresets.first { it.id == "normal" }
        assertEquals(listOf(0, 0, 0, 0, 0), presetLevels(normal.gainsDb, fiveBands, -1500, 1500))
        assertEquals(List(10) { 0 }, presetLevels(normal.gainsDb, tenBands, -1500, 1500))
    }

    @Test fun presetLevels_atReferenceFrequenciesMatchesGainsInMillibel() {
        val rock = EqPresets.first { it.id == "rock" }
        assertEquals(listOf(400, 200, -200, 200, 400), presetLevels(rock.gainsDb, fiveBands, -1500, 1500))
    }

    @Test fun presetLevels_sizeAlwaysEqualsDeviceBandCount() {
        EqPresets.forEach { p ->
            assertEquals(5, presetLevels(p.gainsDb, fiveBands, -1500, 1500).size)
            assertEquals(10, presetLevels(p.gainsDb, tenBands, -1500, 1500).size)
            assertEquals(3, presetLevels(p.gainsDb, listOf(100, 1000, 10000), -1500, 1500).size)
        }
    }

    @Test fun presetLevels_clampedToHardwareRange() {
        val bass = EqPresets.first { it.id == "bass" } // +6 dB در باس
        val levels = presetLevels(bass.gainsDb, fiveBands, -300, 300)
        assertEquals(300, levels.first())
        assertTrue(levels.all { it in -300..300 })
    }

    @Test fun presetLevels_interpolatesBetweenReferenceBands() {
        val rock = EqPresets.first { it.id == "rock" } // 60Hz:+4dB  230Hz:+2dB
        val level = presetLevels(rock.gainsDb, listOf(120), -1500, 1500).first()
        assertTrue("باید بین ۲۰۰ و ۴۰۰ باشد ولی $level بود", level in 201..399)
    }

    @Test fun presetLevels_frequenciesOutsideReferenceRangeUseEdgeGain() {
        val rock = EqPresets.first { it.id == "rock" }
        assertEquals(listOf(400, 400), presetLevels(rock.gainsDb, listOf(20, 20000), -1500, 1500))
    }

    @Test fun presetLevels_invalidRangeOrGainsDoNotCrash() {
        assertEquals(listOf(0, 0), presetLevels(listOf(1, 2, 3, 4, 5), listOf(60, 230), 100, -100))
        assertEquals(listOf(0, 0), presetLevels(listOf(1, 2), listOf(60, 230), -100, 100))
    }

    // ---------- نرمال‌سازی ----------
    @Test fun normalizeLevels_padsTruncatesAndClamps() {
        assertEquals(listOf(100, 0, 0), normalizeLevels(listOf(100), 3, -500, 500))
        assertEquals(listOf(500, -500), normalizeLevels(listOf(9999, -9999, 7), 2, -500, 500))
        assertEquals(emptyList<Int>(), normalizeLevels(listOf(1, 2), 0, -500, 500))
        assertEquals(emptyList<Int>(), normalizeLevels(listOf(1, 2), 2, 500, -500))
    }

    @Test fun clampStrength_staysInZeroToThousand() {
        assertEquals(0, clampStrength(-5))
        assertEquals(1000, clampStrength(5000))
        assertEquals(420, clampStrength(420))
    }

    // ---------- ذخیره‌سازی ----------
    @Test fun eqSettings_roundTrip() {
        val s = EqSettings(true, listOf(100, -200, 0, 300, 50), 500, 300, "rock")
        assertEquals(s, EqCodec.decodeSettings(EqCodec.encodeSettings(s)))
    }

    @Test fun eqSettings_corruptOrMissingDataGivesDisabledDefaults() {
        assertEquals(EqSettings(), EqCodec.decodeSettings(null))
        assertEquals(EqSettings(), EqCodec.decodeSettings(""))
        assertEquals(EqSettings(), EqCodec.decodeSettings("{not json"))
        assertFalse(EqCodec.decodeSettings("[]").enabled)
    }

    @Test fun eqSettings_outOfRangeStrengthIsClampedOnLoad() {
        val loaded = EqCodec.decodeSettings("{\"enabled\":true,\"levels\":[],\"bass\":99999,\"virt\":-4}")
        assertEquals(1000, loaded.bassStrength)
        assertEquals(0, loaded.virtualizerStrength)
    }

    @Test fun userPresets_roundTripKeepsPersianNamesAndOrder() {
        val list = listOf(UserEqPreset("باس سنگین", listOf(500, 300, 0, 0, 0)), UserEqPreset("My", listOf(1, 2, 3, 4, 5)))
        assertEquals(list, EqCodec.decodePresets(EqCodec.encodePresets(list)))
    }

    @Test fun userPresets_corruptOrIncompleteEntriesAreIgnored() {
        assertTrue(EqCodec.decodePresets(null).isEmpty())
        assertTrue(EqCodec.decodePresets("garbage").isEmpty())
        val raw = "[{\"name\":\"\",\"levels\":[1]},{\"name\":\"x\"},{\"name\":\"ok\",\"levels\":[1,2]}]"
        assertEquals(listOf(UserEqPreset("ok", listOf(1, 2))), EqCodec.decodePresets(raw))
    }

    // ---------- صف پخش ----------
    @Test fun queueMoveTarget_validAndInvalidMoves() {
        assertEquals(0, queueMoveTarget(1, -1, 3))
        assertEquals(2, queueMoveTarget(1, 1, 3))
        assertNull(queueMoveTarget(0, -1, 3))
        assertNull(queueMoveTarget(2, 1, 3))
        assertNull(queueMoveTarget(1, 0, 3))
        assertNull(queueMoveTarget(5, 1, 3))
        assertNull(queueMoveTarget(0, 1, 0))
    }

    @Test fun playNextInsertIndex_isAlwaysInsideQueue() {
        assertEquals(0, playNextInsertIndex(0, 0))
        assertEquals(1, playNextInsertIndex(0, 5))
        assertEquals(5, playNextInsertIndex(4, 5))
        assertEquals(5, playNextInsertIndex(99, 5))
        assertEquals(0, playNextInsertIndex(-3, 5))
    }
}
