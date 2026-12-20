package com.cronosmanager.app.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

data class CompressionTaskState(
    val fileName: String,
    val formatLabel: String,
    val done: Long = 0L,
    val total: Long = 0L,
    val speedBps: Long = 0L,
    val current: String? = null,
)

/** Tracks active file copy/move/delete transfers and archive compressions so the live Tasks tab can display them. */
object LiveTaskStore {
    private val _transfer = MutableStateFlow<TransferProgress?>(null)
    val transfer = _transfer.asStateFlow()

    private val _compression = MutableStateFlow<CompressionTaskState?>(null)
    val compression = _compression.asStateFlow()

    fun updateTransfer(progress: TransferProgress?) {
        _transfer.value = progress
    }

    fun updateCompression(state: CompressionTaskState?) {
        _compression.value = state
    }
}
