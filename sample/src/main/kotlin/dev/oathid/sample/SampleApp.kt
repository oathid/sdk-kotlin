package dev.oathid.sample

import android.app.Application
import dev.oathid.OathID
import dev.oathid.OathIDConfig
import dev.oathid.android.OathIDAndroid

/** The application of the sample: one OathID instance for the process. */
class SampleApp : Application() {
    val oathid: OathID by lazy {
        OathIDAndroid.create(
            this,
            OathIDConfig(BuildConfig.OATHID_ISSUER, BuildConfig.OATHID_CLIENT_ID, redirectUri = BuildConfig.OATHID_REDIRECT_URI),
        ) { configure?.invoke(this) }
    }

    companion object {
        /** The instrumented tests set it before the first use, for example the software passkey authenticator. */
        @Volatile
        var configure: (OathID.Builder.() -> Unit)? = null
    }
}
