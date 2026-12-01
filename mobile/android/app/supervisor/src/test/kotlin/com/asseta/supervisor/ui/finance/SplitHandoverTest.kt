package com.asseta.supervisor.ui.finance

import com.asseta.core.domain.accountability.PartialReasonMode
import com.asseta.core.domain.accountability.RemittanceMethod
import com.asseta.core.domain.accountability.RemittanceRequirements
import com.asseta.core.domain.accountability.RemittanceRules
import com.asseta.supervisor.ui.accountability.FieldAccountabilityTexts
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigDecimal

/** The handover form's split into parts (same rules as iOS). */
class SplitHandoverTest {
    private val access = RemittanceAccess(true, RemittanceRequirements(), depositAccounts = true, partial = true)

    @Test
    fun `the handover starts at bank deposit and splitting keeps part 1 and adds part 2 at the default method`() {
        val form = CashForm(kind = CashFormViewModel.HANDOVER, currency = "TZS", amount = "100000")
        assertEquals(RemittanceMethod.BANK_DEPOSIT, form.method)
        val split = RemittanceForm.startSplit(form, RemittanceMethod.BANK_DEPOSIT)
        assertTrue(split.split)
        assertEquals(listOf("100000", ""), split.parts.map { it.amount })
        assertEquals(listOf(RemittanceMethod.BANK_DEPOSIT, RemittanceMethod.BANK_DEPOSIT), split.parts.map { it.method })
        // At least two parts stay; a third can be added and removed.
        assertEquals(2, RemittanceForm.removePart(split, 1).parts.size)
        val three = RemittanceForm.addPart(split, RemittanceMethod.MOBILE_MONEY)
        assertEquals(RemittanceMethod.MOBILE_MONEY, three.parts[2].method)
        assertEquals(2, RemittanceForm.removePart(three, 2).parts.size)
        // Back to one part: part 1 is the single handover.
        val single = RemittanceForm.endSplit(RemittanceForm.editPart(split, 0) { it.copy(amount = "90000", method = RemittanceMethod.CASH_TO_OFFICE) })
        assertEquals("90000", single.amount)
        assertEquals(RemittanceMethod.CASH_TO_OFFICE, single.method)
        assertTrue(single.parts.isEmpty())
    }

    @Test
    fun `each part becomes its own request with the same split id and the split total`() {
        val form = RemittanceForm.startSplit(CashForm(kind = CashFormViewModel.HANDOVER, currency = "TZS", amount = "100000", note = "Office"), RemittanceMethod.BANK_DEPOSIT)
            .let { RemittanceForm.editPart(it, 1) { p -> p.copy(amount = "50000.50", method = RemittanceMethod.CASH_TO_OFFICE) } }
            .copy(partialReason = "Fuel for tomorrow")
        assertEquals(0, BigDecimal("150000.50").compareTo(RemittanceForm.total(form)))
        val requests = RemittanceForm.splitRequests("t1", "split-1", form, 1_000L, null, access, PartialReasonMode.REQUIRED)
        assertEquals(2, requests.size)
        assertEquals(form.parts.map { it.key }, requests.map { it.clientId })
        assertEquals(listOf("split-1", "split-1"), requests.map { it.splitId })
        assertTrue(requests.all { it.splitTotal!!.compareTo(BigDecimal("150000.50")) == 0 })
        assertEquals(listOf("100000", "50000.50"), requests.map { it.amountText })
        assertEquals(listOf(RemittanceMethod.BANK_DEPOSIT, RemittanceMethod.CASH_TO_OFFICE), requests.map { it.details!!.method })
        assertEquals(listOf("Fuel for tomorrow", "Fuel for tomorrow"), requests.map { it.partialReason })
        assertTrue(requests.all { it.partialReasonRequired && it.reference.isEmpty() })
        // Without the partial reason asked, none is sent.
        assertTrue(RemittanceForm.splitRequests("t1", "split-1", form, 1_000L, null, access, PartialReasonMode.NONE).all { it.partialReason.isEmpty() })
    }

    @Test
    fun `the partial reason is worked out on the total, and parts are checked one by one`() {
        val form = RemittanceForm.startSplit(CashForm(kind = CashFormViewModel.HANDOVER, currency = "TZS", amount = "100000"), RemittanceMethod.BANK_DEPOSIT)
            .let { RemittanceForm.editPart(it, 1) { p -> p.copy(amount = "50000", method = RemittanceMethod.CASH_TO_OFFICE) } }
        val balance = BigDecimal("200000")
        // Each part alone is below the balance; the total decides: 150,000 of 200,000 leaves cash behind.
        assertEquals(PartialReasonMode.REQUIRED, RemittanceRules.partialReasonMode(true, false, balance, RemittanceForm.total(form)))
        val all = RemittanceForm.editPart(form, 1) { it.copy(amount = "100000") }
        assertEquals(PartialReasonMode.NONE, RemittanceRules.partialReasonMode(true, false, balance, RemittanceForm.total(all)))
        assertEquals(BigDecimal("50000"), RemittanceRules.remainingInHand(balance, RemittanceForm.total(form)))
        // The bank part has no slip photo yet; the cash part needs none.
        assertEquals(listOf("Part 1: ${RemittanceRules.ERR_EVIDENCE}"), RemittanceForm.splitIssues(form, RemittanceRequirements(evidenceRequired = true), emptyList()))
        assertTrue(RemittanceForm.splitIssues(form, RemittanceRequirements(), emptyList()).isEmpty())
        // A part without an amount leaves no total.
        assertNull(RemittanceForm.total(RemittanceForm.editPart(form, 1) { it.copy(amount = "") }))
    }

    @Test
    fun `list rows name a part of a split handover with its total`() {
        assertEquals("Part of a split handover · total TZS 150,000", FieldAccountabilityTexts.splitOf("TZS 150,000"))
    }
}
