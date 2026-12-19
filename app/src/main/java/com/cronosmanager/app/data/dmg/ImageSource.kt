package com.cronosmanager.app.data.dmg

import java.io.Closeable
import java.io.File
import java.io.RandomAccessFile

interface ImageSource : Closeable {
    val way: String
    fun length(): Long
    fun read(at: Long, buf: ByteArray, off: Int, len: Int)
    val others: List<ImageSource> get() = emptyList()
    fun note(line: String) {}
}

open class FileSource(file: File, override val way: String = "file") : ImageSource {
    private val raf = RandomAccessFile(file, "r")
    override fun length(): Long = raf.length()
    override fun read(at: Long, buf: ByteArray, off: Int, len: Int) {
        raf.seek(at)
        raf.readFully(buf, off, len)
    }
    override fun close() = raf.close()
}
