package com.livelab.app.adapter

/** A ticket survives its EGL generation until WebRTC drops the last reference. */
internal class TextureLeases {
    class Ticket(val index: Int, val sequence: Long)

    private val slots = arrayOfNulls<Ticket>(CAPACITY)
    private var sequence = 0L
    private var delivered = 0L
    private var cursor = 0

    @Volatile var inUse = 0
        private set
    @Volatile var peak = 0
        private set
    @Volatile var returned = 0L
        private set
    @Volatile var dropped = 0L
        private set
    @Volatile var stale = 0L
        private set

    @Synchronized
    fun acquire(): Ticket? {
        repeat(CAPACITY) {
            val index = cursor
            cursor = (cursor + 1) % CAPACITY
            if (slots[index] == null) {
                val ticket = Ticket(index, ++sequence)
                slots[index] = ticket
                inUse++
                peak = maxOf(peak, inUse)
                return ticket
            }
        }
        dropped++
        return null
    }

    @Synchronized
    fun accept(ticket: Ticket): Boolean {
        if (slots[ticket.index] !== ticket || ticket.sequence <= delivered) {
            stale++
            return false
        }
        delivered = ticket.sequence
        return true
    }

    @Synchronized
    fun invalidate() {
        delivered = sequence
    }

    @Synchronized
    fun release(ticket: Ticket) {
        if (slots[ticket.index] !== ticket) return
        slots[ticket.index] = null
        inUse--
        returned++
    }

    companion object {
        const val CAPACITY = 3
    }
}
