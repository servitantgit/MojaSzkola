package pl.mojaszkola.app.protocol

import java.util.concurrent.ArrayDeque
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicInteger

/**
 * Ring buffer for LibrusMailbox diagnostics events (debug-only).
 * Stores the last CAPACITY masked log lines (no cookie values, tokens, response bodies, or surnames).
 */
object LibrusMailboxRingBuffer {
    private const val CAPACITY = 300
    private val buffer = ArrayDeque<String>(CAPACITY)
    private val size = AtomicInteger(0)

    fun add(line: String) {
        synchronized(buffer) {
            if (buffer.size >= CAPACITY) buffer.removeFirst()
            buffer.addLast(line)
        }
        size.incrementAndGet()
    }

    fun dump(): List<String> = synchronized(buffer) { buffer.toList() }

    fun totalCount(): Int = size.get()
}