package com.cronosmanager.app.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Tracks active file copy/move/delete transfers so the live Tasks tab can display them. */
object LiveTaskStore {
    private val _transfer = MutableStateFlow<TransferProgress?>(null)
    val transfer = _transfer.asStateFlow()

    fun updateTransfer(progress: TransferProgress?) {
        _transfer.value = progress
    }
}
