package com.asseta.core.ui

import com.asseta.core.ui.share.InvoicePdf
import com.asseta.core.ui.share.InvoicePdfShare
import com.asseta.core.ui.share.InvoicePdfTexts
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.IOException

/** "Share invoice PDF" (same as iOS): file name, offline and failure messages, one download at a time. */
@OptIn(ExperimentalCoroutinesApi::class)
class InvoicePdfShareTest {
    @Test
    fun `file name is the invoice number`() {
        assertEquals("INV-0042.pdf", InvoicePdf.fileName("INV-0042"))
        assertEquals("INV-2026-7.pdf", InvoicePdf.fileName(" INV/2026 7 "))
        assertEquals("invoice.pdf", InvoicePdf.fileName(null))
        assertEquals("invoice.pdf", InvoicePdf.fileName("../"))
        assertEquals("application/pdf", InvoicePdf.MIME)
    }

    @Test
    fun `offline shows the neutral message and never downloads`() = runTest(UnconfinedTestDispatcher()) {
        var calls = 0
        val share = InvoicePdfShare(this) { calls++; byteArrayOf(1) }
        share.start("i1", "INV-0042", online = false)
        assertEquals("Connect to the internet to share the invoice.", share.state.value.message)
        assertEquals(InvoicePdfTexts.OFFLINE, share.state.value.message)
        assertEquals(0, calls)
    }

    @Test
    fun `download hands the bytes over, failure shows try again`() = runTest(UnconfinedTestDispatcher()) {
        var result: () -> ByteArray? = { "%PDF".toByteArray() }
        val share = InvoicePdfShare(this) { id -> assertEquals("i1", id); result() }
        share.start("i1", "INV-0042", online = true)
        assertArrayEquals("%PDF".toByteArray(), share.state.value.bytes)
        assertEquals("INV-0042", share.state.value.invoiceNumber)
        assertEquals("i1", share.state.value.invoiceId)
        assertFalse(share.state.value.busy)
        share.handled()
        assertNull(share.state.value.bytes)
        assertNull(share.state.value.message)
        result = { throw IOException("down") }
        share.start("i1", "INV-0042", online = true)
        assertEquals("The invoice could not be downloaded. Try again.", share.state.value.message)
        result = { null }
        share.start("i1", "INV-0042", online = true)
        assertEquals(InvoicePdfTexts.FAILED, share.state.value.message)
        share.clear()
        assertNull(share.state.value.message)
        assertEquals("Share invoice PDF", InvoicePdfTexts.SHARE)
    }
}
