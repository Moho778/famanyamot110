package com.moho778.famanyamat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CodecTest {

    // ---------- صف پخش ----------
    @Test fun queue_roundTripKeepsOrderAndPersianText() {
        val items = listOf(
            SavedQueueItem("content://media/1", "یا حسین", "مداح یک"),
            SavedQueueItem("content://media/2", "Song B", ""),
            SavedQueueItem("content://media/3", "نوحه", "Artist")
        )
        assertEquals(items, QueueCodec.decode(QueueCodec.encode(items)))
    }

    @Test fun queue_emptyQueueIsPersistedAndRestoredAsEmpty() {
        val encoded = QueueCodec.encode(emptyList())
        assertEquals("[]", encoded)
        assertTrue(QueueCodec.decode(encoded).isEmpty())
    }

    @Test fun queue_nullBlankOrCorruptInputGivesEmptyList() {
        assertTrue(QueueCodec.decode(null).isEmpty())
        assertTrue(QueueCodec.decode("").isEmpty())
        assertTrue(QueueCodec.decode("   ").isEmpty())
        assertTrue(QueueCodec.decode("{not json").isEmpty())
        assertTrue(QueueCodec.decode("{\"a\":1}").isEmpty())
    }

    @Test fun queue_itemsWithoutIdAreSkipped() {
        val raw = "[{\"u\":\"\",\"t\":\"x\"},{\"u\":\"ok\",\"t\":\"y\",\"a\":\"z\"},5]"
        assertEquals(listOf(SavedQueueItem("ok", "y", "z")), QueueCodec.decode(raw))
    }

    @Test fun queue_isCappedAtMaximum() {
        val many = (1..(MAX_SAVED_QUEUE + 500)).map { SavedQueueItem("id$it", "t", "a") }
        val decoded = QueueCodec.decode(QueueCodec.encode(many))
        assertEquals(MAX_SAVED_QUEUE, decoded.size)
        assertEquals("id1", decoded.first().id)
    }

    // ---------- پلی‌لیست ----------
    @Test fun playlists_roundTripPreservesOrderIdsAndNames() {
        val original = listOf(
            Playlist(id = "p1", name = "محرم", trackUris = listOf("c", "a", "b")),
            Playlist(id = "p2", name = "Empty", trackUris = emptyList())
        )
        assertEquals(original, PlaylistCodec.decode(PlaylistCodec.encode(original)))
    }

    @Test fun playlists_corruptDataGivesEmptyList() {
        assertTrue(PlaylistCodec.decode("garbage").isEmpty())
        assertTrue(PlaylistCodec.decode("[{\"id\":\"x\"}]").isEmpty()) // بدون نام
    }

    @Test fun playlists_legacyMigrationFromNamesOnly() {
        val migrated = PlaylistCodec.migrateLegacy("[\"الف\",\"ب\"]")
        assertEquals(listOf("الف", "ب"), migrated.map { it.name })
        assertTrue(migrated.all { it.trackUris.isEmpty() })
    }

    @Test fun playlists_newUserGetsDefaultNames_corruptLegacyGetsNone() {
        assertEquals(DefaultPlaylistNames, PlaylistCodec.migrateLegacy(null).map { it.name })
        assertTrue(PlaylistCodec.migrateLegacy("%%%").isEmpty())
    }

    @Test fun favorites_alwaysPresentFirstAndNeverDuplicated() {
        val once = ensureFavorites(listOf(Playlist(id = "x", name = "X")))
        assertEquals(FAVORITES_ID, once.first().id)
        assertEquals(2, once.size)
        assertEquals(once, ensureFavorites(once))
    }

    @Test fun favorites_existingFavoritesKeepTheirTracks() {
        val fav = Playlist(id = FAVORITES_ID, name = FAVORITES_NAME, trackUris = listOf("a", "b"))
        assertEquals(listOf("a", "b"), ensureFavorites(listOf(fav)).first().trackUris)
    }

    // ---------- آمار ----------
    @Test fun stats_roundTrip() {
        val stats = mapOf("a" to PlayStat(3, 100L), "b" to PlayStat(1, 5L))
        assertEquals(stats, StatsCodec.decode(StatsCodec.encode(stats)))
    }

    @Test fun stats_corruptOrEmptyGivesEmptyMap() {
        assertTrue(StatsCodec.decode(null).isEmpty())
        assertTrue(StatsCodec.decode("[").isEmpty())
        assertTrue(StatsCodec.decode("{}").isEmpty())
    }

    // ---------- پاک‌سازی مقدارهای ذخیره‌شده ----------
    @Test fun sanitizeRepeatMode_rejectsInvalid() {
        assertEquals(0, sanitizeRepeatMode(-1))
        assertEquals(0, sanitizeRepeatMode(3))
        assertEquals(0, sanitizeRepeatMode(0))
        assertEquals(1, sanitizeRepeatMode(1))
        assertEquals(2, sanitizeRepeatMode(2))
    }

    @Test fun sanitizeIndex_staysInsideQueue() {
        assertEquals(0, sanitizeIndex(5, 0))
        assertEquals(0, sanitizeIndex(-3, 4))
        assertEquals(3, sanitizeIndex(99, 4))
        assertEquals(2, sanitizeIndex(2, 4))
    }
}
