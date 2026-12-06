package app.focus.android

import android.app.Activity
import android.content.Context
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricManager.Authenticators.BIOMETRIC_WEAK
import android.hardware.biometrics.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import android.hardware.biometrics.BiometricPrompt
import android.os.CancellationSignal

const val PHONE_LOCK = BIOMETRIC_WEAK or DEVICE_CREDENTIAL

fun authAvailable(context: Context): Boolean =
    context.getSystemService(BiometricManager::class.java).canAuthenticate(PHONE_LOCK) == BiometricManager.BIOMETRIC_SUCCESS

fun confirmWithPhoneLock(activity: Activity, title: String, subtitle: String, onResult: (Boolean) -> Unit) {
    var answered = false
    fun answer(ok: Boolean) {
        if (answered) return
        answered = true
        logEvent(activity, "phone lock ${if (ok) "accepted" else "not confirmed"} for \"$title\"")
        onResult(ok)
    }
    val prompt = BiometricPrompt.Builder(activity)
        .setTitle(title)
        .setSubtitle(subtitle)
        .setAllowedAuthenticators(PHONE_LOCK)
        .build()
    prompt.authenticate(
        CancellationSignal(),
        activity.mainExecutor,
        object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) = answer(true)
            override fun onAuthenticationError(errorCode: Int, errString: CharSequence?) = answer(false)
        },
    )
}
