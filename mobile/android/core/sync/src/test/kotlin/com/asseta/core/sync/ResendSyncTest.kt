package com.asseta.core.sync

import com.asseta.core.model.ClientOperationStatus
import com.asseta.core.model.sync.OpTypes
import com.asseta.core.sync.data.ResendSources
import com.asseta.core.sync.engine.SyncReport
import com.asseta.core.sync.usecase.CashCollectionRequest
import com.asseta.core.sync.usecase.FinanceResult
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID

/**
 * Conflicts the field can act on: "Edit and send again" queues a new operation that names the old one in `replaces`,
 * "Remove from this phone" hides it, and the office's resolutions (`resolved_operations`) take it off "Needs attention".
 */
@RunWith(RobolectricTestRunner::class)
class ResendSyncTest : SyncTestBase() {
    private val conflicted = mutableSetOf<String>()
    private val replacesSeen = mutableMapOf<String, String?>()

    private fun synced() = runBlocking { assertTrue(engine().sync(tenant) is SyncReport.Success) }

    private fun saved(r: FinanceResult): FinanceResult.Saved {
        assertTrue("expected Saved but was $r", r is FinanceResult.Saved)
        return r as FinanceResult.Saved
    }

    private fun collection(reference: String = "SLIP-1", replaces: String? = null) = CashCollectionRequest(
        tenant, UUID.randomUUID().toString(), fake.customerId, "50000", "TZS", reference, "", clock.now, replaces = replaces,
    )

    private fun conflictOn() {
        fake.handler = { op ->
            val id = op["id"]!!.jsonPrimitive.content
            replacesSeen[id] = op["replaces"]?.jsonPrimitive?.contentOrNull
            if (id in conflicted) "CONFLICT" to buildJsonObject { put("error", fake.err("DUPLICATE_PAYMENT_REFERENCE")) } else null
        }
    }

    private fun conflictedCollection(): String = runBlocking {
        val id = saved(finance.cashCollection(collection())).operationId
        conflicted += id
        synced()
        assertEquals(ClientOperationStatus.CONFLICT, status(id))
        id
    }

    private fun unsynced() = runBlocking { repository.observeUnsynced(tenant).first().map { it.id } }
    private fun resolved() = runBlocking { repository.observeResolved(tenant).first() }

    @Test
    fun editAndSendAgainQueuesANewOperationThatReplacesTheOldOne() = runBlocking {
        synced()
        conflictOn()
        val old = conflictedCollection()
        assertEquals(listOf(old), unsynced())
        assertTrue(ResendSources.canResend(op(old)))
        val source = ResendSources({ db }, files, json, { account }).load(old)!!
        assertEquals("SLIP-1", source.payload["reference"]!!.jsonPrimitive.content)
        assertEquals("DUPLICATE_PAYMENT_REFERENCE", source.errorCode)

        // The corrected record: new operation id, new client id, the old one named in `replaces`.
        val fixed = saved(finance.cashCollection(collection(reference = "", replaces = old)))
        assertTrue(fixed.operationId != old)
        assertEquals(old, op(fixed.operationId).replaces)
        assertEquals(fixed.operationId, op(old).resentAs)
        // The old one leaves "Needs attention" and shows as sent again; it is kept with its payload.
        assertEquals(listOf(fixed.operationId), unsynced())
        assertEquals(listOf(old), resolved().map { it.id })
        assertFalse(ResendSources.canResend(op(old)))
        assertNull(ResendSources({ db }, files, json, { account }).load(old))
        // A record opened again cannot replace it a second time.
        assertEquals(0, db.clientOperationDao().markResent(old, "other", clock.now))

        synced()
        assertEquals(ClientOperationStatus.ACKED, status(fixed.operationId))
        assertEquals(old, replacesSeen[fixed.operationId])
        assertNull(replacesSeen[old]) // the original never carried `replaces`
        assertTrue(unsynced().isEmpty())
    }

    @Test
    fun removeFromThisPhoneHidesTheItemOnly() = runBlocking {
        synced()
        conflictOn()
        val old = conflictedCollection()
        assertTrue(repository.removeLocally(old))
        assertTrue(unsynced().isEmpty())
        assertTrue(resolved().isEmpty())
        assertTrue(repository.observeStatusCounts(tenant).first().isEmpty())
        // Kept on the phone (the office still decides); a pending record can never be removed.
        assertTrue(op(old).removedLocally)
        val pending = saved(finance.cashCollection(collection())).operationId
        assertFalse(repository.removeLocally(pending))
    }

    @Test
    fun officeResolutionsMoveItemsOutOfNeedsAttention() = runBlocking {
        synced()
        conflictOn()
        val dismissed = conflictedCollection()
        val recaptured = conflictedCollection()
        val other = conflictedCollection()
        assertEquals(setOf(dismissed, recaptured, other), unsynced().toSet())

        fun resolution(id: String, outcome: String, reason: String, name: String?, byResend: Boolean = false): JsonObject = buildJsonObject {
            put("operation_id", id); put("outcome", outcome); put("reason", reason)
            put("resolved_at", "2026-10-21T09:00:00Z"); name?.let { put("resolved_by_name", it) }; put("by_resend", byResend)
        }
        fake.resolvedOperations = listOf(
            resolution(dismissed, "DISMISSED", "Paid twice by mistake", "Asha"),
            resolution(recaptured, "RECAPTURED", "Recorded from the slip", "Asha"),
            resolution(UUID.randomUUID().toString(), "DISMISSED", "Not on this phone", null),
        )
        synced()
        assertEquals(listOf(other), unsynced())
        val byId = resolved().associateBy { it.id }
        assertEquals(setOf(dismissed, recaptured), byId.keys)
        with(byId.getValue(dismissed)) {
            assertEquals("DISMISSED", resolutionOutcome); assertEquals("Paid twice by mistake", resolutionReason); assertEquals("Asha", resolvedByName)
            assertFalse(resolvedByResend)
            assertNotNull(resolvedAt)
        }
        assertEquals("RECAPTURED", byId.getValue(recaptured).resolutionOutcome)
        // The local status stays as the server last answered; only "Needs attention" changes.
        assertEquals(ClientOperationStatus.CONFLICT, status(dismissed))
        // Resolved items leave the list after 7 days.
        clock.advance(8L * 24 * 60 * 60 * 1000)
        assertTrue(resolved().isEmpty())
        assertEquals(OpTypes.CASH_COLLECTION, op(dismissed).opType)
    }
}
