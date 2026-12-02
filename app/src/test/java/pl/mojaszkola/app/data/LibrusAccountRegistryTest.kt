package pl.mojaszkola.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class LibrusAccountRegistryTest {
    private class MemoryStorage(
        var value: LibrusAccountRegistrySnapshot = LibrusAccountRegistrySnapshot()
    ) : LibrusAccountRegistryStorage {
        override fun read() = value
        override fun write(snapshot: LibrusAccountRegistrySnapshot) {
            value = snapshot
        }
    }

    @Test
    fun addStoresOnlyDerivedIdAndSelectsAccount() {
        val storage = MemoryStorage()
        val registry = LibrusAccountRegistry(storage)

        val result = registry.add("  Parent.Login  ", "Student One")

        assertEquals(1, result.accounts.size)
        assertEquals(LibrusAccountId.fromLogin("parent.login").value, result.accounts.single().accountId)
        assertEquals("Student One", result.accounts.single().displayName)
        assertEquals(result.accounts.single().accountId, result.activeAccountId)
    }

    @Test
    fun addingSameLoginUpdatesMetadataInsteadOfDuplicating() {
        val registry = LibrusAccountRegistry(MemoryStorage())
        registry.add("student", "Old")
        val result = registry.add("STUDENT", "New")

        assertEquals(1, result.accounts.size)
        assertEquals("New", result.accounts.single().displayName)
    }


    @Test
    fun reauthenticatingSameLoginWithoutDisplayNameKeepsExistingLabel() {
        val registry = LibrusAccountRegistry(MemoryStorage())
        registry.add("student", "Student One")

        val result = registry.add("STUDENT")

        assertEquals(1, result.accounts.size)
        assertEquals("Student One", result.accounts.single().displayName)
    }

    @Test
    fun requiresLoginIsPersistentUntilSuccessfulLogin() {
        val registry = LibrusAccountRegistry(MemoryStorage())
        val accountId = registry.add("student", "Student One").activeAccountId!!

        registry.markRequiresLogin(accountId)
        assertEquals(true, registry.snapshot().accounts.single().requiresLogin)

        registry.add("STUDENT")
        assertEquals(false, registry.snapshot().accounts.single().requiresLogin)
    }

    @Test
    fun supportsThreeAccountsAndRejectsFourth() {
        val registry = LibrusAccountRegistry(MemoryStorage())
        registry.add("one")
        registry.add("two")
        registry.add("three")

        assertThrows(IllegalStateException::class.java) { registry.add("four") }
        assertEquals(3, registry.snapshot().accounts.size)
    }

    @Test
    fun selectionAndRemovalKeepActiveAccountValid() {
        val registry = LibrusAccountRegistry(MemoryStorage())
        val first = registry.add("one")
        val second = registry.add("two")
        val firstId = first.accounts.single().accountId
        val secondId = second.accounts.first { it.accountId != firstId }.accountId

        assertEquals(secondId, registry.select(secondId).activeAccountId)
        val afterRemoval = registry.remove(secondId)

        assertEquals(firstId, afterRemoval.activeAccountId)
        assertEquals(listOf(firstId), afterRemoval.accounts.map { it.accountId })
    }

    @Test
    fun removingNonActiveAccountKeepsCurrentSelection() {
        val registry = LibrusAccountRegistry(MemoryStorage())
        val first = registry.add("one")
        val firstId = first.activeAccountId!!
        val secondId = registry.add("two").activeAccountId!!

        val result = registry.remove(firstId)

        assertEquals(secondId, result.activeAccountId)
        assertEquals(listOf(secondId), result.accounts.map { it.accountId })
    }

    @Test
    fun removingLastAccountClearsActiveSelection() {
        val registry = LibrusAccountRegistry(MemoryStorage())
        val added = registry.add("one")

        val result = registry.remove(added.activeAccountId!!)

        assertEquals(emptyList<LibrusAccountEntry>(), result.accounts)
        assertNull(result.activeAccountId)
    }

    @Test
    fun invalidPersistedIdsAreIgnoredAndActiveFallsBack() {
        val valid = LibrusAccountId.fromLogin("valid").value
        val storage = MemoryStorage(
            LibrusAccountRegistrySnapshot(
                accounts = listOf(
                    LibrusAccountEntry("not-an-id", "Bad"),
                    LibrusAccountEntry(valid, "Valid")
                ),
                activeAccountId = "not-an-id"
            )
        )

        val result = LibrusAccountRegistry(storage).snapshot()

        assertEquals(listOf(valid), result.accounts.map { it.accountId })
        assertEquals(valid, result.activeAccountId)
    }
}
