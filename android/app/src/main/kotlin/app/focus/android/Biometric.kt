package app.focus.android

import android.app.Activity
import android.content.Context
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricManager.Authenticators.BIOMETRIC_STRONG
import android.hardware.biometrics.BiometricPrompt
import android.os.CancellationSignal

fun fingerprintAvailable(context: Context): Boolean =
    context.getSystemService(BiometricManager::class.java).canAuthenticate(BIOMETRIC_STRONG) == BiometricManager.BIOMETRIC_SUCCESS

fun confirmWithFingerprint(activity: Activity, title: String, subtitle: String, onResult: (Boolean) -> Unit) {
    val executor = activity.mainExecutor
    var answered = false
    fun answer(ok: Boolean) {
        if (answered) return
        answered = true
        logEvent(activity, "fingerprint ${if (ok) "accepted" else "not confirmed"} for \"$title\"")
        onResult(ok)
    }
    val prompt = BiometricPrompt.Builder(activity)
        .setTitle(title)
        .setSubtitle(subtitle)
        .setAllowedAuthenticators(BIOMETRIC_STRONG)
        .setNegativeButton("Cancel", executor) { _, _ -> answer(false) }
        .build()
    prompt.authenticate(
        CancellationSignal(),
        executor,
        object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) = answer(true)
            override fun onAuthenticationError(errorCode: Int, errString: CharSequence?) = answer(false)
        },
    )
}
