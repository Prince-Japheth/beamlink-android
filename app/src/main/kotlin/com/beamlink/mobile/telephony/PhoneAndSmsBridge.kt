package com.beamlink.mobile.telephony

import android.Manifest
import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.ContactsContract
import android.provider.Telephony
import android.telecom.TelecomManager
import android.telephony.SmsManager
import android.telephony.TelephonyManager
import android.util.Log
import androidx.core.content.ContextCompat
import com.beamlink.mobile.BeamLinkApplication
import com.beamlink.protocol.model.CallActionPayload
import com.beamlink.protocol.model.CallStatePayload
import com.beamlink.protocol.model.SmsReceivedPayload
import com.beamlink.protocol.model.SmsSendPayload
import com.beamlink.protocol.model.SmsSendResultPayload
import kotlinx.coroutines.launch

object PhoneAndSmsController {
    private const val TAG = "BeamLinkTel"

    val requiredPermissions: Array<String> = buildList {
        add(Manifest.permission.READ_PHONE_STATE)
        add(Manifest.permission.READ_CALL_LOG)
        add(Manifest.permission.CALL_PHONE)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            add(Manifest.permission.ANSWER_PHONE_CALLS)
        }
        add(Manifest.permission.READ_CONTACTS)
        add(Manifest.permission.RECEIVE_SMS)
        add(Manifest.permission.SEND_SMS)
        add(Manifest.permission.READ_SMS)
    }.toTypedArray()

    fun hasAllPermissions(context: Context): Boolean =
        requiredPermissions.all {
            ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED
        }

    fun resolveContactName(context: Context, number: String?): String? {
        if (number.isNullOrBlank()) return null
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) {
            return null
        }
        return runCatching {
            val uri = Uri.withAppendedPath(
                ContactsContract.PhoneLookup.CONTENT_FILTER_URI,
                Uri.encode(number)
            )
            context.contentResolver.query(
                uri,
                arrayOf(ContactsContract.PhoneLookup.DISPLAY_NAME),
                null,
                null,
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            }
        }.getOrNull()
    }

    @SuppressLint("MissingPermission")
    fun handleCallAction(context: Context, payload: CallActionPayload): String {
        val telecom = context.getSystemService(Context.TELECOM_SERVICE) as? TelecomManager
        return when (payload.action.lowercase()) {
            "answer" -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
                    ContextCompat.checkSelfPermission(context, Manifest.permission.ANSWER_PHONE_CALLS) == PackageManager.PERMISSION_GRANTED
                ) {
                    runCatching {
                        @Suppress("DEPRECATION")
                        telecom?.acceptRingingCall()
                        "Answered call"
                    }.getOrElse { "Could not answer: ${it.message}" }
                } else {
                    "Grant Answer Calls permission on Android."
                }
            }
            "reject", "hangup" -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P &&
                    ContextCompat.checkSelfPermission(context, Manifest.permission.ANSWER_PHONE_CALLS) == PackageManager.PERMISSION_GRANTED
                ) {
                    runCatching {
                        @Suppress("DEPRECATION")
                        val ended = telecom?.endCall() == true
                        if (ended) "Ended call" else "No active call to end"
                    }.getOrElse { "Could not end call: ${it.message}" }
                } else {
                    "Grant Answer Calls permission on Android."
                }
            }
            "dial" -> {
                val num = payload.number?.trim().orEmpty()
                if (num.isEmpty()) return "Empty phone number."
                val canDirectCall = ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.CALL_PHONE
                ) == PackageManager.PERMISSION_GRANTED
                val action = if (canDirectCall) Intent.ACTION_CALL else Intent.ACTION_DIAL
                val intent = Intent(action, Uri.parse("tel:${Uri.encode(num)}")).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                runCatching {
                    context.startActivity(intent)
                    if (canDirectCall) "Calling $num..." else "Opened dialer for $num"
                }.getOrElse { "Dial failed: ${it.message}" }
            }
            else -> "Unknown call action: ${payload.action}"
        }
    }

    fun handleSmsSend(context: Context, payload: SmsSendPayload): SmsSendResultPayload {
        val to = payload.to.trim()
        val body = payload.body
        if (to.isEmpty() || body.isEmpty()) {
            return SmsSendResultPayload(requestId = payload.requestId, success = false, error = "Recipient or message is empty.")
        }
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.SEND_SMS) != PackageManager.PERMISSION_GRANTED) {
            return SmsSendResultPayload(requestId = payload.requestId, success = false, error = "Grant Send SMS permission on Android.")
        }
        return runCatching {
            val smsManager: SmsManager = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                context.getSystemService(SmsManager::class.java)
            } else {
                @Suppress("DEPRECATION")
                SmsManager.getDefault()
            }
            val parts = smsManager.divideMessage(body)
            if (parts.size > 1) {
                smsManager.sendMultipartTextMessage(to, null, parts, null, null)
            } else {
                smsManager.sendTextMessage(to, null, body, null, null)
            }
            Log.i(TAG, "Sent SMS to $to (${parts.size} part(s))")
            SmsSendResultPayload(requestId = payload.requestId, success = true)
        }.getOrElse { err ->
            Log.e(TAG, "Failed to send SMS: ${err.message}")
            SmsSendResultPayload(requestId = payload.requestId, success = false, error = err.message ?: "SMS send failed")
        }
    }
}

class CallStateReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != TelephonyManager.ACTION_PHONE_STATE_CHANGED) return
        val app = context.applicationContext as? BeamLinkApplication ?: return
        val stateStr = intent.getStringExtra(TelephonyManager.EXTRA_STATE) ?: return
        val normalizedState = when (stateStr) {
            TelephonyManager.EXTRA_STATE_RINGING -> "ringing"
            TelephonyManager.EXTRA_STATE_OFFHOOK -> "offhook"
            TelephonyManager.EXTRA_STATE_IDLE -> "idle"
            else -> return
        }
        @Suppress("DEPRECATION")
        val number = intent.getStringExtra(TelephonyManager.EXTRA_INCOMING_NUMBER).orEmpty()
        val contactName = PhoneAndSmsController.resolveContactName(context, number)
        val payload = CallStatePayload(
            state = normalizedState,
            number = number,
            contactName = contactName
        )
        app.appGraph.scope.launch {
            app.appGraph.engine.sendCallState(payload)
        }
    }
}

class SmsReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Telephony.Sms.Intents.SMS_RECEIVED_ACTION) return
        val app = context.applicationContext as? BeamLinkApplication ?: return
        val messages = Telephony.Sms.Intents.getMessagesFromIntent(intent)
        if (messages.isNullOrEmpty()) return
        val sender = messages.firstOrNull()?.displayOriginatingAddress.orEmpty()
        val body = messages.joinToString(separator = "") { it.displayMessageBody.orEmpty() }
        val contactName = PhoneAndSmsController.resolveContactName(context, sender)
        val payload = SmsReceivedPayload(
            sender = sender,
            contactName = contactName,
            body = body
        )
        app.appGraph.scope.launch {
            app.appGraph.engine.sendSmsReceived(payload)
        }
    }
}

