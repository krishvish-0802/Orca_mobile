package com.orcamobile.feature.prepare

import com.orcamobile.core.model.ToolpathFeature
import com.orcamobile.core.model.ToolpathPoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PreviewMovesTest {

    @Test
    fun aLayerPlaysItsTimeSpedUpWithinLimits() {
        assertEquals(3f, layerPlaySeconds(60f), 0.001f)
        assertEquals(1.5f, layerPlaySeconds(2f), 0.001f)
        assertEquals(8f, layerPlaySeconds(3600f), 0.001f)
        // Not known yet: a few seconds.
        assertEquals(3f, layerPlaySeconds(null), 0.001f)
    }

    @Test
    fun thePlayHeadMovesByTheShareOfTheLayerPlayed() {
        assertEquals(0.5f, playStep(0.25f, 1f, 4f), 0.001f)
        assertTrue(playStep(0.9f, 1f, 4f) >= 1f)
    }

    @Test
    fun playingAWholeLayerStartsFromItsBeginning() {
        val moves = PreviewMoves()
        moves.togglePlay()
        assertTrue(moves.playing)
        assertEquals(0f, moves.position)
        moves.togglePlay()
        assertFalse(moves.playing)
    }

    @Test
    fun scrubbingStopsPlayingAndClosesTheTappedLine() {
        val moves = PreviewMoves()
        moves.togglePlay()
        moves.picked = point()
        moves.scrub(1.4f)
        assertFalse(moves.playing)
        assertEquals(1f, moves.position)
        assertNull(moves.picked)
    }

    @Test
    fun movingTheLayersShowsTheWholeTopLayerAgain() {
        val moves = PreviewMoves()
        moves.scrub(0.3f)
        moves.picked = point()
        moves.layersMoved()
        assertEquals(1f, moves.position)
        assertNull(moves.picked)
    }

    private fun point() = ToolpathPoint(
        x = 0f, y = 0f, z = 0.2f, feature = ToolpathFeature.OuterWall, travel = false, speed = 200f, actualSpeed = 180f,
        flow = 12f, width = 0.42f, height = 0.2f, fanPercent = 100f, temperature = 220f, layer = 0, layerZ = 0.2f,
        layerTimeSeconds = 30f, elapsedSeconds = 40f, extruder = 0,
    )
}
