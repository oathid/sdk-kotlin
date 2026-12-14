package dev.oathid.android.browser

import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.browser.auth.AuthTabIntent
import androidx.browser.customtabs.CustomTabsClient
import androidx.browser.customtabs.CustomTabsIntent
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import dev.oathid.BrowserSignInOptions
import dev.oathid.OathID
import dev.oathid.OathIDException
import kotlinx.coroutines.CompletableDeferred

/**
 * Opens the authorization request of [OathID.browser] in the system browser (RFC 8252):
 * Auth Tab if the browser has it (Chrome 137 or a more recent version), else a Custom
 * Tab. The app makes one launcher for each activity, in `onCreate`, because the launcher
 * registers an activity result.
 *
 * With a Custom Tab, the browser opens the redirect URI. The app must declare the intent
 * filter of this URI for [RedirectActivity].
 */
public class BrowserLauncher(private val activity: ComponentActivity, private val oathid: OathID) {
    @Volatile
    private var waiting: CompletableDeferred<Uri?>? = null

    @Volatile
    private var customTabOpen: Boolean = false

    private val launcher = AuthTabIntent.registerActivityResultLauncher(activity) { result ->
        val uri = if (result.resultCode == AuthTabIntent.RESULT_OK) result.resultUri else null
        val current = waiting
        if (current != null && !current.isCompleted) {
            current.complete(uri)
        } else if (uri != null) {
            // A recreated activity (for example after a rotation) has no waiting sign-in.
            // Keep the redirect: takeRedirect() gives it to BrowserSignIn.complete.
            Redirects.deliver(uri)
        }
    }

    init {
        // A Custom Tab gives no result. When the activity is in front again without a
        // redirect, the person closed the tab.
        activity.lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onResume(owner: LifecycleOwner) {
                if (!customTabOpen) return
                customTabOpen = false
                activity.window.decorView.postDelayed({ waiting?.complete(null) }, CLOSE_DELAY_MILLIS)
            }
        })
    }

    /**
     * Signs in through the browser, and gets the tokens. Throws [OathIDException] with the
     * code `browser_cancelled` if the person closes the browser, and the errors of
     * [dev.oathid.BrowserSignIn.complete].
     */
    @JvmOverloads
    public suspend fun signIn(options: BrowserSignInOptions = BrowserSignInOptions(), redirectUri: String? = null) {
        val request = oathid.browser.start(options, redirectUri)
        val url = Uri.parse(request.url)
        val redirect = Uri.parse(request.redirectUri)
        val deferred = CompletableDeferred<Uri?>()
        waiting = deferred
        val browser = CustomTabsClient.getPackageName(activity, null)
        if (browser != null && CustomTabsClient.isAuthTabSupported(activity, browser)) {
            val intent = AuthTabIntent.Builder().build()
            if (redirect.scheme == "https") {
                intent.launch(launcher, url, redirect.host ?: "", redirect.path ?: "/")
            } else {
                intent.launch(launcher, url, redirect.scheme ?: "")
            }
        } else {
            Redirects.waitFor(deferred)
            customTabOpen = true
            CustomTabsIntent.Builder().build().launchUrl(activity, url)
        }
        val result = deferred.await()
        if (result == null) {
            oathid.browser.cancel()
            throw OathIDException(BROWSER_CANCELLED)
        }
        oathid.browser.complete(result.toString())
    }

    public companion object {
        /** The code of the exception when the person closes the browser. */
        public const val BROWSER_CANCELLED: String = "browser_cancelled"
        private const val CLOSE_DELAY_MILLIS = 1500L

        /**
         * The redirect of a sign-in that had no waiting [signIn], or null: a Custom Tab
         * after a restart of the process, or Auth Tab after a new activity (a rotation).
         * Give it to [dev.oathid.BrowserSignIn.complete] if [dev.oathid.BrowserSignIn.isPending].
         */
        @JvmStatic
        public fun takeRedirect(): String? = Redirects.takeLast()?.toString()
    }
}
