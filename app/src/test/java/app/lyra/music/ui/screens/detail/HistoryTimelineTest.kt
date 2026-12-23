package app.lyra.music.ui.screens.detail

import app.lyra.music.data.HistoryEntry
import app.lyra.music.data.ListeningHistoryStore
import app.lyra.music.data.Music
import app.lyra.music.data.MusicKind
import app.lyra.music.data.MusicSource
import app.lyra.music.data.source
import java.io.File
import java.nio.file.Files
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HistoryTimelineTest {
    private fun track(
        id: String,
        title: String = id,
        artist: String = "Artist",
        album: String = "",
        durationMs: Int = 200_000,
        mediaUri: String? = null,
    ) = Music(
        id = id,
        title = title,
        subtitle = artist,
        kind = MusicKind.Track,
        album = album,
        durationMs = durationMs,
        mediaUri = mediaUri,
    )

    @Test
    fun groupsByLocalDateAcrossMidnightBoundary() {
        val ist = ZoneId.of("Asia/Kolkata")
        val today = LocalDate.of(2026, 12, 20)
        val afterMidnight = ZonedDateTime.of(2026, 12, 20, 0, 0, 0, 0, ist).toInstant().toEpochMilli()
        val beforeMidnight = ZonedDateTime.of(2026, 12, 19, 23, 59, 59, 999_000_000, ist).toInstant().toEpochMilli()
        val twoDaysAgo = ZonedDateTime.of(2026, 12, 18, 14, 30, 0, 0, ist).toInstant().toEpochMilli()
        val previousYear = ZonedDateTime.of(2025, 12, 25, 10, 0, 0, 0, ist).toInstant().toEpochMilli()

        val entries = listOf(
            HistoryEntry(track("spotify:track:t1"), afterMidnight),
            HistoryEntry(track("ytm:track:t2"), beforeMidnight),
            HistoryEntry(track("local:track:t3"), twoDaysAgo),
            HistoryEntry(track("spotify:track:t4"), previousYear),
        )

        val groups = groupHistoryByLocalDate(
            entries = entries,
            today = today,
            zone = ist,
            todayLabel = "Today",
            yesterdayLabel = "Yesterday",
            locale = Locale.ENGLISH,
        )

        assertEquals(4, groups.size)
        assertEquals("Today", groups[0].label)
        assertEquals(listOf("spotify:track:t1"), groups[0].entries.map { it.track.id })
        assertEquals("Yesterday", groups[1].label)
        assertEquals(listOf("ytm:track:t2"), groups[1].entries.map { it.track.id })
        assertEquals("Friday, 18 December", groups[2].label)
        assertEquals(listOf("local:track:t3"), groups[2].entries.map { it.track.id })
        assertEquals("Thursday, 25 December 2025", groups[3].label)
        assertEquals(listOf("spotify:track:t4"), groups[3].entries.map { it.track.id })
    }

    @Test
    fun filtersBySourceWithoutDuplicatingOrAlteringOrder() {
        val entries = listOf(
            HistoryEntry(track("spotify:track:s1"), 4_000L),
            HistoryEntry(track("ytm:track:y1"), 3_000L),
            HistoryEntry(track("local:track:101", mediaUri = "content://media/audio/101"), 2_000L),
            HistoryEntry(track("addon:srv:1"), 1_000L),
        )

        // Pass out-of-order to verify descending sort is enforced.
        val unordered = listOf(entries[2], entries[0], entries[3], entries[1])

        assertEquals(
            listOf("spotify:track:s1", "ytm:track:y1", "local:track:101", "addon:srv:1"),
            filterHistoryEntries(unordered, HistorySourceFilter.ALL, "").map { it.track.id },
        )
        assertEquals(
            listOf("local:track:101"),
            filterHistoryEntries(unordered, HistorySourceFilter.LOCAL, "").map { it.track.id },
        )
        assertEquals(
            listOf("ytm:track:y1"),
            filterHistoryEntries(unordered, HistorySourceFilter.YOUTUBE, "").map { it.track.id },
        )
        assertEquals(
            listOf("spotify:track:s1"),
            filterHistoryEntries(unordered, HistorySourceFilter.SPOTIFY, "").map { it.track.id },
        )
    }

    @Test
    fun searchesTitleArtistAndAlbumWithinSelectedSource() {
        val entries = listOf(
            HistoryEntry(track("spotify:track:1", title = "Starlight", artist = "Muse", album = "Black Holes"), 3_000L),
            HistoryEntry(track("ytm:track:2", title = "Skyfall", artist = "Adele", album = "Skyfall Single"), 2_000L),
            HistoryEntry(track("local:track:3", title = "Rain", artist = "Starlight Band", album = "Acoustic"), 1_000L),
        )

        assertEquals(
            listOf("spotify:track:1", "local:track:3"),
            filterHistoryEntries(entries, HistorySourceFilter.ALL, "  starlight ").map { it.track.id },
        )
        assertEquals(
            listOf("spotify:track:1"),
            filterHistoryEntries(entries, HistorySourceFilter.SPOTIFY, "black holes").map { it.track.id },
        )
        assertTrue(filterHistoryEntries(entries, HistorySourceFilter.YOUTUBE, "black holes").isEmpty())
        assertEquals(
            listOf("ytm:track:2"),
            filterHistoryEntries(entries, HistorySourceFilter.YOUTUBE, "adele").map { it.track.id },
        )
    }

    @Test
    fun paginatesLargeHistoriesCleanly() {
        val entries = (1..130).map { i -> HistoryEntry(track("spotify:track:$i"), i * 1_000L) }
        val page1 = paginateHistory(entries, HISTORY_PAGE_SIZE)
        assertEquals(HISTORY_PAGE_SIZE, page1.items.size)
        assertTrue(page1.hasMore)

        val page3 = paginateHistory(entries, HISTORY_PAGE_SIZE * 3)
        assertEquals(130, page3.items.size)
        assertFalse(page3.hasMore)
    }

    @Test
    fun formatsTrackSubtitleGracefully() {
        assertEquals("Muse • Black Holes", historyTrackSubtitle("Muse", "Black Holes"))
        assertEquals("Muse", historyTrackSubtitle("Muse", "Muse"))
        assertEquals("Muse", historyTrackSubtitle("Muse", "  "))
        assertEquals("Black Holes", historyTrackSubtitle("", "Black Holes"))
        assertEquals("", historyTrackSubtitle("", ""))
    }

    @Test
    fun picksDistinctStackArtworksMatchingDayDepth() {
        val single = listOf(
            HistoryEntry(track("t1").copy(imageUrl = "https://img/1.jpg"), 1_000L),
        )
        assertEquals(listOf("https://img/1.jpg"), pickHistoryStackArtworks(single))

        val many = listOf(
            HistoryEntry(track("t1").copy(imageUrl = "https://img/1.jpg"), 4_000L),
            HistoryEntry(track("t2").copy(imageUrl = "https://img/1.jpg"), 3_000L),
            HistoryEntry(track("t3").copy(imageUrl = "https://img/2.jpg"), 2_000L),
            HistoryEntry(track("t4").copy(imageUrl = "https://img/3.jpg"), 1_000L),
        )
        assertEquals(
            listOf("https://img/1.jpg", "https://img/2.jpg", "https://img/3.jpg"),
            pickHistoryStackArtworks(many),
        )

        val duplicateArt = listOf(
            HistoryEntry(track("t1").copy(imageUrl = "https://img/same.jpg"), 2_000L),
            HistoryEntry(track("t2").copy(imageUrl = "https://img/same.jpg"), 1_000L),
        )
        assertEquals(
            listOf("https://img/same.jpg", "https://img/same.jpg"),
            pickHistoryStackArtworks(duplicateArt),
        )
    }

    @Test
    fun exportsAndRestoresHistoryJsonLinesAcrossReinstall() {
        val originalDir: File = Files.createTempDirectory("lyra-history-orig").toFile()
        val reinstalledDir: File = Files.createTempDirectory("lyra-history-new").toFile()
        try {
            val baseTime = 1_797_600_000_000L
            var changeNotifications = 0
            val origStore = ListeningHistoryStore(originalDir).apply {
                onChanged = { changeNotifications++ }
            }
            origStore.recordChecked(track("spotify:track:a", title = "Song A"), at = baseTime)
            origStore.recordChecked(track("ytm:track:b", title = "Song B"), at = baseTime + 60_000L)
            assertEquals(2, changeNotifications)

            val exportedLines = origStore.exportJsonLines().lines().filter(String::isNotBlank)
            assertEquals(2, exportedLines.size)

            // Simulate uninstall (clear) — clearing must NOT trigger backup overwrite notification.
            origStore.clear()
            assertEquals(2, changeNotifications)

            // Simulate fresh reinstall store + merge with a corrupt line present.
            val newStore = ListeningHistoryStore(reinstalledDir)
            newStore.recordChecked(track("spotify:track:c", title = "Song C"), at = baseTime + 120_000L)
            val added = newStore.mergeJsonLines(exportedLines + listOf("{not-json"))
            assertEquals(2, added)
            assertEquals(
                listOf("spotify:track:c", "ytm:track:b", "spotify:track:a"),
                newStore.entries.value.map { it.track.id },
            )

            // Re-importing the same backup is idempotent (0 newly added entries).
            assertEquals(0, newStore.mergeJsonLines(exportedLines))
        } finally {
            originalDir.deleteRecursively()
            reinstalledDir.deleteRecursively()
        }
    }

    @Test
    fun persistsHistoryAcrossStoreRecreationAndDeduplicatesRepeats() {
        val tempDir: File = Files.createTempDirectory("lyra-history-test").toFile()
        try {
            val baseTime = 1_797_500_000_000L
            val localTrack = track("local:track:42", title = "Local Song", artist = "Local Artist", album = "Phone Album", mediaUri = "content://media/audio/42")
            val ytmTrack = track("ytm:track:abc", title = "YTM Song", artist = "YTM Artist")
            val spotifyTrack = track("spotify:track:xyz", title = "Spotify Song", artist = "Spotify Artist")

            val firstStore = ListeningHistoryStore(tempDir)
            assertTrue(firstStore.recordChecked(spotifyTrack, at = baseTime))
            // Same track within its playback window is not duplicated.
            assertTrue(firstStore.recordChecked(spotifyTrack, at = baseTime + 15_000L))
            assertTrue(firstStore.recordChecked(ytmTrack, at = baseTime + 30_000L))
            assertTrue(firstStore.recordChecked(localTrack, at = baseTime + 60_000L))
            assertEquals(3, firstStore.entries.value.size)

            // Recreate store instance from disk (simulates app restart).
            val reloadedStore = ListeningHistoryStore(tempDir)
            reloadedStore.load()
            val reloaded = reloadedStore.entries.value
            assertEquals(3, reloaded.size)
            assertEquals(listOf("local:track:42", "ytm:track:abc", "spotify:track:xyz"), reloaded.map { it.track.id })
            assertEquals(MusicSource.Local, reloaded[0].track.source)
            assertEquals("content://media/audio/42", reloaded[0].track.mediaUri)
            assertEquals(MusicSource.YouTubeMusic, reloaded[1].track.source)
            assertEquals(MusicSource.Spotify, reloaded[2].track.source)
        } finally {
            tempDir.deleteRecursively()
        }
    }
}
