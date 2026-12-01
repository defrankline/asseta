package com.asseta.core.ui.share

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.asseta.core.ui.shell.SecondaryAction
import com.asseta.core.ui.theme.palette
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** "Share invoice PDF" wording (same as iOS). */
object InvoicePdfTexts {
    const val SHARE = "Share invoice PDF"
    const val DOWNLOADING = "Downloading the invoice…"
    const val OFFLINE = "Connect to the internet to share the invoice."
    const val FAILED = "The invoice could not be downloaded. Try again."
    const val CHOOSER = "Share invoice"
}

/** Where a downloaded credit invoice PDF goes (app cache, one file per invoice number, overwritten) and how it is shared. */
object InvoicePdf {
    /** Cache sub-folder; each app's `res/xml/file_paths.xml` exposes it as a `cache-path`. */
    const val DIR = "invoices"
    const val MIME = "application/pdf"

    /** "<invoice_number>.pdf" (what the server names it); characters unsafe in a file name become "-". */
    fun fileName(invoiceNumber: String?): String {
        val safe = invoiceNumber.orEmpty().trim().replace(Regex("[^A-Za-z0-9._-]"), "-").trim('.', '-')
        return (safe.ifEmpty { "invoice" }) + ".pdf"
    }

    /** Writes [bytes] to the cache and opens the share sheet (print, WhatsApp, email). Null when shown, else the message. */
    suspend fun share(context: Context, invoiceNumber: String?, bytes: ByteArray): String? {
        val name = fileName(invoiceNumber)
        val file = withContext(Dispatchers.IO) {
            runCatching { File(context.cacheDir, DIR).apply { mkdirs() }.resolve(name).apply { writeBytes(bytes) } }.getOrNull()
        } ?: return InvoicePdfTexts.FAILED
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        val send = Intent(Intent.ACTION_SEND).setType(MIME)
            .putExtra(Intent.EXTRA_STREAM, uri)
            .putExtra(Intent.EXTRA_SUBJECT, name.removeSuffix(".pdf"))
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        send.clipData = ClipData.newRawUri(name, uri)
        val chooser = Intent.createChooser(send, InvoicePdfTexts.CHOOSER).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return try {
            context.startActivity(chooser)
            null
        } catch (_: ActivityNotFoundException) {
            InvoicePdfTexts.FAILED
        }
    }
}

/** Download state of the "Share invoice PDF" action: busy, the bytes ready to hand to the share sheet, or a message. */
data class InvoicePdfState(
    val busy: Boolean = false,
    /** The invoice being downloaded or whose message shows (a list shows progress on that row only). */
    val invoiceId: String? = null,
    val bytes: ByteArray? = null,
    val invoiceNumber: String? = null,
    val message: String? = null,
)

/**
 * Downloads one credit invoice PDF ([download] = the app's authenticated client; it throws or returns null on failure).
 * Needs a connection: offline it only shows [InvoicePdfTexts.OFFLINE].
 */
class InvoicePdfShare(private val scope: CoroutineScope, private val download: suspend (invoiceId: String) -> ByteArray?) {
    private val _state = MutableStateFlow(InvoicePdfState())
    val state: StateFlow<InvoicePdfState> = _state.asStateFlow()

    fun start(invoiceId: String, invoiceNumber: String?, online: Boolean) {
        if (_state.value.busy) return
        if (!online) {
            _state.value = InvoicePdfState(invoiceId = invoiceId, message = InvoicePdfTexts.OFFLINE)
            return
        }
        _state.value = InvoicePdfState(busy = true, invoiceId = invoiceId)
        scope.launch {
            val bytes = try {
                download(invoiceId)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
            _state.value = if (bytes == null || bytes.isEmpty()) InvoicePdfState(invoiceId = invoiceId, message = InvoicePdfTexts.FAILED)
            else InvoicePdfState(invoiceId = invoiceId, bytes = bytes, invoiceNumber = invoiceNumber)
        }
    }

    /** The share sheet was shown ([message] null) or could not be. */
    fun handled(message: String? = null) {
        _state.value = InvoicePdfState(invoiceId = _state.value.invoiceId.takeIf { message != null }, message = message)
    }

    /** Another invoice was chosen: forget the last message. */
    fun clear() {
        if (!_state.value.busy) _state.value = InvoicePdfState()
    }
}

/** Hands a downloaded invoice to the share sheet; one per screen. */
@Composable
fun InvoicePdfShareEffect(share: InvoicePdfShare) {
    val st by share.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    LaunchedEffect(st.bytes) {
        val bytes = st.bytes ?: return@LaunchedEffect
        share.handled(InvoicePdf.share(context, st.invoiceNumber, bytes))
    }
}

/** Progress ("Downloading the invoice…") and the neutral message under a share action. */
@Composable
fun InvoicePdfStatus(st: InvoicePdfState, online: Boolean, modifier: Modifier = Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (st.busy) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                Text(InvoicePdfTexts.DOWNLOADING, style = MaterialTheme.typography.bodySmall, color = palette.secondaryText)
            }
        }
        val message = st.message ?: if (!online && !st.busy) InvoicePdfTexts.OFFLINE else null
        message?.let {
            Text(
                it, style = MaterialTheme.typography.bodySmall, color = palette.secondaryText,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
    }
}

/** The "Share invoice PDF" button with its progress and message; hands the downloaded file to the share sheet. */
@Composable
fun ShareInvoicePdfAction(share: InvoicePdfShare, invoiceId: String, invoiceNumber: String?, online: Boolean, modifier: Modifier = Modifier) {
    val st by share.state.collectAsStateWithLifecycle()
    InvoicePdfShareEffect(share)
    Column(modifier.padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SecondaryAction(
            InvoicePdfTexts.SHARE, enabled = online && !st.busy,
            modifier = Modifier.fillMaxWidth().testTag("share-invoice-pdf"),
        ) { share.start(invoiceId, invoiceNumber, online) }
        InvoicePdfStatus(st, online)
    }
}

/** A compact "Share invoice PDF" link for one row of a list; progress and message show on that row only. */
@Composable
fun ShareInvoicePdfRowAction(share: InvoicePdfShare, invoiceId: String, invoiceNumber: String?, online: Boolean, modifier: Modifier = Modifier) {
    val st by share.state.collectAsStateWithLifecycle()
    val mine = st.invoiceId == invoiceId
    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        TextButton(
            onClick = { share.start(invoiceId, invoiceNumber, online) }, enabled = online && !st.busy,
            modifier = Modifier.testTag("share-invoice-pdf-$invoiceId"),
        ) { Text(InvoicePdfTexts.SHARE, color = if (online && !st.busy) palette.accent else palette.secondaryText) }
        if (mine) InvoicePdfStatus(st, online = true)
    }
}
