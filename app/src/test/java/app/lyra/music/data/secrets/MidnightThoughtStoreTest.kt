package app.lyra.music.data.secrets

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class MidnightThoughtStoreTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun noteCanBeCreatedEditedSavedReloadedAndDeletedLocally() {
        val dir = tempFolder.newFolder("midnight-thought-crud")
        val store = MidnightThoughtStore.createForStorageDir(dir)
        assertNull(store.note.value)

        val created = store.saveNote("Listening to ambient rain at 1 AM.", nowMs = 10_000L)
        assertEquals("Listening to ambient rain at 1 AM.", created?.content)
        store.flush()

        val reloaded = MidnightThoughtStore.createForStorageDir(dir)
        assertEquals("Listening to ambient rain at 1 AM.", reloaded.note.value?.content)
        assertEquals(10_000L, reloaded.note.value?.updatedAtMs)

        reloaded.saveNote("Edited: drifting off to late-night strings.", nowMs = 20_000L)
        reloaded.flush()

        val reloadedEdited = MidnightThoughtStore.createForStorageDir(dir)
        assertEquals("Edited: drifting off to late-night strings.", reloadedEdited.note.value?.content)
        assertEquals(20_000L, reloadedEdited.note.value?.updatedAtMs)

        reloadedEdited.deleteNote()
        assertNull(reloadedEdited.note.value)

        val reloadedDeleted = MidnightThoughtStore.createForStorageDir(dir)
        assertNull(reloadedDeleted.note.value)
    }

    @Test
    fun characterLimitClampsInputSafely() {
        val dir = tempFolder.newFolder("midnight-thought-limit")
        val store = MidnightThoughtStore.createForStorageDir(dir)

        val oversized = "a".repeat(350)
        assertEquals(0, remainingMidnightThoughtChars(clampMidnightThoughtText(oversized)))

        val saved = store.saveNote(oversized, nowMs = 5_000L)
        assertEquals(MIDNIGHT_THOUGHT_MAX_CHARS, saved?.content?.length)
        store.flush()

        val reloaded = MidnightThoughtStore.createForStorageDir(dir)
        assertEquals(MIDNIGHT_THOUGHT_MAX_CHARS, reloaded.note.value?.content?.length)
    }

    @Test
    fun corruptStorageRecoversCleanlyAndBlankSaveClearsNote() {
        val dir = tempFolder.newFolder("midnight-thought-corrupt")
        File(dir, "lyra-midnight-thought.json").writeText("{corrupted-note-json")

        val store = MidnightThoughtStore.createForStorageDir(dir)
        assertNull(store.note.value)

        store.saveNote("Quiet thought", nowMs = 1_000L)
        store.flush()
        assertTrue(store.note.value != null)

        assertNull(store.saveNote("    \n  "))
        assertNull(store.note.value)
    }
}
