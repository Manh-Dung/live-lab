package com.livelab.app.adapter

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TextureLeasesTest {
    @Test
    fun onlyReturnedSlotCanBeBorrowedAgain() {
        val pool = TextureLeases()
        val leases = List(3) { checkNotNull(pool.acquire()) }
        assertNull(pool.acquire())
        assertEquals(1L, pool.dropped)
        assertEquals(3, pool.peak)
        pool.release(leases[1])
        val next = checkNotNull(pool.acquire())
        assertEquals(leases[1].index, next.index)
        pool.release(leases[1])
        assertNull(pool.acquire())
        (leases + next).forEach(pool::release)
        assertEquals(0, pool.inUse)
    }

    @Test
    fun invalidationDoesNotFreeHeldFramesOrLetThemPublish() {
        val pool = TextureLeases()
        val previous = checkNotNull(pool.acquire())
        pool.invalidate()
        val current = checkNotNull(pool.acquire())
        assertFalse(pool.accept(previous))
        assertTrue(pool.accept(current))
        assertEquals(2, pool.inUse)
        pool.release(previous)
        assertEquals(1, pool.inUse)
        pool.release(current)
        assertEquals(0, pool.inUse)
    }

    @Test
    fun lateCallbacksCannotOvertakeANewerFrameOrPassthrough() {
        val pool = TextureLeases()
        val a = checkNotNull(pool.acquire())
        val b = checkNotNull(pool.acquire())
        assertTrue(pool.accept(b))
        assertFalse(pool.accept(a))
        val c = checkNotNull(pool.acquire())
        pool.invalidate()
        assertFalse(pool.accept(c))
    }
}
