package com.explorer.fileexplorer.feature.editor

import kotlin.test.Test
import kotlin.test.assertEquals

class ImageRotationTest {
    @Test
    fun missingOrUndefinedOrientationTurnsToNinetyDegrees() {
        // EXIF orientation 6 is "rotate 90 degrees clockwise to display".
        assertEquals(6, ImageRotation.orientationAfterClockwiseTurn(0))
        assertEquals(6, ImageRotation.orientationAfterClockwiseTurn(1))
        assertEquals(6, ImageRotation.orientationAfterClockwiseTurn(42))
    }

    @Test
    fun turnsWalkThePlainAndMirroredCycles() {
        // Plain: 1 -> 6 -> 3 -> 8 -> 1. Mirrored: 2 -> 7 -> 4 -> 5 -> 2.
        assertEquals(listOf(3, 8, 1), listOf(6, 3, 8).map(ImageRotation::orientationAfterClockwiseTurn))
        assertEquals(listOf(7, 4, 5, 2), listOf(2, 7, 4, 5).map(ImageRotation::orientationAfterClockwiseTurn))
    }
}
