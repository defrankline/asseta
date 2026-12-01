package com.asseta.core.model

import com.asseta.core.model.sync.BootstrapDto
import com.asseta.core.model.sync.CashReconciliationDayDto
import com.asseta.core.model.sync.CashReconciliationDto
import com.asseta.core.model.sync.ChangesDto
import com.asseta.core.model.sync.FindingDto
import com.asseta.core.model.sync.SyncCapabilities
import com.asseta.core.model.sync.SyncCashCollectionDto
import com.asseta.core.model.sync.SyncCashHandoverDto
import com.asseta.core.model.sync.SyncData
import com.asseta.core.model.sync.SyncExpenseDto
import com.asseta.core.model.sync.SyncFuelEventDto

import com.asseta.core.model.sync.SyncMeterCaptureDto
import com.asseta.core.model.sync.SyncMeterResetDto
import kotlinx.serialization.KSerializer
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Sync pull DTOs (supervisor inbox) against contracts/openapi.json and contract-shaped samples. */
class SyncContractTest {
    private val json = Json { ignoreUnknownKeys = true; explicitNulls = false }

    @Test
    fun `every operation type the phone queues is in the contract and the ADR-008 removed ones are gone`() {
        val schema = ContractCheck.schemas["OperationIn"]!!.jsonObject["properties"]!!.jsonObject["op_type"]!!.jsonObject
        val accepted = schema["enum"]!!.jsonArray.map { it.jsonPrimitive.content }.toSet()
        val queued = listOf(
            com.asseta.core.model.sync.OpTypes.METER_CAPTURE, com.asseta.core.model.sync.OpTypes.EXPENSE, com.asseta.core.model.sync.OpTypes.CASH_COLLECTION,
            com.asseta.core.model.sync.OpTypes.CASH_HANDOVER, com.asseta.core.model.sync.OpTypes.FUEL_EVENT, com.asseta.core.model.sync.OpTypes.METER_RESET_REQUEST,
            com.asseta.core.model.sync.AccountabilityOps.HOURS_PURCHASE, com.asseta.core.model.sync.AccountabilityOps.HOURS_TRANSFER_REQUEST,
            com.asseta.core.model.sync.AccountabilityOps.CASH_TRANSFER, com.asseta.core.model.sync.AccountabilityOps.CASH_TRANSFER_ACKNOWLEDGEMENT,
            com.asseta.core.model.sync.AccountabilityOps.CASH_FLOAT_ACKNOWLEDGEMENT, com.asseta.core.model.sync.AccountabilityOps.CASH_RETENTION_REQUEST,
            com.asseta.core.model.sync.AccountabilityOps.METER_BASELINE, com.asseta.core.model.sync.AccountabilityOps.METER_CORRECTION,
            com.asseta.core.model.sync.MachineReportOps.MACHINE_REPORT, com.asseta.core.model.sync.MachineReportOps.CREDIT_INVOICE_PAYMENT,
        ) + com.asseta.core.model.sync.PettyCashOps.ALL
        assertEquals(emptyList<String>(), queued.filter { it !in accepted })
        listOf("JOB_ACTIVITY", "JOB_ACKNOWLEDGEMENT", "JOB_TRANSITION", "JOB_REQUEST", "SITE_CHECKIN").forEach { assertFalse(it in accepted) }
    }

    @Test
    fun `sync inbox DTOs match the contract schemas`() {
        mapOf<String, KSerializer<*>>(
            "SyncData" to SyncData.serializer(),

            "BootstrapDto" to BootstrapDto.serializer(),
            "ChangesDto" to ChangesDto.serializer(),
            "SyncMeterCaptureDto" to SyncMeterCaptureDto.serializer(),
            "ExceptionDto" to FindingDto.serializer(),
            "SyncMeterResetDto" to SyncMeterResetDto.serializer(),

            "SyncExpenseDto" to SyncExpenseDto.serializer(),
            "SyncFuelEventDto" to SyncFuelEventDto.serializer(),
            "SyncCashCollectionDto" to SyncCashCollectionDto.serializer(),

            "SyncCashHandoverDto" to SyncCashHandoverDto.serializer(),
            "CashReconciliationDto" to CashReconciliationDto.serializer(),
            "CashReconciliationDayDto" to CashReconciliationDayDto.serializer(),
        ).forEach { (name, serializer) -> ContractCheck.check(name, serializer.descriptor) }
        // DEC-033 petty cash: the parts the field app shows (subsets) and the operation payloads it sends.
        ContractCheck.check("PettyCashFundDto", com.asseta.core.model.sync.PettyCashFundDto.serializer().descriptor, subset = true)
        ContractCheck.check("PettyCashBalanceDto", com.asseta.core.model.sync.PettyCashBalanceDto.serializer().descriptor, subset = true)
        ContractCheck.check("PettyCashMovementDto", com.asseta.core.model.sync.PettyCashMovementDto.serializer().descriptor, subset = true)
        ContractCheck.check("PettyCashHolderChangeDto", com.asseta.core.model.sync.PettyCashHolderChangeDto.serializer().descriptor, subset = true)
        ContractCheck.check("PettyCashAdvanceDto", com.asseta.core.model.sync.PettyCashAdvanceDto.serializer().descriptor, subset = true)
        ContractCheck.check("PettyCashMovementDto", com.asseta.core.model.owner.PettyCashMovementReviewDto.serializer().descriptor, subset = true)
        ContractCheck.check("PettyCashAdjustmentDto", com.asseta.core.model.owner.PettyCashAdjustmentReviewDto.serializer().descriptor, subset = true)
        ContractCheck.check("TopUpExpenseDto", com.asseta.core.model.owner.TopUpExpenseDto.serializer().descriptor, subset = true)
        ContractCheck.check("PettyCashDecisionIn", com.asseta.core.model.owner.PettyCashDecisionIn.serializer().descriptor, request = true)
        ContractCheck.check("PersonDto", com.asseta.core.model.sync.PersonDto.serializer().descriptor)
        ContractCheck.check("PettyCashAdvanceIn", com.asseta.core.model.sync.PettyCashAdvancePayload.serializer().descriptor, request = true, subset = true)
        ContractCheck.check("CustomerDto", com.asseta.core.model.sync.FieldCustomerDto.serializer().descriptor, subset = true)
        ContractCheck.check("CustomerUpdateIn", com.asseta.core.model.sync.CustomerWriteIn.serializer().descriptor, request = true)
        ContractCheck.check("PettyCashWitnessDto", com.asseta.core.model.sync.PettyCashWitnessDto.serializer().descriptor)
        ContractCheck.check("HoursPriceDto", com.asseta.core.model.sync.HoursPriceDto.serializer().descriptor)
        ContractCheck.check("CustomerDiscountRateDto", com.asseta.core.model.sync.CustomerDiscountRateDto.serializer().descriptor)
        ContractCheck.check("PettyCashAcknowledgementIn", com.asseta.core.model.sync.PettyCashAckPayload.serializer().descriptor, extra = setOf("movement_id"), request = true)
        ContractCheck.check("TopUpRequestIn", com.asseta.core.model.sync.PettyCashTopUpPayload.serializer().descriptor, extra = setOf("fund_id"), request = true)
        ContractCheck.check("PettyCashReturnIn", com.asseta.core.model.sync.PettyCashReturnPayload.serializer().descriptor, extra = setOf("evidence_upload_ids"), request = true, subset = true)
        ContractCheck.check("PettyCashCountIn", com.asseta.core.model.sync.PettyCashCountPayload.serializer().descriptor, extra = setOf("evidence_upload_ids"), request = true, subset = true)
        ContractCheck.check("PettyCashHolderChangeDecisionIn", com.asseta.core.model.sync.PettyCashHolderChangePayload.serializer().descriptor, extra = setOf("holder_change_id"), request = true)
        ContractCheck.check("PettyCashAdvanceClearIn", com.asseta.core.model.sync.PettyCashAdvanceClearPayload.serializer().descriptor, extra = setOf("advance_id"), request = true)
        ContractCheck.check("ExpenseIn", com.asseta.core.model.sync.ExpensePayload.serializer().descriptor, extra = setOf("receipt_upload_ids", "client_id"), request = true, subset = true)
        // The picker needs only part of a deposit account (no audit fields).
        ContractCheck.check("SyncDepositAccountDto", com.asseta.core.model.sync.SyncDepositAccountDto.serializer().descriptor, subset = true)
    }

    @Test
    fun `resolutions, the replaces field and the customer kind match the contract`() {
        ContractCheck.check("ResolvedOperationDto", com.asseta.core.model.sync.ResolvedOperationDto.serializer().descriptor)
        ContractCheck.check("OperationIn", com.asseta.core.model.sync.OperationIn.serializer().descriptor, request = true)
        val changes = json.decodeFromString(
            ChangesDto.serializer(),
            """{"server_time":"2026-10-23T08:00:00Z","cursor":5,"has_more":false,"data":{},"policy_snapshots":[],
            "resolved_operations":[{"operation_id":"o1","outcome":"DISMISSED","reason":"Paid twice","resolved_at":"2026-10-23T09:00:00Z",
            "resolved_by_name":"Asha","by_resend":false}]}""",
        )
        val r = changes.resolvedOperations.single()
        assertEquals("o1" to com.asseta.core.model.sync.ResolvedOperationDto.DISMISSED, r.operationId to r.outcome)
        assertEquals("Asha", r.resolvedByName)
        // Kind missing (older servers, copies saved before the update) = registered; WALK_IN is marked.
        val c = json.decodeFromString(com.asseta.core.model.sync.CustomerDto.serializer(), """{"id":"c","code":"C1","name":"Joe"}""")
        assertFalse(c.isWalkIn)
        assertTrue(json.decodeFromString(com.asseta.core.model.sync.CustomerDto.serializer(), """{"id":"c","code":"C1","name":"Joe","kind":"WALK_IN"}""").isWalkIn)
        // `replaces` is only sent when set.
        val plain = com.asseta.core.model.sync.OperationIn("i", "CASH_COLLECTION", "2026-10-23T08:00:00Z", payload = kotlinx.serialization.json.JsonObject(emptyMap()))
        assertFalse("replaces" in json.encodeToString(com.asseta.core.model.sync.OperationIn.serializer(), plain))
        assertTrue("\"replaces\":\"o1\"" in json.encodeToString(com.asseta.core.model.sync.OperationIn.serializer(), plain.copy(replaces = "o1")))
    }

    @Test
    fun `older server without inbox lists leaves them absent`() {
        val data = json.decodeFromString(SyncData.serializer(), """{"machines":[]}""")
        assertNull(data.myMeterCaptures)
        assertNull(data.myExpenses)
        val changes = json.decodeFromString(
            ChangesDto.serializer(),
            """{"server_time":"2026-10-23T08:00:00Z","cursor":5,"has_more":false,"data":{},"policy_snapshots":[]}""",
        )
        assertTrue(changes.capabilities.isEmpty())
    }

    @Test
    fun `parses capture with findings and an unknown enum value`() {
        val body = """{"capabilities":["SUPERVISOR_INBOX_V1","OP_METER_RESET_REQUEST"],"server_time":"2026-10-23T08:00:00Z","cursor":9,
            "has_more":true,"policy_snapshots":[],"data":{"my_meter_captures":[{"id":"c1","machine_id":"m1","kind":"DAILY",
            "capture_mode":"AUTOMATIC","reading":"1234.5","state":"PROVISIONAL","gps_status":"FIX","latitude":-6.8,"longitude":39.2,
            "accuracy_m":12.0,"location_captured_at":"2026-10-23T07:59:00Z","photo_attachment_id":"a1","photo_sha256":"ab","ocr_value":"1234.5",
            "ocr_confidence":0.91,"manually_corrected":false,"policy_version":"p1","supersedes_id":null,"tracker_comparison":null,
            "captured_at":"2026-10-23T07:59:30Z","received_at":"2026-10-23T08:00:00Z","sync_revision":42,"review_status":"PENDING_REVIEW",
            "findings":[{"id":"f1","exception_type":"SOMETHING_NEW","severity":"HIGH","blocking":true,"status":"OPEN","machine_id":"m1",
            "meter_capture_id":"c1","policy_version":null,"review_note":null,"reviewed_at":null,"created_at":"2026-10-23T08:00:00Z",
            "evidence":{"delta":"12"}}]}],
            "my_expenses":[{"id":"e1","client_id":"x1","category_id":"k1","description":"Diesel","supplier":null,"amount":"25000.00",
            "currency":"TZS","paid_from":"CASH_CUSTODY","status":"REJECTED","decision_note":"No receipt","decided_at":"2026-10-23T09:00:00Z",
            "decided_by":null,"incurred_at":"2026-10-23T07:00:00Z","submitted_at":"2026-10-23T07:10:00Z","submitted_by":null,
            "custodian_staff_id":null,"machine_id":null,"gps_status":"FIX","gps_accuracy_m":5.0,"latitude":1.0,"longitude":2.0,
            "policy_version":"p","receipt_required":true,"source":"SYNC","receipt_attachment_ids":["r1","r2"],"approval_request_id":"ap1",
            "sync_revision":7}],
            "my_cash_collections":[{"id":"p1","client_id":"x2","customer_id":"cu1","amount":"10","currency":"TZS","method":"CASH",
            "status":"VERIFIED","decision_note":null,"reference":null,"note":null,"received_at":"2026-10-23T07:00:00Z","received_by_staff_id":"s1",
            "recorded_at":"2026-10-23T07:00:00Z","recorded_by":null,"verified_at":"2026-10-23T10:00:00Z","verified_by":null,"source":"SYNC",
            "sync_revision":3}]}}"""
        val dto = json.decodeFromString(ChangesDto.serializer(), body)
        assertTrue(SyncCapabilities.SUPERVISOR_INBOX_V1 in dto.capabilities)
        val capture = dto.data.myMeterCaptures!!.single()
        assertEquals("PENDING_REVIEW", capture.reviewStatus)
        assertEquals("SOMETHING_NEW", capture.findings.single().exceptionType)
        assertTrue(capture.findings.single().blocking)
        assertEquals(42L, capture.syncRevision)
        val expense = dto.data.myExpenses!!.single()
        assertEquals("No receipt", expense.decisionNote)
        assertEquals(listOf("r1", "r2"), expense.receiptAttachmentIds)
        assertEquals("10", dto.data.myCashCollections!!.single().amount)
        assertNull(dto.data.myFuelEvents)
    }

    @Test
    fun `parses reconciliation days`() {
        val body = """[{"staff_member_id":"s1","currency":"TZS","timezone":"Africa/Dar_es_Salaam","days":[{"day":"2026-10-23","opening":"0",
            "floats_issued":"100000","collections":"50000","approved_spending":"20000","verified_handovers":"30000","outstanding":"100000",
            "claimed_unverified_handovers":"10000","pending_spending":"5000","unverified_collections":"0","outstanding_if_claims_verified":"90000"}]}]"""
        val rows = json.decodeFromString(ListSerializer(CashReconciliationDto.serializer()), body)
        assertEquals("100000", rows.single().days.single().outstanding)
    }
}
