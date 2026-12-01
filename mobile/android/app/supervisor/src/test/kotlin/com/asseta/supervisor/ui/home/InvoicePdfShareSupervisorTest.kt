package com.asseta.supervisor.ui.home

import com.asseta.core.ui.share.InvoicePdf
import com.asseta.core.ui.share.InvoicePdfShare
import com.asseta.core.ui.share.InvoicePdfTexts
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.IOException

/** Supervisor "Share invoice PDF" on the invoice payment screen (same wording and behaviour as iOS). */
@OptIn(ExperimentalCoroutinesApi::class)
class InvoicePdfShareSupervisorTest {
    @Test
    fun `offline is neutral, the file is named after the invoice, a failed download says try again`() = runTest(UnconfinedTestDispatcher()) {
        val asked = mutableListOf<String>()
        var fail = false
        val share = InvoicePdfShare(this) { id -> asked += id; if (fail) throw IOException("down") else "%PDF-1.4".toByteArray() }

        share.start("inv-1", "INV-0042", online = false)
        assertEquals("Connect to the internet to share the invoice.", share.state.value.message)
        assertEquals(emptyList<String>(), asked)

        share.start("inv-1", "INV-0042", online = true)
        assertEquals(listOf("inv-1"), asked)
        assertEquals("%PDF-1.4", String(share.state.value.bytes!!))
        assertEquals("INV-0042.pdf", InvoicePdf.fileName(share.state.value.invoiceNumber))
        share.handled()

        fail = true
        share.start("inv-1", "INV-0042", online = true)
        assertEquals("The invoice could not be downloaded. Try again.", share.state.value.message)
        assertEquals("Share invoice PDF", InvoicePdfTexts.SHARE)
    }
}
