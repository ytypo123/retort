package app.reactiondrawer.ui

import app.reactiondrawer.media.EditRecipe
import org.junit.Assert.assertEquals
import org.junit.Test

class CropEdgeTest {
    @Test fun movingAnEdgeClampsBeforeItCrossesTheOppositeEdge() {
        val original = EditRecipe(left = .2f, top = .25f, right = .8f, bottom = .75f, turns = 1, caption = "Hi")
        assertEquals(original.copy(left = .8f - .01f), original.withCropEdge(CropEdge.Left, 1f))
        assertEquals(original.copy(top = .75f - .01f), original.withCropEdge(CropEdge.Top, 1f))
        assertEquals(original.copy(right = .2f + .01f), original.withCropEdge(CropEdge.Right, 0f))
        assertEquals(original.copy(bottom = .25f + .01f), original.withCropEdge(CropEdge.Bottom, 0f))
    }

    @Test fun cropEdgesCanExpandAPreviouslySavedNarrowCrop() {
        val narrow = EditRecipe(left = .001f, top = .997f, right = .003f, bottom = .999f)
        assertEquals(narrow.copy(left = 0f), narrow.withCropEdge(CropEdge.Left, -.02f))
        assertEquals(narrow.copy(bottom = 1f), narrow.withCropEdge(CropEdge.Bottom, 1.02f))
    }
}
