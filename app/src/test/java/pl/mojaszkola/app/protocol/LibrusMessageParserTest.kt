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
    fun parsesMessageDetailAndDecodesBase64HtmlBody() {
        val body = java.util.Base64.getEncoder().encodeToString("<Content><p>Dziękuję za wiadomość.</p><p>Do zobaczenia.</p></Content>".toByteArray())
        val payload = Json.parseToJsonElement(
            """{"data":{"messageId":"77","Subject":"Odpowiedź","Sender":{"Name":"Anna"},"SendDate":"2026-12-05","Body":"$body","ReadDate":"2026-12-05"}}"""
        )

        val detail = LibrusMessageParser.parseDetail(payload, "w-77", LibrusMessageFolder.INBOX)

        assertEquals("w-77", detail?.summary?.id)
        assertEquals("Anna", detail?.summary?.sender)
        assertTrue(detail?.summary?.isRead == true)
        assertTrue(detail?.body?.contains("Dziękuję za wiadomość.") == true)
        assertTrue(detail?.body?.contains("Do zobaczenia.") == true)
    }

    @Test
    fun parsesLegacyHtmlMessageDetailWithoutLeakingMarkup() {
        val html = """<table><tr><td>Nadawca</td><td>Anna Nowak</td></tr><tr><td>Temat</td><td>Plan</td></tr><tr><td>Wysłano</td><td>2026-12-05</td></tr></table><div class="container-message-content"><p>Treść &amp; szczegóły</p></div>"""
        val detail = LibrusMessageParser.parseHtmlDetail(html, "55", LibrusMessageFolder.INBOX)
        assertEquals("Anna Nowak", detail?.summary?.sender)
        assertEquals("Plan", detail?.summary?.subject)
        assertEquals("2026-12-05", detail?.summary?.sentAt)
        assertEquals("Treść & szczegóły", detail?.body)
        assertFalse(detail?.body?.contains("<p>") == true)
    }

    @Test
    fun falseReadDateDoesNotMarkMessageAsRead() {
        val payload = Json.parseToJsonElement(
            """{"data":[{"Id":"12","Subject":"Nowa wiadomość","ReadDate":false}]}"""
        )

        val messages = LibrusMessageParser.parse(payload, LibrusMessageFolder.INBOX)

        assertEquals(1, messages.size)
        assertFalse(messages.single().isRead)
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

    @Test
    fun parsesLegacyInboxRowIdsAndRecipientPayloads() {
        val html = """<table><tr><td><a href="/wiadomosci/1/5/123">Jan Kowalski</a></td><td><a href="/wiadomosci/1/5/123">Temat wiadomości</a></td><td>2026-12-05 10:30</td></tr></table>"""
        val inbox = LibrusMessageParser.parseInboxHtml(html, LibrusMessageFolder.INBOX)
        assertEquals("5-123", inbox.single().id)
        assertEquals("Jan Kowalski", inbox.single().sender)
        assertEquals("Temat wiadomości", inbox.single().subject)

        val recipients = LibrusMessageParser.parseRecipientsHtml(
            """<div class="line0"><input type="checkbox" name="DoKogo[]" value="12345"><label>Jan Kowalski</label></div>""",
            "Nauczyciele",
            "nauczyciel"
        )
        assertEquals("12345", recipients.single().id)
        assertEquals("Jan Kowalski", recipients.single().name)

        val jsonRecipients = LibrusMessageParser.parseRecipientsPayload(
            Json.parseToJsonElement("""{"data":[{"Id":"12345","Name":"Jan Kowalski"}]}"""),
            "Nauczyciele",
            "nauczyciel"
        )
        assertEquals(recipients.single().name, jsonRecipients.single().name)
    }

}
