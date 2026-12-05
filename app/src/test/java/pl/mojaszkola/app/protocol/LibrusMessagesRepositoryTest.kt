package pl.mojaszkola.app.protocol

import java.io.IOException
import okhttp3.FormBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LibrusMessagesRepositoryTest {
    private val catalog = ProtocolCatalogValidator().validate(
        """
        {
          "catalogFormatVersion":"1.0",
          "protocolId":"librus-synergia",
          "protocolVersion":"1.0.0",
          "minimumEngineVersion":"1.0.0",
          "baseUrls":{"messages":"https://wiadomosci.librus.pl/api","gateway":"https://synergia.librus.pl/gateway/api/2.0","api-v2":"https://api.librus.pl/2.0","api-v3":"https://api.librus.pl/3.0"},
          "security":{"httpsOnly":true},
          "endpoints":[
            {"id":"messages-inbox","method":"GET","baseUrlId":"messages","path":"/inbox/messages","query":{"page":"page","limit":"limit","sort":"sort"}},
            {"id":"messages-unread-count","method":"GET","baseUrlId":"messages","path":"/inbox/unreadMessagesCount"},
            {"id":"messages-outbox","method":"GET","baseUrlId":"messages","path":"/outbox/messages","query":{"page":"page","limit":"limit","sort":"sort"}},
            {"id":"messages-outbox-detail","method":"GET","baseUrlId":"messages","path":"/outbox/messages/{id}"},
            {"id":"messages-sent-alternate","method":"GET","baseUrlId":"messages","path":"/sent/messages","query":{"page":"page","limit":"limit","sort":"sort"}},
            {"id":"messages-synergia-inbox","method":"GET","baseUrlId":"gateway","path":"/Messages","query":{"alternativeBody":"alternativeBody","changeNewLine":"changeNewLine","getAllTypes":"getAllTypes","page":"page","limit":"limit"}},
            {"id":"messages-synergia-detail","method":"GET","baseUrlId":"gateway","path":"/Messages/{id}"},
            {"id":"messages-synergia-inbox-api-v2","method":"GET","baseUrlId":"api-v2","path":"/Messages","query":{"alternativeBody":"alternativeBody","changeNewLine":"changeNewLine","getAllTypes":"getAllTypes","page":"page","limit":"limit"}},
            {"id":"messages-synergia-inbox-api-v3","method":"GET","baseUrlId":"api-v3","path":"/Messages","query":{"alternativeBody":"alternativeBody","changeNewLine":"changeNewLine","getAllTypes":"getAllTypes","page":"page","limit":"limit"}},
            {"id":"messages-synergia-detail-api-v2","method":"GET","baseUrlId":"api-v2","path":"/Messages/{id}"},
            {"id":"messages-synergia-detail-api-v3","method":"GET","baseUrlId":"api-v3","path":"/Messages/{id}"},
            {"id":"class-api-v2","method":"GET","baseUrlId":"api-v2","path":"/Classes"},
            {"id":"class-api-v3","method":"GET","baseUrlId":"api-v3","path":"/Classes"},
            {"id":"messages-detail","method":"GET","baseUrlId":"messages","path":"/inbox/messages/{id}"}
          ],
          "compatibility":{"engineApiLevel":1,"catalogExecutable":false,"arbitraryRemoteCode":false}
        }
        """.trimIndent()
    )
    private val endpoints = ProtocolEndpointCatalog.from(catalog)
    private val factory = ProtocolRequestFactory(endpoints, ProtocolUrlResolver(catalog, endpoints))

    private class MemoryCache : LibrusMessagesCache {
        var inbox: List<LibrusMessageSummary>? = null
        var sent: List<LibrusMessageSummary>? = null
        val details = mutableMapOf<String, LibrusMessageDetail>()
        override fun readInbox() = inbox
        override fun writeInbox(messages: List<LibrusMessageSummary>) { inbox = messages }
        override fun readSent() = sent
        override fun writeSent(messages: List<LibrusMessageSummary>) { sent = messages }
        override fun readMessage(id: String) = details[id]
        override fun writeMessage(message: LibrusMessageDetail) { details[message.id] = message }
    }

    @Test fun loadsInboxAndUnreadCountWithoutOpeningMessages() {
        val cache = MemoryCache()
        val repository = LibrusMessagesRepository(factory, LibrusAuthenticationExecutor { request ->
            when (request.url.encodedPath) {
                "/api/inbox/messages" -> {
                    assertEquals("date:DESC", request.url.queryParameter("sort"))
                    assertEquals("1", request.url.queryParameter("page"))
                    assertEquals("80", request.url.queryParameter("limit"))
                    LibrusAuthenticationHttpResponse(
                    200,
                    """{"data":[{"messageId":"17","senderName":"Jan Nowak","topic":"Spotkanie","content":"VGVzdA==","sendDate":"2026-12-04 10:00","readDate":null,"isAnyFileAttached":false}],"total":1}""",
                    "application/json", null, request.url
                    )
                }
                "/api/inbox/unreadMessagesCount" -> LibrusAuthenticationHttpResponse(
                    200, """{"data":{"inbox":3}}""", "application/json", null, request.url
                )
                else -> error("Unexpected endpoint: ${request.url}")
            }
        }, cache)

        val result = repository.loadInbox() as LibrusMessagesResult.Success
        assertEquals(1, result.messages.size)
        assertEquals("17", result.messages.single().id)
        assertEquals("Jan Nowak", result.messages.single().sender)
        assertEquals("Test", result.messages.single().preview)
        assertEquals(3, result.unreadCount)
        assertTrue(result.messages.single().isUnread)
        assertTrue(cache.details.isEmpty())
    }

    @Test fun loadsSentFolderSeparatelyAndCachesIt() {
        val cache = MemoryCache()
        val repository = LibrusMessagesRepository(factory, LibrusAuthenticationExecutor { request ->
            assertEquals("/api/outbox/messages", request.url.encodedPath)
            assertEquals("date:DESC", request.url.queryParameter("sort"))
            LibrusAuthenticationHttpResponse(
                200,
                """{"data":[{"messageId":"sent-9","recipientName":"Anna Kowalska","topic":"Odpowiedź","content":"VGVzdA==","sendDate":"2026-12-04 11:00","isAnyFileAttached":false}]}""",
                "application/json", null, request.url
            )
        }, cache)

        val result = repository.loadSent() as LibrusMessagesResult.Success

        assertEquals(1, result.messages.size)
        assertEquals("sent-9", result.messages.single().id)
        assertEquals("Anna Kowalska", result.messages.single().sender)
        assertEquals("Test", result.messages.single().preview)
        assertEquals(result.messages, cache.sent)
        assertEquals(null, cache.inbox)
    }

    @Test fun openingMessageLoadsDecodedBodyAndUpdatesCachedReadState() {
        val cache = MemoryCache()
        cache.inbox = listOf(LibrusMessageSummary("17", "Jan Nowak", "Spotkanie", "Treść", "2026-12-04", null))
        val repository = LibrusMessagesRepository(factory, LibrusAuthenticationExecutor { request ->
            assertEquals("/api/inbox/messages/17", request.url.encodedPath)
            LibrusAuthenticationHttpResponse(
                200,
                """{"data":{"messageId":"17","senderName":"Jan Nowak","topic":"Spotkanie","Message":"VGVzdCBtZXNzYWdl","sendDate":"2026-12-04 10:00","readDate":"2026-12-04 10:05","attachments":[]}}""",
                "application/json", null, request.url
            )
        }, cache)

        val result = repository.openMessage("17") as LibrusMessageDetailResult.Success
        assertEquals("Test message", result.message.body)
        assertEquals("2026-12-04 10:05", result.message.readAt)
        assertFalse(cache.inbox!!.single().isUnread)
    }

    @Test fun stripsWiadomosciLocalIdPrefixBeforeOpeningApiMessage() {
        val repository = LibrusMessagesRepository(factory, LibrusAuthenticationExecutor { request ->
            assertEquals("/api/inbox/messages/17", request.url.encodedPath)
            LibrusAuthenticationHttpResponse(
                200,
                """{"data":{"messageId":"17","senderName":"Jan Nowak","topic":"Spotkanie","Message":"VGVzdA=="}}""",
                "application/json", null, request.url
            )
        }, MemoryCache())

        val result = repository.openMessage("w-17") as LibrusMessageDetailResult.Success

        assertEquals("w-17", result.message.id)
        assertEquals("Test", result.message.body)
    }

    @Test fun opensSentMessageWithoutChangingInboxReadState() {
        val cache = MemoryCache()
        cache.inbox = listOf(LibrusMessageSummary("17", "Jan Nowak", "Spotkanie", "Treść", "2026-12-04", null))
        val repository = LibrusMessagesRepository(factory, LibrusAuthenticationExecutor { request ->
            assertEquals("/api/outbox/messages/sent-9", request.url.encodedPath)
            LibrusAuthenticationHttpResponse(
                200,
                """{"data":{"messageId":"sent-9","recipientName":"Anna Kowalska","topic":"Odpowiedź","Message":"VGVzdCBzZW50","sendDate":"2026-12-04 11:00","attachments":[]}}""",
                "application/json", null, request.url
            )
        }, cache)

        val result = repository.openSentMessage("sent-9") as LibrusMessageDetailResult.Success

        assertEquals("sent-9", result.message.id)
        assertEquals("Anna Kowalska", result.message.sender)
        assertEquals("Test sent", result.message.body)
        assertEquals("Test sent", cache.details["sent_sent-9"]?.body)
        assertTrue(cache.inbox!!.single().isUnread)
    }

    @Test fun emptyInboxJsonIsAValidLiveMailboxSession() {
        val repository = LibrusMessagesRepository(factory, LibrusAuthenticationExecutor { request ->
            when (request.url.encodedPath) {
                "/api/inbox/messages" -> LibrusAuthenticationHttpResponse(
                    200, """{"data":[]}""", "text/plain", null, request.url
                )
                "/api/inbox/unreadMessagesCount" -> LibrusAuthenticationHttpResponse(
                    200, """{"data":{"inbox":0}}""", "application/json", null, request.url
                )
                else -> error("Unexpected endpoint: \${request.url}")
            }
        }, MemoryCache())

        val result = repository.loadInboxPrimary() as LibrusMessagesResult.Success

        assertTrue(result.messages.isEmpty())
        assertEquals(0, result.unreadCount)
        assertFalse(result.fromCache)
    }

    @Test fun sentApiAcceptsJsonWithTextPlainContentType() {
        val repository = LibrusMessagesRepository(factory, LibrusAuthenticationExecutor { request ->
            if (request.url.encodedPath == "/api/outbox/messages") {
                LibrusAuthenticationHttpResponse(
                    200,
                    """{"data":[{"messageId":"888","recipientName":"Jan Nowak","topic":"Sent","Message":"VGVzdA=="}]}""",
                    "text/plain", null, request.url
                )
            } else error("Unexpected endpoint: \${request.url}")
        }, MemoryCache())

        val result = repository.loadSentPrimary() as LibrusMessagesResult.Success

        assertEquals("888", result.messages.single().id)
        assertEquals("Sent", result.messages.single().subject)
    }

    @Test fun sentApiHtmlIsTreatedAsLostMessagesSessionBeforeSynergiaFallback() {
        val repository = LibrusMessagesRepository(factory, LibrusAuthenticationExecutor { request ->
            LibrusAuthenticationHttpResponse(
                200, "<html><title>Login</title></html>", "text/plain", null, request.url
            )
        }, MemoryCache())

        assertTrue(repository.loadSentPrimary() is LibrusMessagesResult.Unauthorized)
    }

    @Test fun unauthorizedInboxDoesNotReplaceExistingCache() {
        val cache = MemoryCache()
        val previous = listOf(LibrusMessageSummary("old", "A", "B", "C", "D"))
        cache.inbox = previous
        val repository = LibrusMessagesRepository(factory, LibrusAuthenticationExecutor { request ->
            LibrusAuthenticationHttpResponse(401, null, null, null, request.url)
        }, cache)

        assertTrue(repository.loadInbox() is LibrusMessagesResult.Unauthorized)
        assertEquals(previous, cache.inbox)
    }

    @Test fun nonJsonResponseReturnsSafeDiagnosticAndPreservesCache() {
        val cache = MemoryCache()
        val previous = listOf(LibrusMessageSummary("old", "A", "B", "C", "D"))
        cache.inbox = previous
        val repository = LibrusMessagesRepository(factory, LibrusAuthenticationExecutor { request ->
            LibrusAuthenticationHttpResponse(200, "<html><form><input name=\"login\"><input name=\"pass\"></form></html>", "text/html", null, request.url)
        }, cache)

        val result = repository.loadInbox()
        assertTrue(result is LibrusMessagesResult.Unauthorized)
        assertEquals(previous, cache.inbox)
    }

    @Test fun responseWithoutCacheReturnsDiagnosticFailure() {
        val repository = LibrusMessagesRepository(factory, LibrusAuthenticationExecutor { request ->
            LibrusAuthenticationHttpResponse(503, "not logged", "text/plain", null, request.url)
        }, MemoryCache())

        val result = repository.loadInbox() as LibrusMessagesResult.Failure
        assertTrue(result.diagnostic.contains("inbox_api=status_503"))
        assertTrue(result.diagnostic.contains("content_type=text/plain"))
        assertFalse(result.diagnostic.contains("not logged"))
    }

    @Test fun networkFailureFallsBackToEncryptedCache() {
        val cache = MemoryCache()
        val previous = listOf(LibrusMessageSummary("old", "A", "B", "C", "D"))
        cache.inbox = previous
        val repository = LibrusMessagesRepository(factory, LibrusAuthenticationExecutor { throw IOException("offline") }, cache)

        val result = repository.loadInbox() as LibrusMessagesResult.Success
        assertTrue(result.fromCache)
        assertEquals(previous, result.messages)
    }
    @Test fun fallsBackToSynergiaMessagesAndThenLegacyHtmlInbox() {
        val cache = MemoryCache()
        val visited = mutableListOf<String>()
        val html = """
            <table><tbody><tr style="font-weight:bold">
              <td><a href="/wiadomosci/1/5/123">Jan Nowak</a></td>
              <td><a href="/wiadomosci/1/5/123">Spotkanie</a></td>
              <td>05.12.2026</td>
            </tr></tbody></table>
        """.trimIndent()
        val repository = LibrusMessagesRepository(factory, LibrusAuthenticationExecutor { request ->
            val path = request.url.encodedPath
            visited += path
            when (path) {
                "/api/inbox/messages" -> LibrusAuthenticationHttpResponse(401, null, null, null, request.url)
                "/gateway/api/2.0/Messages" -> LibrusAuthenticationHttpResponse(403, null, null, null, request.url)
                "/wiadomosci/5" -> LibrusAuthenticationHttpResponse(200, html, "text/html", null, request.url)
                "/wiadomosci" -> LibrusAuthenticationHttpResponse(200, "<html></html>", "text/html", null, request.url)
                else -> error("Unexpected endpoint: ${request.url}")
            }
        }, cache)

        val result = repository.loadInbox() as LibrusMessagesResult.Success

        assertEquals("5-123", result.messages.single().id)
        assertEquals("Jan Nowak", result.messages.single().sender)
        assertEquals("Spotkanie", result.messages.single().subject)
        assertTrue(result.diagnostic!!.contains("inbox_source=synergia_html"))
        assertTrue(visited.indexOf("/api/inbox/messages") < visited.indexOf("/gateway/api/2.0/Messages"))
        assertTrue(visited.indexOf("/gateway/api/2.0/Messages") < visited.indexOf("/wiadomosci/5"))
    }

    @Test fun inboxFallbackUsesTheApiRootSelectedBySynergiaMe() {
        val visited = mutableListOf<String>()
        val repository = LibrusMessagesRepository(factory, LibrusAuthenticationExecutor { request ->
            visited += request.url.encodedPath
            when (request.url.encodedPath) {
                "/2.0/Messages" -> LibrusAuthenticationHttpResponse(
                    200,
                    """{"data":[{"messageId":"777","senderName":"Jan Nowak","topic":"Temat","content":"VGVzdA==","sendDate":"05.12.2026"}]}""",
                    "text/plain", null, request.url
                )
                else -> error("Unexpected endpoint: \${request.url}")
            }
        }, MemoryCache(), apiRootProvider = { "api-v2" })

        val result = repository.loadInboxFallback() as LibrusMessagesResult.Success

        assertEquals("777", result.messages.single().id)
        assertTrue(visited.contains("/2.0/Messages"))
        assertFalse(visited.contains("/gateway/api/2.0/Messages"))
    }

    @Test fun inboxFallsBackToSelectedRootWhenMessagesSpaReturnsEmptyFolder() {
        val repository = LibrusMessagesRepository(factory, LibrusAuthenticationExecutor { request ->
            when (request.url.encodedPath) {
                "/api/inbox/messages" -> LibrusAuthenticationHttpResponse(
                    200, """{"data":[]}""", "application/json", null, request.url
                )
                "/api/inbox/unreadMessagesCount" -> LibrusAuthenticationHttpResponse(
                    200, """{"data":{"inbox":0}}""", "application/json", null, request.url
                )
                "/2.0/Messages" -> LibrusAuthenticationHttpResponse(
                    200,
                    """{"data":[{"messageId":"777","senderName":"Jan Nowak","topic":"Temat","Message":"VGVzdA=="}]}""",
                    "application/json", null, request.url
                )
                else -> error("Unexpected endpoint: \${request.url}")
            }
        }, MemoryCache(), apiRootProvider = { "api-v2" })

        val result = repository.loadInbox() as LibrusMessagesResult.Success

        assertEquals("777", result.messages.single().id)
        assertEquals("Temat", result.messages.single().subject)
    }

    @Test fun sentFolderFallsBackToLegacySentHtml() {
        val cache = MemoryCache()
        val html = """
            <table><tbody><tr>
              <td><a href="/wiadomosci/1/6/987">Anna Kowalska</a></td>
              <td><a href="/wiadomosci/1/6/987">Odpowiedź</a></td>
              <td>05.12.2026</td>
            </tr></tbody></table>
        """.trimIndent()
        val visited = mutableListOf<String>()
        val repository = LibrusMessagesRepository(factory, LibrusAuthenticationExecutor { request ->
            visited += request.url.encodedPath
            when (request.url.encodedPath) {
                "/api/outbox/messages", "/api/sent/messages" -> LibrusAuthenticationHttpResponse(
                    200, """{"data":[]}""", "application/json", null, request.url
                )
                "/wiadomosci/6" -> LibrusAuthenticationHttpResponse(200, html, "text/html", null, request.url)
                else -> error("Unexpected endpoint: ${request.url}")
            }
        }, cache)

        val result = repository.loadSent() as LibrusMessagesResult.Success

        assertTrue(visited.contains("/api/outbox/messages"))
        assertTrue(visited.contains("/api/sent/messages"))
        assertEquals("6-987", result.messages.single().id)
        assertEquals("Anna Kowalska", result.messages.single().sender)
        assertEquals("Odpowiedź", result.messages.single().subject)
        assertEquals(result.messages, cache.sent)
    }

    @Test fun messageDetailFallsBackToSynergiaHtmlAndExtractsReplyRecipient() {
        val cache = MemoryCache()
        val html = """
            <table>
              <tr><td>Nadawca</td><td>Jan Nowak</td></tr>
              <tr><td>Temat</td><td>Spotkanie</td></tr>
              <tr><td>Data wysłania</td><td>05.12.2026</td></tr>
            </table>
            <input type="hidden" name="idOdpowiadajacego" value="123456">
            <div class="container-message-content">Treść wiadomości<br>Druga linia</div>
        """.trimIndent()
        val repository = LibrusMessagesRepository(factory, LibrusAuthenticationExecutor { request ->
            when (request.url.encodedPath) {
                "/api/inbox/messages/123" -> LibrusAuthenticationHttpResponse(401, null, null, null, request.url)
                "/wiadomosci/1/5/123" -> LibrusAuthenticationHttpResponse(200, html, "text/html", null, request.url)
                else -> error("Unexpected endpoint: ${request.url}")
            }
        }, cache)

        val result = repository.openMessage("123") as LibrusMessageDetailResult.Success

        assertEquals("Jan Nowak", result.message.sender)
        assertEquals("Spotkanie", result.message.subject)
        assertTrue(result.message.body.contains("Treść wiadomości"))
        assertTrue(result.message.body.contains("Druga linia"))
        assertEquals("123456", result.message.replyRecipientId)
    }

    @Test fun messageDetailUsesSynergiaMessagesDetailAfterLegacyHtmlPageHasNoContent() {
        val cache = MemoryCache()
        val repository = LibrusMessagesRepository(factory, LibrusAuthenticationExecutor { request ->
            when (request.url.encodedPath) {
                "/api/inbox/messages/123" ->
                    LibrusAuthenticationHttpResponse(401, null, null, null, request.url)
                "/wiadomosci/1/5/123" ->
                    LibrusAuthenticationHttpResponse(200, "<html><body>legacy page without message fields</body></html>", "text/html", null, request.url)
                "/2.0/Messages/123" ->
                    LibrusAuthenticationHttpResponse(
                        200,
                        """{"Message":{"messageId":"123","senderName":"Jan Nowak","topic":"Spotkanie","Message":"VGVzdCBtZXNzYWdl","sendDate":"05.12.2026"}}""",
                        "text/plain", null, request.url
                    )
                else -> error("Unexpected endpoint: \${request.url}")
            }
        }, cache, apiRootProvider = { "api-v2" })

        val result = repository.openMessage("123") as LibrusMessageDetailResult.Success

        assertEquals("123", result.message.id)
        assertEquals("Jan Nowak", result.message.sender)
        assertEquals("Spotkanie", result.message.subject)
        assertEquals("Test message", result.message.body)
    }

    @Test fun repliesThroughSynergiaComposeFormAndRequiresPositiveConfirmation() {
        val cache = MemoryCache()
        val repository = LibrusMessagesRepository(factory, LibrusAuthenticationExecutor { request ->
            when (request.url.encodedPath) {
                "/api/inbox/messages/123" -> LibrusAuthenticationHttpResponse(
                    200,
                    """{"data":{"messageId":"123","senderName":"Jan Nowak","senderId":"123456","topic":"Spotkanie","Message":"VGVzdA==","sendDate":"05.12.2026"}}""",
                    "application/json", null, request.url
                )
                "/wiadomosci/3/5/123" -> LibrusAuthenticationHttpResponse(
                    200,
                    """<script>var csrfTokenValue = "csrf-token"; selectRecipients('rodzic', false, 0, 456);</script>""",
                    "text/html", null, request.url
                )
                "/wiadomosci/5" -> {
                    assertEquals("POST", request.method)
                    val form = request.body as FormBody
                    assertEquals("123456", (0 until form.size).firstNotNullOfOrNull { i ->
                        if (form.name(i) == "DoKogo[]") form.value(i) else null
                    })
                    val fields = (0 until form.size).associate { i -> form.name(i) to form.value(i) }
                    assertEquals("rodzic", fields["typAdresata"])
                    assertEquals("456", fields["klasa_rodzice"])
                    assertEquals("456", fields["klasa_opiekunowie"])
                    assertEquals("456", fields["klasa_rada_rodzicow"])
                    assertEquals("456", fields["klasa"])
                    assertEquals("123", fields["Wid"])
                    assertEquals("123", fields["idWiadomosciOrg"])
                    assertTrue((0 until form.size).any { form.name(it) == "temat" && form.value(it) == "Re: Spotkanie" })
                    assertTrue((0 until form.size).any { form.name(it) == "tresc" && form.value(it) == "Dziękuję za wiadomość" })
                    assertEquals("csrf-token", request.header("requestkey"))
                    LibrusAuthenticationHttpResponse(
                        200, """<div class="green container">Wiadomość została wysłana.</div>""",
                        "text/html", null, request.url
                    )
                }
                else -> error("Unexpected endpoint: ${request.url}")
            }
        }, cache)

        assertTrue(repository.replyToMessage("123", "Dziękuję za wiadomość"))
    }

    @Test fun discoversRecipientsThroughSynergiaAjaxForm() {
        val repository = LibrusMessagesRepository(factory, LibrusAuthenticationExecutor { request ->
            when (request.url.encodedPath) {
                "/wiadomosci/2/5" -> LibrusAuthenticationHttpResponse(
                    200,
                    """<script>var csrfTokenValue = "csrf";</script><script>selectRecipients('nauczyciel', false, 0, 0);</script>""",
                    "text/html", null, request.url
                )
                "/getRecipients" -> {
                    assertEquals("POST", request.method)
                    val form = request.body as FormBody
                    val names = (0 until form.size).map { form.name(it) }.toSet()
                    assertTrue(names.containsAll(setOf("poprzednia", "tabZaznaczonych", "czyWirtualneKlasy", "idGrupy", "typAdresata")))
                    assertEquals("nauczyciel", (0 until form.size).firstNotNullOfOrNull { i -> if (form.name(i) == "typAdresata") form.value(i) else null })
                    assertEquals("XMLHttpRequest", request.header("X-Requested-With"))
                    LibrusAuthenticationHttpResponse(
                        200,
                        """<table><tr><td><input type="checkbox" name="DoKogo[]" value="123456"></td><td>Jan Nowak</td></tr></table>""",
                        "text/html", null, request.url
                    )
                }
                else -> LibrusAuthenticationHttpResponse(200, "<table></table>", "text/html", null, request.url)
            }
        }, MemoryCache())

        val recipients = repository.loadRecipients()

        assertTrue(recipients.any { it.id == "123456" && it.name == "Jan Nowak" && it.typeId == "nauczyciel" })
    }

    @Test fun sendsNewMessageOnlyAfterPositiveSynergiaConfirmation() {
        val repository = LibrusMessagesRepository(factory, LibrusAuthenticationExecutor { request ->
            when (request.url.encodedPath) {
                "/wiadomosci/2/5" -> LibrusAuthenticationHttpResponse(
                    200,
                    """<script>var csrfTokenValue = "csrf";</script><input type="hidden" name="Wid" value="0">""",
                    "text/html", null, request.url
                )
                "/wiadomosci/5" -> {
                    val form = request.body as FormBody
                    assertEquals("123456", (0 until form.size).firstNotNullOfOrNull { i -> if (form.name(i) == "DoKogo[]") form.value(i) else null })
                    assertEquals("nauczyciel", (0 until form.size).firstNotNullOfOrNull { i -> if (form.name(i) == "typAdresata") form.value(i) else null })
                    assertTrue((0 until form.size).any { form.name(it) == "temat" && form.value(it) == "Spotkanie" })
                    assertTrue((0 until form.size).any { form.name(it) == "tresc" && form.value(it) == "Proszę o informację." })
                    LibrusAuthenticationHttpResponse(
                        200, """<div class="green container">Wiadomość została wysłana.</div>""",
                        "text/html", null, request.url
                    )
                }
                else -> error("Unexpected endpoint: ${request.url}")
            }
        }, MemoryCache())

        assertTrue(repository.sendNewMessage(
            LibrusMessageRecipient("123456", "Jan Nowak", "nauczyciel", "Nauczyciele"),
            "Spotkanie",
            "Proszę o informację."
        ))
    }

    @Test fun recoversSynergiaAccessAndRetriesLegacyPageAfterDeniedHtml() {
        val cache = MemoryCache()
        var recovered = 0
        var pageAttempts = 0
        val repository = LibrusMessagesRepository(
            factory,
            LibrusAuthenticationExecutor { request ->
                if (request.url.encodedPath == "/wiadomosci/5") {
                    pageAttempts++
                    if (pageAttempts == 1) {
                        LibrusAuthenticationHttpResponse(200, "<html>bootstrap_access_denied=true</html>", "text/html", null, request.url)
                    } else {
                        LibrusAuthenticationHttpResponse(200, """<table><tr><td><a href="/wiadomosci/1/5/321">Jan Nowak</a></td><td><a href="/wiadomosci/1/5/321">Temat</a></td><td>05.12.2026</td></tr></table>""", "text/html", null, request.url)
                    }
                } else if (request.url.encodedPath == "/api/inbox/messages") {
                    LibrusAuthenticationHttpResponse(401, null, null, null, request.url)
                } else if (request.url.encodedPath == "/gateway/api/2.0/Messages") {
                    LibrusAuthenticationHttpResponse(401, null, null, null, request.url)
                } else if (request.url.encodedPath == "/wiadomosci") {
                    LibrusAuthenticationHttpResponse(200, "<html></html>", "text/html", null, request.url)
                } else error("Unexpected endpoint: ${request.url}")
            },
            cache,
            recoverSynergiaAccess = { recovered++; true }
        )

        val result = repository.loadInbox() as LibrusMessagesResult.Success

        assertEquals(1, recovered)
        assertEquals(2, pageAttempts)
        assertEquals("5-321", result.messages.single().id)
    }

    @Test fun retriesAmbiguousNewMessageWithScalarDoKogoField() {
        val cache = MemoryCache()
        var posts = 0
        val fieldNames = mutableListOf<List<String>>()
        val repository = LibrusMessagesRepository(factory, LibrusAuthenticationExecutor { request ->
            if (request.url.encodedPath == "/wiadomosci/2/5") {
                LibrusAuthenticationHttpResponse(
                    200,
                    """<script>var csrfTokenValue = "csrf";</script><input type="hidden" name="Wid" value="0">""",
                    "text/html", null, request.url
                )
            } else if (request.url.encodedPath == "/wiadomosci/5" && request.method == "POST") {
                val form = request.body as FormBody
                fieldNames += (0 until form.size).map(form::name)
                posts++
                if (posts == 1) LibrusAuthenticationHttpResponse(
                    200, "<html><body>Brak potwierdzenia</body></html>", "text/html", null, request.url
                ) else LibrusAuthenticationHttpResponse(
                    200, "<div>Wiadomość została wysłana.</div>", "text/html", null, request.url
                )
            } else error("Unexpected endpoint: \${request.url}")
        }, cache)

        assertTrue(repository.sendNewMessage(
            LibrusMessageRecipient("123456", "Jan Nowak", "nauczyciel", "Nauczyciele"),
            "Spotkanie", "Treść"
        ))
        assertEquals(2, posts)
        assertTrue(fieldNames[0].contains("DoKogo[]"))
        assertFalse(fieldNames[0].contains("DoKogo"))
        assertTrue(fieldNames[1].contains("DoKogo"))
        assertFalse(fieldNames[1].contains("DoKogo[]"))
    }

    @Test fun retriesNewMessageAfterExplicitSynergiaPostDenialWithFreshComposeForm() {
        val cache = MemoryCache()
        var recovered = 0
        var posts = 0
        var composeLoads = 0
        val repository = LibrusMessagesRepository(
            factory,
            LibrusAuthenticationExecutor { request ->
                when (request.url.encodedPath) {
                    "/wiadomosci/2/5" -> {
                        composeLoads++
                        LibrusAuthenticationHttpResponse(
                            200,
                            """<script>var csrfTokenValue = "csrf-$composeLoads";</script><input type="hidden" name="Wid" value="0">""",
                            "text/html", null, request.url
                        )
                    }
                    "/wiadomosci/5" -> {
                        posts++
                        if (posts == 1) LibrusAuthenticationHttpResponse(
                            403, "<html>bootstrap_access_denied=true</html>", "text/html", null, request.url
                        ) else LibrusAuthenticationHttpResponse(
                            200, """<div class="green container">Wiadomość została wysłana.</div>""",
                            "text/html", null, request.url
                        )
                    }
                    else -> error("Unexpected endpoint: ${request.url}")
                }
            },
            cache,
            recoverSynergiaAccess = { recovered++; true }
        )

        assertTrue(repository.sendNewMessage(
            LibrusMessageRecipient("123456", "Jan Nowak", "nauczyciel", "Nauczyciele"),
            "Spotkanie",
            "Proszę o informację."
        ))
        assertEquals(1, recovered)
        assertEquals(2, posts)
        assertEquals(2, composeLoads)
    }

    @Test fun parsesJsonRecipientGroupsFromSynergia() {
        val repository = LibrusMessagesRepository(factory, LibrusAuthenticationExecutor { request ->
            when (request.url.encodedPath) {
                "/wiadomosci/2/5" -> LibrusAuthenticationHttpResponse(
                    200,
                    """<script>selectRecipients('nauczyciel', false, 0, 0);</script>""",
                    "text/html", null, request.url
                )
                "/getRecipients" -> LibrusAuthenticationHttpResponse(
                    200,
                    """{"Users":[{"Id":123456,"Name":"Jan Nowak"}]}""",
                    "application/json", null, request.url
                )
                else -> LibrusAuthenticationHttpResponse(200, """{"Users":[]}""", "application/json", null, request.url)
            }
        }, MemoryCache())

        val recipients = repository.loadRecipients()

        assertTrue(recipients.any { it.id == "123456" && it.name == "Jan Nowak" })
    }

}
