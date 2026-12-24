package com.explorer.fileexplorer.feature.browser

import kotlin.test.Test
import kotlin.test.assertEquals

class FolderErrorPolicyTest {

    @Test
    fun `a failed listing over the previous folder's files shows a banner`() {
        // The Shizuku Android/data report: the old folder stayed listed and the error went nowhere.
        assertEquals(
            FolderErrorPlacement.BANNER,
            FolderErrorPolicy.placement(filesEmpty = false, isLoading = false, error = "Unable to open folder: x"),
        )
    }

    @Test
    fun `an error with nothing listed stays in the empty state`() {
        assertEquals(
            FolderErrorPlacement.EMPTY_STATE,
            FolderErrorPolicy.placement(filesEmpty = true, isLoading = false, error = "Unable to open folder: x"),
        )
    }

    @Test
    fun `an error while a reload spins is still shown`() {
        assertEquals(
            FolderErrorPlacement.BANNER,
            FolderErrorPolicy.placement(filesEmpty = true, isLoading = true, error = "Unable to open folder: x"),
        )
    }

    @Test
    fun `no error shows nothing`() {
        assertEquals(FolderErrorPlacement.NONE, FolderErrorPolicy.placement(filesEmpty = false, isLoading = false, error = null))
        assertEquals(FolderErrorPlacement.NONE, FolderErrorPolicy.placement(filesEmpty = true, isLoading = false, error = " "))
    }
}
