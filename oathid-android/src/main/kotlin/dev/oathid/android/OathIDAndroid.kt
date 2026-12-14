package dev.oathid.android

import android.app.Activity
import android.app.Application
import android.content.Context
import android.os.Bundle
import android.os.LocaleList
import dev.oathid.OathID
import dev.oathid.OathIDConfig
import java.lang.ref.WeakReference

/** Makes the [OathID] instance of an Android app. */
public object OathIDAndroid {
    /**
     * An [OathID] instance for an Android app:
     *
     * - The [KeystoreSecureStore] for the tokens and the active flow
     * - The preferred languages of the device
     * - Passkeys through Credential Manager, over the resumed activity of the app
     *
     * [configure] can change the builder, for example the HTTP client or the logger. Make
     * one instance for each process, for example in `Application.onCreate`.
     */
    @JvmStatic
    @JvmOverloads
    public fun create(context: Context, config: OathIDConfig, configure: OathID.Builder.() -> Unit = {}): OathID {
        val app = context.applicationContext
        // Without an Application (for example a test context), the passkeys use the context if it is an activity.
        val activities = (app as? Application)?.let { ResumedActivity.of(it) }
        return OathID.builder(config)
            .store(KeystoreSecureStore(app))
            .locales { deviceLocales() }
            .passkeys(CredentialManagerAuthenticator(app) { activities?.current() ?: context as? Activity })
            .apply(configure)
            .build()
    }

    /** The preferred languages of the device (BCP 47), in the sequence of the settings. */
    @JvmStatic
    public fun deviceLocales(): List<String> {
        val list = LocaleList.getDefault()
        return (0 until list.size()).map { list[it].toLanguageTag() }
    }
}

/* The resumed activity of the app. Credential Manager shows its sheet over it. */
internal class ResumedActivity private constructor() : Application.ActivityLifecycleCallbacks {
    @Volatile
    private var resumed: WeakReference<Activity>? = null

    fun current(): Activity? = resumed?.get()?.takeUnless { it.isFinishing }

    override fun onActivityResumed(activity: Activity) {
        resumed = WeakReference(activity)
    }

    override fun onActivityPaused(activity: Activity) {
        if (resumed?.get() === activity) resumed = null
    }

    override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?): Unit = Unit

    override fun onActivityStarted(activity: Activity): Unit = Unit

    override fun onActivityStopped(activity: Activity): Unit = Unit

    override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle): Unit = Unit

    override fun onActivityDestroyed(activity: Activity): Unit = Unit

    companion object {
        private var instance: ResumedActivity? = null

        @Synchronized
        fun of(application: Application): ResumedActivity =
            instance ?: ResumedActivity().also {
                application.registerActivityLifecycleCallbacks(it)
                instance = it
            }
    }
}
