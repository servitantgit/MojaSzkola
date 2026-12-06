package pl.mojaszkola.app.protocol

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LibrusMessageParserTest {
    @Test
    fun parsesObservedInboxFieldsAndNestedDataArray() {
        val payload = Json.parseToJsonElement(
            """{"data":{"messages":[{"messageId":"w-103","Subject":"Wycieczka – zgoda","Sender":{"FirstName":"Anna","LastName":"Nowak","Id":42},"SendDate":"2026-12-05 10:30","ReadDate":null,"HasAttachments":true},{"id":104,"topic":"Zebranie","sender":"Sekretariat","readDate":"2026-12-04"}]}}"""
        )

        val messages = LibrusMessageParser.parse(payload, LibrusMessageFolder.INBOX)

        assertEquals(2, messages.size)
        assertEquals("w-103", messages[0].id)
        assertEquals("Wycieczka – zgoda", messages[0].subject)
        assertEquals("Anna Nowak", messages[0].sender)
        assertEquals("42", messages[0].senderId)
        assertFalse(messages[0].isRead)
        assertTrue(messages[0].hasAttachments)
        assertTrue(messages[1].isRead)
        assertEquals("Sekretariat", messages[1].sender)
    }

    @Test
    fun validEmptyArrayRemainsEmptyAndDoesNotInventMessages() {
        val payload = Json.parseToJsonElement("""{"data":[]}""")
        assertTrue(LibrusMessageParser.parse(payload, LibrusMessageFolder.INBOX).isEmpty())
    }

    @Test
    fun skipsEntriesWithoutStableMessageId() {
        val payload = Json.parseToJsonElement("""{"Messages":[{"Subject":"No id"},{"Id":"0"},{"Id":"5","Subject":"Valid"}]}""")
        val messages = LibrusMessageParser.parse(payload, LibrusMessageFolder.INBOX)
        assertEquals(listOf("5"), messages.map { it.id })
    }
}
