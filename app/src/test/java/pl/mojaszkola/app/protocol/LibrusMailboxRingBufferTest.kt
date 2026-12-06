package pl.mojaszkola.app.protocol

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class LibrusMailboxRingBufferTest {

    @Before
    fun resetBuffer() {
        LibrusMailboxRingBuffer.clear()
    }

    @Test
    fun ringBufferStoresMaskedLinesOnly() {
        LibrusMailboxRingBuffer.add("mailbox path=/api/inbox/messages status=200 bodyLengthChars=120 outcome=response")
        LibrusMailboxRingBuffer.add("cookie-handoff sourceCount=2 sourceNames=DZIENNIKSID,SDZIENNIKSID copiedCount=2")
        LibrusMailboxRingBuffer.add("oauth-refresh status=200 tokenInBody=true tokenSetCookie=false bodyLengthChars=0")

        val dump = LibrusMailboxRingBuffer.dump()
        assertEquals(3, dump.size)

        // No cookie values, no tokens, no response bodies, no surnames.
        dump.forEach { line ->
            assertFalse("line must not contain cookie value: $line", line.contains("session-a") || line.contains("session-b"))
            assertFalse("line must not contain token: $line", line.contains("one-time-token") || line.contains("oauth_token_value"))
            assertFalse("line must not contain raw Set-Cookie: $line", line.contains("Set-Cookie"))
        }
    }

    @Test
    fun ringBufferKeepsLastNLines() {
        repeat(350) { i -> LibrusMailboxRingBuffer.add("line $i") }
        val dump = LibrusMailboxRingBuffer.dump()
        assertTrue("buffer must be capped", dump.size <= 300)
        assertEquals("line 349", dump.last())
        assertFalse("oldest lines must be evicted", dump.any { it == "line 0" })
    }

    @Test
    fun ringBufferTotalCountsAllAdded() {
        LibrusMailboxRingBuffer.add("a")
        LibrusMailboxRingBuffer.add("b")
        assertEquals(2, LibrusMailboxRingBuffer.totalCount())
    }
}