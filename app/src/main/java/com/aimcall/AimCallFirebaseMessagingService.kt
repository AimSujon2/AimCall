package com.aimcall

import android.util.Log
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage

/**
 * FCM transport scaffold only.
 *
 * A provider-specific SIP push gateway contract is required before a push can
 * safely wake/re-register Linphone or correlate a push with an incoming SIP INVITE.
 * No token or payload is forwarded to a third-party endpoint by this class.
 */
class AimCallFirebaseMessagingService : FirebaseMessagingService() {
    override fun onNewToken(token: String) {
        super.onNewToken(token)
        getSharedPreferences(PUSH_PREFS, MODE_PRIVATE)
            .edit()
            .putString(KEY_FCM_TOKEN, token)
            .apply()
        Log.i(TAG, "FCM token refreshed and stored locally")
    }

    override fun onMessageReceived(message: RemoteMessage) {
        super.onMessageReceived(message)
        val enabled = getSharedPreferences(PUSH_PREFS, MODE_PRIVATE)
            .getBoolean(KEY_ENABLED, false)
        if (!enabled) {
            Log.i(TAG, "Ignoring FCM message because AimCall push integration is disabled")
            return
        }

        // Deliberately do not start a SIP registration or fabricate an incoming
        // call here. The provider must define its push payload, call correlation,
        // wake-up policy and SIP re-registration sequence first.
        Log.i(TAG, "FCM data message received; provider gateway integration is not configured")
    }

    companion object {
        private const val TAG = "AimCall-FCM"
        private const val PUSH_PREFS = "aimcall_push"
        private const val KEY_ENABLED = "enabled"
        private const val KEY_FCM_TOKEN = "fcm_token"
    }
}
