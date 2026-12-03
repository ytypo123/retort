package app.reactiondrawer.transfer

import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.service.chooser.ChooserResult
import android.util.Log
import app.reactiondrawer.data.Library
import java.util.UUID
import java.util.concurrent.Executors

class ShareChosenReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION || !selected(intent)) return
        val uri = intent.data ?: return
        if (uri.scheme != "reactiondrawer" || uri.authority != "share" || uri.pathSegments.size != 2) return
        val id = uri.pathSegments[0].toLongOrNull()?.takeIf { it > 0 } ?: return
        val token = runCatching { UUID.fromString(uri.pathSegments[1]).toString() }.getOrNull() ?: return
        val app = context.applicationContext
        val pending = goAsync()
        recorder.execute {
            try {
                Library(app).recordShare(id, token)
                app.sendBroadcast(Intent(RECORDED).setPackage(app.packageName))
            } catch (e: Exception) {
                Log.e("ReactionDrawer", "Could not record a share selection", e)
            } finally {
                pending.finish()
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun selected(intent: Intent): Boolean {
        if (Build.VERSION.SDK_INT >= 35) {
            intent.getParcelableExtra(Intent.EXTRA_CHOOSER_RESULT, ChooserResult::class.java)?.let {
                return it.type == ChooserResult.CHOOSER_RESULT_SELECTED_COMPONENT && it.selectedComponent != null
            }
        }
        return intent.getParcelableExtra<ComponentName>(Intent.EXTRA_CHOSEN_COMPONENT) != null
    }

    companion object {
        const val RECORDED = "app.reactiondrawer.SHARE_RECORDED"
        internal const val ACTION = "app.reactiondrawer.SHARE_CHOSEN"
        private val recorder = Executors.newSingleThreadExecutor()
    }
}
