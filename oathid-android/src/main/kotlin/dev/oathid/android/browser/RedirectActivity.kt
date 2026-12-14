package dev.oathid.android.browser

import android.app.Activity
import android.net.Uri
import android.os.Bundle
import kotlinx.coroutines.CompletableDeferred

/**
 * Gets the redirect of the browser sign-in in a Custom Tab, gives it to the waiting
 * [BrowserLauncher], and closes at once. The app declares the intent filter of its
 * redirect URI for this activity.
 */
public class RedirectActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        intent?.data?.let { Redirects.deliver(it) }
        finish()
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        intent.data?.let { Redirects.deliver(it) }
        finish()
    }
}

/* The redirect that a browser sign-in in a Custom Tab waits for. */
internal object Redirects {
    @Volatile
    private var waiting: CompletableDeferred<Uri?>? = null

    @Volatile
    private var last: Uri? = null

    fun waitFor(deferred: CompletableDeferred<Uri?>) {
        last = null
        waiting = deferred
    }

    fun deliver(uri: Uri) {
        val current = waiting
        if (current != null && !current.isCompleted) current.complete(uri) else last = uri
    }

    /* The redirect of a sign-in that had no waiting launcher, for example after a restart of the process. */
    fun takeLast(): Uri? = last.also { last = null }
}
