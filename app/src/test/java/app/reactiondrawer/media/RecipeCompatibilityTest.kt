package app.reactiondrawer.media

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class RecipeCompatibilityTest {
    // Fixed data represents an edit recipe already present in a version-1 library backup.
    private val archived = """{"version":1,"left":0.25,"top":0,"right":1,"bottom":0.75,"turns":2,"caption":"Wait…","captionAtTop":true}"""

    @Test fun versionOneRetainsCropRotationAndCaption() {
        val expected = EditRecipe(.25f, 0f, 1f, .75f, 2, "Wait…", true)
        assertEquals(expected, EditRecipe.fromJson(archived))
        assertEquals(expected, EditRecipe.fromJson(expected.toJson()))
        assertEquals(EditRecipe(), EditRecipe.fromJson(null))
    }

    @Test fun aNewerRecipeCannotSilentlyLoseEdits() {
        val future = archived.replace("\"version\":1", "\"version\":2")
        assertThrows(IllegalArgumentException::class.java) { EditRecipe.fromJson(future) }
    }

    @Test fun invalidCropCannotProduceAnEmptyRemix() {
        val collapsed = archived.replace("\"right\":1", "\"right\":0.25")
        assertThrows(IllegalArgumentException::class.java) { EditRecipe.fromJson(collapsed) }
    }
}
