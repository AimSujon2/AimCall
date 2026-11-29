package com.aimcall

import android.content.ComponentName
import android.content.Context
import android.telecom.PhoneAccount
import android.telecom.PhoneAccountHandle
import android.telecom.TelecomManager

/** Registers AimCall as a managed calling account in Android Telecom. */
object SipPhoneAccountManager {
    private const val ACCOUNT_ID = "aimcall_sip_account"

    fun handle(context: Context): PhoneAccountHandle =
        PhoneAccountHandle(
            ComponentName(context.applicationContext, AimCallConnectionService::class.java),
            ACCOUNT_ID
        )

    fun register(context: Context) {
        val telecomManager = context.getSystemService(TelecomManager::class.java)
        val account = PhoneAccount.builder(handle(context), "AimCall (SIP)")
            .setShortDescription("Place calls through your saved AimCall SIP account")
            .setCapabilities(PhoneAccount.CAPABILITY_CALL_PROVIDER)
            .addSupportedUriScheme("tel")
            .addSupportedUriScheme("sip")
            .build()
        telecomManager.registerPhoneAccount(account)
    }

    fun unregister(context: Context) {
        context.getSystemService(TelecomManager::class.java).unregisterPhoneAccount(handle(context))
    }
}
