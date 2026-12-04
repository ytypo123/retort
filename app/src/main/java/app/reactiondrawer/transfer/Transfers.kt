package app.reactiondrawer.transfer

import android.app.Activity
import android.app.PendingIntent
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.text.Html
import android.text.Spanned
import android.text.style.URLSpan
import android.webkit.MimeTypeMap
import androidx.core.content.FileProvider
import app.reactiondrawer.R
import app.reactiondrawer.data.ImportDecision
import app.reactiondrawer.data.ImportDisposition
import app.reactiondrawer.data.Library
import app.reactiondrawer.data.Source
import java.io.File
import java.util.UUID
import java.util.concurrent.TimeUnit

data class Incoming(val uris: List<Uri>, val source: Source, val rejected: Int = 0)

data class ImportReport(
    val ids: List<Long>,
    val failed: Int,
    val added: Int = ids.size,
    val matched: Int = 0,
    val attached: Int = 0
)

object Transfers {
    private const val MAX_CONTEXT_LENGTH = 65536
    private val httpUrl = Regex("""https?://[^\s<>"']+""", RegexOption.IGNORE_CASE)

    fun picker(multiple: Boolean = true): Intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
        addCategory(Intent.CATEGORY_OPENABLE)
        type = "*/*"
        putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("image/*", "video/*"))
        putExtra(Intent.EXTRA_ALLOW_MULTIPLE, multiple)
    }

    fun photoPicker(multiple: Boolean = true): Intent {
        if (Build.VERSION.SDK_INT < 33) return picker(multiple)
        return Intent(MediaStore.ACTION_PICK_IMAGES).apply {
            if (multiple) putExtra(MediaStore.EXTRA_PICK_IMAGES_MAX, MediaStore.getPickImagesMaxLimit())
        }
    }

    fun fromPicker(ctx: Context, result: Intent): Incoming {
        val uris = linkedSetOf<Uri>()
        result.data?.let(uris::add)
        result.clipData?.let { clip ->
            for (index in 0 until clip.itemCount) clip.getItemAt(index).uri?.let(uris::add)
        }
        return incoming(ctx, uris, Source())
    }

    fun fromShare(activity: Activity, intent: Intent): Incoming? {
        if (intent.action != Intent.ACTION_SEND && intent.action != Intent.ACTION_SEND_MULTIPLE) return null
        // Framework and app-supplied referrers are best-effort provenance labels.
        val referrer = if (activity.intent === intent) {
            try { activity.referrer } catch (_: RuntimeException) { null }
        } else null
        val sender = activity.callingPackage ?: referrer
            ?.takeIf { it.scheme == "android-app" }?.host.orEmpty()
        return parseShare(activity, intent, sender)
    }

    @Suppress("DEPRECATION")
    internal fun parseShare(ctx: Context, intent: Intent, sender: String): Incoming {
        val streams = linkedSetOf<Uri>()
        val notes = linkedSetOf<String>()
        val links = linkedSetOf<String>()
        var rejected = 0
        fun collectAnchors(value: CharSequence?) {
            if (value is Spanned) {
                value.getSpans(0, value.length.coerceAtMost(MAX_CONTEXT_LENGTH), URLSpan::class.java)
                    .map { it.url }.filter(::isWebLink).forEach(links::add)
            }
        }
        fun note(value: CharSequence?) {
            collectAnchors(value)
            value?.take(MAX_CONTEXT_LENGTH)?.toString()?.trim()?.takeIf { it.isNotEmpty() }?.let(notes::add)
        }
        fun collect(uri: Uri) {
            if (isWebLink(uri.toString())) links.add(uri.toString()) else streams.add(uri)
        }
        // EXTRA_STREAM may be a single URI or a list. Some senders duplicate it in ClipData.
        return try {
            when (val extra = intent.extras?.get(Intent.EXTRA_STREAM)) {
                is Uri -> collect(extra)
                is List<*> -> for (entry in extra) if (entry is Uri) collect(entry) else rejected++
                null -> Unit
                else -> rejected++
            }
            when (val extra = intent.extras?.get(Intent.EXTRA_TEXT)) {
                is CharSequence -> note(extra)
                is List<*> -> extra.filterIsInstance<CharSequence>().forEach(::note)
            }
            intent.data?.let(::collect)
            intent.clipData?.let { clip ->
                for (index in 0 until clip.itemCount) {
                    val item = clip.getItemAt(index)
                    item.uri?.let(::collect)
                    note(item.text)
                }
            }
            intent.getStringExtra(Intent.EXTRA_HTML_TEXT)?.let {
                val html = Html.fromHtml(it.take(MAX_CONTEXT_LENGTH), Html.FROM_HTML_MODE_LEGACY)
                if (notes.isEmpty()) note(html) else collectAnchors(html)
            }
            val title = (intent.getCharSequenceExtra(Intent.EXTRA_SUBJECT)
                ?: intent.getCharSequenceExtra(Intent.EXTRA_TITLE))?.toString().orEmpty()
                .take(MAX_CONTEXT_LENGTH).toString().trim()
            for (link in links.drop(1)) {
                if (notes.none { it.contains(link) }) note(link)
            }
            val text = notes.joinToString("\n").take(MAX_CONTEXT_LENGTH)
            val url = links.firstOrNull() ?: firstUrl(text) ?: firstUrl(title).orEmpty()
            val source = Source(title = title, text = text, url = url, app = sender)
            incoming(ctx, streams, source, rejected)
        } catch (_: RuntimeException) {
            // Malformed extras from other apps can fail during Android's lazy unparceling.
            Incoming(emptyList(), Source(), rejected = 1)
        }
    }

    private fun isWebLink(value: String): Boolean {
        val uri = Uri.parse(value)
        return (uri.scheme.equals("https", true) || uri.scheme.equals("http", true)) &&
            !uri.host.isNullOrBlank()
    }

    private fun firstUrl(text: String): String? = httpUrl.findAll(text).map { match ->
        val url = match.value.trimEnd('.', ',', ';', ':', '!', '?')
        var excessRound = url.count { it == ')' } - url.count { it == '(' }
        var excessSquare = url.count { it == ']' } - url.count { it == '[' }
        var end = url.length
        while (end > 0) {
            when {
                url[end - 1] == ')' && excessRound > 0 -> excessRound--
                url[end - 1] == ']' && excessSquare > 0 -> excessSquare--
                else -> break
            }
            end--
        }
        url.substring(0, end)
    }.firstOrNull(::isWebLink)

    private fun incoming(ctx: Context, raw: Set<Uri>, source: Source, rejected: Int = 0): Incoming {
        // External inputs can only reference named content providers. In particular, a sender
        // cannot ask the app to import a file:// URI pointing into its own private directory.
        val valid = raw.filter {
            val authority = it.authority?.substringAfterLast('@')
            it.scheme == "content" && !authority.isNullOrBlank() && authority != "${ctx.packageName}.shares"
        }
        return Incoming(valid, source, rejected + raw.size - valid.size)
    }

    /** Run on a worker thread while the receiving Activity still holds the sender's read grant. */
    fun importIncoming(library: Library, incoming: Incoming, attachTo: Long? = null): ImportReport {
        var failures = incoming.rejected
        val ids = mutableListOf<Long>()
        var added = 0
        var matched = 0
        var attached = 0
        fun record(decision: ImportDecision) {
            ids.add(decision.id)
            when (decision.disposition) {
                ImportDisposition.ADDED -> added++
                ImportDisposition.MATCHED -> matched++
                ImportDisposition.ATTACHED -> attached++
            }
        }
        if (incoming.uris.isEmpty()) {
            val source = incoming.source
            if (failures != 0 || attachTo != null ||
                (source.url.isBlank() && source.text.isBlank() && source.title.isBlank())) {
                return ImportReport(ids, failures.coerceAtLeast(1))
            }
            try {
                record(library.importLinkResult(source))
            } catch (_: Exception) {
                failures++
            }
        } else {
            for ((index, uri) in incoming.uris.withIndex()) {
                if (index != 0 && attachTo != null) {
                    failures++
                    continue
                }
                try {
                    record(library.importImageResult(uri, incoming.source, attachTo))
                } catch (_: Exception) {
                    failures++
                }
            }
        }
        return ImportReport(ids, failures, added, matched, attached)
    }

    /** Makes a read-only share snapshot. Call on a worker thread, then launch the returned chooser. */
    fun share(context: Context, id: Long?, file: File, mime: String, filename: String? = null): Intent {
        val root = File(context.cacheDir, "shares")
        val cutoff = System.currentTimeMillis() - TimeUnit.DAYS.toMillis(3)
        root.listFiles()?.filter { it.lastModified() < cutoff }?.forEach { it.deleteRecursively() }
        val dir = File(root, UUID.randomUUID().toString())
        if (!dir.mkdirs()) throw java.io.IOException(context.getString(R.string.share_cache_unavailable))
        try {
            val extension = MimeTypeMap.getSingleton().getExtensionFromMimeType(mime)
                ?: file.extension.takeIf { it.matches(Regex("[A-Za-z0-9]{1,12}")) }
            val stem = filename?.substringAfterLast('/')?.substringAfterLast('\\')?.substringBeforeLast('.')
                ?.filterNot { it.isISOControl() }?.trim(' ', '.')?.take(60)?.takeIf(String::isNotBlank) ?: "reaction"
            val snapshot = File(dir, if (extension == null) stem else "$stem.$extension")
            file.copyTo(snapshot)
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.shares", snapshot)
            val send = Intent(Intent.ACTION_SEND).apply {
                type = mime
                putExtra(Intent.EXTRA_STREAM, uri)
                clipData = ClipData.newRawUri("", uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            return if (id == null) Intent.createChooser(send, null) else chooser(context, id, send)
        } catch (e: Exception) {
            dir.deleteRecursively()
            throw e
        }
    }

    fun shareText(context: Context, id: Long, text: String): Intent = chooser(context, id,
        Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text))

    private fun chooser(context: Context, id: Long, send: Intent): Intent {
        val token = UUID.randomUUID().toString()
        val callback = Intent(context, ShareChosenReceiver::class.java).apply {
            action = ShareChosenReceiver.ACTION
            // A chooser selection comes directly from a tap. Ordinary background broadcasts
            // can wait behind boot-time work for minutes before updating the library.
            addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
            data = Uri.Builder().scheme("reactiondrawer").authority("share").appendPath(id.toString())
                .appendPath(token).build()
        }
        // The chooser fills the selected component. The explicit receiver and pre-filled data
        // keep the destination, item ID, and unique operation token fixed.
        val mutable = if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
        val pending = PendingIntent.getBroadcast(context, 0, callback, PendingIntent.FLAG_ONE_SHOT or mutable)
        return Intent.createChooser(send, null, pending.intentSender)
    }
}
