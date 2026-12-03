package com.ed.edqiu.ui.screens

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaLibraryAutoScanCoordinatorTest {

    @Test
    fun downstreamRejectedRequestReleasesCoordinatorForRetry() {
        val coordinator = MediaLibraryAutoScanCoordinator()
        var accepted = coordinator.requestScan { false }
        assertFalse(accepted)
        assertFalse(coordinator.isScanning)

        var finish: (() -> Unit)? = null
        accepted = coordinator.requestScan { onComplete ->
            finish = onComplete
            true
        }
        assertTrue(accepted)
        assertTrue(coordinator.isScanning)
        finish?.invoke()
        assertFalse(coordinator.isScanning)
    }

    @Test
    fun blocksDuplicateScansUntilCurrentScanCompletes() {
        val coordinator = MediaLibraryAutoScanCoordinator()
        var scanCount = 0
        var finishScan: (() -> Unit)? = null

        assertTrue(
            coordinator.requestScan { onComplete ->
                scanCount++
                finishScan = onComplete
                true
            }
        )
        assertFalse(
            coordinator.requestScan {
                scanCount++
                false
            }
        )

        finishScan?.invoke()

        assertTrue(
            coordinator.requestScan { onComplete ->
                scanCount++
                onComplete()
                true
            }
        )
        assertFalse(coordinator.isScanning)
        org.junit.Assert.assertEquals(2, scanCount)
    }
}
