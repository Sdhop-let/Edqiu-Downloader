package com.ed.edqiu.ui.screens

internal class MediaLibraryAutoScanCoordinator {
    var isScanning: Boolean = false
        private set

    /** scan returns whether the downstream worker actually accepted this request. */
    fun requestScan(scan: (onComplete: () -> Unit) -> Boolean): Boolean {
        if (isScanning) return false
        isScanning = true
        val accepted = scan {
            isScanning = false
        }
        if (!accepted) isScanning = false
        return accepted
    }
}
