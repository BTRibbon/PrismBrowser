package app.simplifymy.browser

import android.app.Activity
import android.app.SearchManager
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Browser
import androidx.core.content.IntentCompat

private val FORWARDED_EXTRAS = listOf(Intent.EXTRA_TEXT, SearchManager.QUERY, Browser.EXTRA_APPLICATION_ID)

class IntentReceiverActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val incoming = intent
        if (incoming.data?.scheme == "prismbrowser") {
            val back = Intent(this, MainActivity::class.java)
                .addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_SINGLE_TOP or
                        Intent.FLAG_ACTIVITY_REORDER_TO_FRONT,
                )
            startActivity(back)
            finish()
            return
        }
        val forward = Intent(this, MainActivity::class.java)
            .setAction(incoming.action)
            .setDataAndType(incoming.data, incoming.type)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        FORWARDED_EXTRAS.forEach { key ->
            runCatching { incoming.getCharSequenceExtra(key) }.getOrNull()?.let { forward.putExtra(key, it.toString()) }
        }
        IntentCompat.getParcelableExtra(incoming, Intent.EXTRA_STREAM, Uri::class.java)?.let {
            forward.putExtra(Intent.EXTRA_STREAM, it)
        }
        incoming.getStringArrayListExtra(Intent.EXTRA_TEXT)?.let { list ->
            forward.putExtra(Intent.EXTRA_TEXT, list.joinToString("\n"))
        }
        referrer?.let { forward.putExtra(Intent.EXTRA_REFERRER, it) }
        startActivity(forward)
        finish()
    }
}
