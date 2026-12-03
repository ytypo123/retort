package app.reactiondrawer.verification

import android.content.Intent
import android.os.SystemClock
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.reactiondrawer.MainActivity
import app.reactiondrawer.data.Library
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class ShareEntryPointTest {
    @Test fun activityImportsPlainTextOnceAcrossRecreation() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val library = Library(context)
        // Text-only notes have no URL or media hash to hide a repeated import.
        val text = "Reaction notes ${UUID.randomUUID()}"
        val intent = Intent(context, MainActivity::class.java).apply {
            action = Intent.ACTION_SEND
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, text)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        try {
            ActivityScenario.launch<MainActivity>(intent).use { scenario ->
                val deadline = SystemClock.elapsedRealtime() + 15_000
                while (library.search(text).isEmpty() && SystemClock.elapsedRealtime() < deadline) {
                    SystemClock.sleep(100)
                }
                val note = library.search(text).single()
                assertTrue(note.inbox)
                assertTrue(note.sources.any { it.text == text })
                assertNull(note.file)
                scenario.recreate()
                InstrumentationRegistry.getInstrumentation().waitForIdleSync()
                assertEquals(listOf(note.id), library.search(text).map { it.id })
            }
        } finally {
            library.search(text).forEach { library.remove(it.id) }
        }
    }
}
