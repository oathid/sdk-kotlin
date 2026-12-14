package dev.oathid.android

import android.app.Activity
import android.content.Context
import android.os.Build
import androidx.credentials.CreatePublicKeyCredentialRequest
import androidx.credentials.CreatePublicKeyCredentialResponse
import androidx.credentials.CredentialManager
import androidx.credentials.GetCredentialRequest
import androidx.credentials.GetPublicKeyCredentialOption
import androidx.credentials.PublicKeyCredential
import androidx.credentials.exceptions.CreateCredentialCancellationException
import androidx.credentials.exceptions.CreateCredentialException
import androidx.credentials.exceptions.CreateCredentialInterruptedException
import androidx.credentials.exceptions.CreateCredentialProviderConfigurationException
import androidx.credentials.exceptions.CreateCredentialUnsupportedException
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.GetCredentialException
import androidx.credentials.exceptions.GetCredentialInterruptedException
import androidx.credentials.exceptions.GetCredentialProviderConfigurationException
import androidx.credentials.exceptions.GetCredentialUnsupportedException
import androidx.credentials.exceptions.NoCredentialException
import androidx.credentials.exceptions.publickeycredential.CreatePublicKeyCredentialDomException
import androidx.credentials.exceptions.publickeycredential.GetPublicKeyCredentialDomException
import dev.oathid.PasskeyAuthenticator
import dev.oathid.PasskeyErrorCodes
import dev.oathid.PasskeyException

/**
 * The passkey authenticator of Android: Credential Manager (`androidx.credentials`).
 *
 * Passkeys need Android 9 (API 28) or a more recent version. On Android 9 to 13, the
 * app must also have the dependency `androidx.credentials:credentials-play-services-auth`.
 * The SDK does not add it, because Google Play services is not open source. On a lower
 * version, each ceremony gives [PasskeyException] with [PasskeyErrorCodes.UNSUPPORTED].
 *
 * The domain of the relying party must have `/.well-known/assetlinks.json` for the app,
 * and the server must accept the origin `android:apk-key-hash:...` of the app.
 *
 * [activity] gives the current activity: Credential Manager shows its sheet over it.
 */
public class CredentialManagerAuthenticator(
    context: Context,
    private val activity: () -> Activity?,
) : PasskeyAuthenticator {
    private val manager = CredentialManager.create(context.applicationContext)

    override suspend fun create(optionsJson: String): String {
        val activity = requireActivity()
        val response = try {
            manager.createCredential(activity, CreatePublicKeyCredentialRequest(optionsJson))
        } catch (e: CreateCredentialException) {
            throw PasskeyException(code(e), e)
        }
        return (response as? CreatePublicKeyCredentialResponse)?.registrationResponseJson
            ?: throw PasskeyException(PasskeyErrorCodes.FAILED)
    }

    override suspend fun get(optionsJson: String): String {
        val activity = requireActivity()
        val request = GetCredentialRequest(listOf(GetPublicKeyCredentialOption(optionsJson)))
        val response = try {
            manager.getCredential(activity, request)
        } catch (e: GetCredentialException) {
            throw PasskeyException(code(e), e)
        }
        return (response.credential as? PublicKeyCredential)?.authenticationResponseJson
            ?: throw PasskeyException(PasskeyErrorCodes.FAILED)
    }

    private fun requireActivity(): Activity {
        if (Build.VERSION.SDK_INT < MIN_API) throw PasskeyException(PasskeyErrorCodes.UNSUPPORTED)
        return activity() ?: throw PasskeyException(PasskeyErrorCodes.ABORTED)
    }

    internal companion object {
        /* Passkeys are available from Android 9. */
        const val MIN_API = 28

        fun code(e: CreateCredentialException): String = when (e) {
            is CreateCredentialCancellationException -> PasskeyErrorCodes.CANCELLED
            is CreateCredentialInterruptedException -> PasskeyErrorCodes.ABORTED
            is CreateCredentialUnsupportedException, is CreateCredentialProviderConfigurationException -> PasskeyErrorCodes.UNSUPPORTED
            is CreatePublicKeyCredentialDomException -> domCode(e.type)
            else -> PasskeyErrorCodes.FAILED
        }

        fun code(e: GetCredentialException): String = when (e) {
            is GetCredentialCancellationException -> PasskeyErrorCodes.CANCELLED
            is GetCredentialInterruptedException -> PasskeyErrorCodes.ABORTED
            is NoCredentialException -> PasskeyErrorCodes.NO_CREDENTIAL
            is GetCredentialUnsupportedException, is GetCredentialProviderConfigurationException -> PasskeyErrorCodes.UNSUPPORTED
            is GetPublicKeyCredentialDomException -> domCode(e.type)
            else -> PasskeyErrorCodes.FAILED
        }

        /*
         * The DOMException names of WebAuthn, in the type of the exception. WebAuthn gives
         * NotAllowedError for a cancel and also for a timeout. Credential Manager gives a
         * cancel of the person as a CancellationException, thus NotAllowedError is a failure.
         */
        private fun domCode(type: String): String = when {
            type.contains("InvalidStateError") -> PasskeyErrorCodes.EXISTS
            type.contains("SecurityError") -> PasskeyErrorCodes.SECURITY
            type.contains("AbortError") -> PasskeyErrorCodes.ABORTED
            type.contains("NotSupportedError") -> PasskeyErrorCodes.UNSUPPORTED
            else -> PasskeyErrorCodes.FAILED
        }
    }
}
