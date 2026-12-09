package pl.mojaszkola.app.protocol

import java.util.Base64
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import pl.mojaszkola.app.data.AccountScopedModuleCache
import pl.mojaszkola.app.data.CacheCipher
import pl.mojaszkola.app.data.EncryptedModuleCache
import pl.mojaszkola.app.data.LibrusAccountId
import pl.mojaszkola.app.data.ModuleCacheRecord
import pl.mojaszkola.app.data.ModuleCacheStorage

class LibrusMessagesCacheCodecTest {
    private class Storage : ModuleCacheStorage {
        private val records = mutableMapOf<Pair<String, String>, ModuleCacheRecord>()
        override fun read(module: String, cacheKey: String) = records[module to cacheKey]
        override fun write(record: ModuleCacheRecord) { records[record.module to record.cacheKey] = record }
        override fun delete(module: String, cacheKey: String) { records.remove(module to cacheKey) }
        override fun deleteModule(module: String) { records.keys.removeAll { it.first == module } }
    }
    private class Cipher : CacheCipher {
        override fun encrypt(plaintext: String) = Base64.getEncoder().encodeToString(plaintext.toByteArray())
        override fun decrypt(ciphertext: String) = Base64.getDecoder().decode(ciphertext).toString(Charsets.UTF_8)
    }

    private fun summary(id: String, folder: LibrusMessageFolder) = LibrusMessageSummary(
        id, "Subject", "Sender", null, "2026-12-07T08:30:00", false, true, folder
    )

    @Test
    fun freshnessWindowAvoidsRequestsUntilCacheExpires() {
        val now = 1_000_000L
        assertEquals(true, LibrusMessagesCacheFreshness.isFresh(now, now))
        assertEquals(false, LibrusMessagesCacheFreshness.isFresh(now, now + LibrusMessagesCacheFreshness.MAX_AGE_MILLIS))
        assertEquals(false, LibrusMessagesCacheFreshness.isFresh(now, now + LibrusMessagesCacheFreshness.MAX_AGE_MILLIS + 1))
        assertEquals(false, LibrusMessagesCacheFreshness.isFresh(null, now))
        assertEquals(false, LibrusMessagesCacheFreshness.isFresh(now + 1, now))
    }

    @Test
    fun summariesAndDetailsRoundTripInSeparateAccountScopedKeys() {
        val storage = Storage()
        val base = EncryptedModuleCache(storage, Cipher())
        val account = AccountScopedModuleCache(base, LibrusAccountId.fromLogin("child.one"))
        val inbox = listOf(summary("w-123", LibrusMessageFolder.INBOX))
        val sent = listOf(summary("w-456", LibrusMessageFolder.SENT))
        account.save("messages", "inbox", LibrusMessagesCacheCodec.encodeSummaries(inbox))
        account.save("messages", "sent", LibrusMessagesCacheCodec.encodeSummaries(sent))
        val detail = LibrusMessageDetail(inbox.first(), "Cached body")
        account.save("messages", "detail_inbox_w-123", LibrusMessagesCacheCodec.encodeDetail(detail))

        assertEquals(inbox, LibrusMessagesCacheCodec.decodeSummaries(account.read("messages", "inbox")!!))
        assertEquals(sent, LibrusMessagesCacheCodec.decodeSummaries(account.read("messages", "sent")!!))
        assertEquals(detail, LibrusMessagesCacheCodec.decodeDetail(account.read("messages", "detail_inbox_w-123")!!))

        val other = AccountScopedModuleCache(base, LibrusAccountId.fromLogin("child.two"))
        assertNull(other.read("messages", "inbox"))
        assertNull(other.read("messages", "sent"))
    }
}


class LibrusAutoSyncFreshnessTest {
    @Test
    fun fullSyncIsDueWhenMissingOrThirtyMinutesOld() {
        val now = 2_000_000L
        assertEquals(true, LibrusAutoSyncFreshness.isDue(null, now))
        assertEquals(false, LibrusAutoSyncFreshness.isDue(now, now))
        assertEquals(false, LibrusAutoSyncFreshness.isDue(now, now + LibrusAutoSyncFreshness.MAX_AGE_MILLIS - 1))
        assertEquals(true, LibrusAutoSyncFreshness.isDue(now, now + LibrusAutoSyncFreshness.MAX_AGE_MILLIS))
        assertEquals(true, LibrusAutoSyncFreshness.isDue(now + 1, now))
    }

    @Test
    fun mailboxAndFullSyncUseTheSameThirtyMinuteWindow() {
        assertEquals(30 * 60 * 1000L, LibrusAutoSyncFreshness.MAX_AGE_MILLIS)
        assertEquals(LibrusAutoSyncFreshness.MAX_AGE_MILLIS, LibrusMessagesCacheFreshness.MAX_AGE_MILLIS)
    }
}


class LibrusAutoSyncRetryPolicyTest {
    @Test
    fun autoSyncRetryCooldownUsesOnlyElapsedTime() {
        val now = 5_000_000L
        assertEquals(false, LibrusAutoSyncRetryPolicy.isInCooldown(null, now))
        assertEquals(true, LibrusAutoSyncRetryPolicy.isInCooldown(now, now))
        assertEquals(true, LibrusAutoSyncRetryPolicy.isInCooldown(now, now + LibrusAutoSyncRetryPolicy.RETRY_DELAY_MILLIS - 1))
        assertEquals(false, LibrusAutoSyncRetryPolicy.isInCooldown(now, now + LibrusAutoSyncRetryPolicy.RETRY_DELAY_MILLIS))
        assertEquals(true, LibrusAutoSyncRetryPolicy.isInCooldown(now + 1, now))
    }
}
