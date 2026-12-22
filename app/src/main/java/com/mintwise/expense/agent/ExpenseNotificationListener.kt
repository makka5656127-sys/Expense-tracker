package com.mintwise.expense.agent

import android.app.Notification
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.mintwise.expense.MintwiseApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class ExpenseNotificationListener : NotificationListenerService() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onListenerConnected() {
        super.onListenerConnected()
        val app = applicationContext as? MintwiseApp ?: return
        val time = SimpleDateFormat("HH:mm", Locale.US).format(Date())
        scope.launch {
            app.settings.addNotifLog("$time · СИСТЕМА · сервис подключён")
        }
    }

    override fun onListenerDisconnected() {
        val app = applicationContext as? MintwiseApp ?: return
        val time = SimpleDateFormat("HH:mm", Locale.US).format(Date())
        scope.launch {
            app.settings.addNotifLog("$time · СИСТЕМА · сервис отключён")
        }
        super.onListenerDisconnected()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        if (sbn.packageName == packageName) return

        val app = applicationContext as? MintwiseApp ?: return
        val extras = sbn.notification.extras
        val title = extras?.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val text = extras?.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()
        val bigText = extras?.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString().orEmpty()
        val subText = extras?.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString().orEmpty()
        val body = if (bigText.length >= text.length) bigText else text
        val combined = "$title $body $subText".trim()

        scope.launch {
            val postDate = Date(sbn.postTime)
            val time = SimpleDateFormat("HH:mm", Locale.US).format(postDate)
            val appName = resolveAppName(sbn.packageName)
            try {
                app.settings.setLastSeenApp("$time · $appName (${sbn.packageName})")

                val enabled = app.settings.autoCaptureEnabledFlow.first()
                if (!enabled) return@launch

                val allowedPackages = app.settings.allowedPackagesFlow.first()
                if (sbn.packageName !in allowedPackages) return@launch

                if (combined.isBlank()) {
                    app.settings.addNotifLog("$time · $appName · пустой текст уведомления")
                    return@launch
                }

                // Quick filter: skip messages without digits or containing 2FA/OTP/password keywords.
                if (!combined.any { it.isDigit() }) {
                    app.settings.addNotifLog("$time · $appName · пропуск (нет цифр)")
                    return@launch
                }
                val lower = combined.lowercase(Locale.ROOT)
                if (IGNORED_KEYWORDS.any { lower.contains(it) }) {
                    app.settings.addNotifLog("$time · $appName · пропуск (код/безопасность)")
                    return@launch
                }

                val fingerprint = "${sbn.packageName}|${title.trim().lowercase(Locale.ROOT)}|${body.trim().lowercase(Locale.ROOT)}|${sbn.postTime / 120_000L}"
                if (app.settings.isDuplicateAndMark(fingerprint)) {
                    app.settings.addNotifLog("$time · $appName · дубль")
                    return@launch
                }

                val apiKey = app.settings.apiKeyFlow.first().orEmpty()
                val baseUrl = app.settings.baseUrlFlow.first()
                val model = app.settings.modelFlow.first()

                val occurredOn = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(postDate)

                val status = app.agent.processNotification(
                    apiKey = apiKey,
                    baseUrl = baseUrl,
                    model = model,
                    appName = appName,
                    packageName = sbn.packageName,
                    title = title,
                    body = body,
                    occurredOn = occurredOn,
                    occurredTime = time,
                )
                app.settings.addNotifLog("$time · $appName · $status: ${combined.take(45)}")
            } catch (e: Exception) {
                app.settings.addNotifLog("$time · $appName · ошибка: ${e.message?.take(60) ?: "unknown"}")
            }
        }
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private fun resolveAppName(pkg: String): String = try {
        val pm = packageManager
        val appInfo = pm.getApplicationInfo(pkg, PackageManager.GET_META_DATA)
        pm.getApplicationLabel(appInfo).toString()
    } catch (_: Exception) {
        pkg
    }

    companion object {
        private val IGNORED_KEYWORDS = listOf(
            "otp",
            "код подтверждения",
            "verification code",
            "одноразовый пароль",
            "никому не сообщайте",
            "2fa",
            "cvv",
            "pin-код",
        )

        fun isAccessEnabled(context: Context): Boolean {
            val enabled = Settings.Secure.getString(
                context.contentResolver,
                "enabled_notification_listeners",
            )
            return enabled?.contains(context.packageName) == true
        }

        fun requestRebindService(context: Context) {
            try {
                requestRebind(ComponentName(context, ExpenseNotificationListener::class.java))
            } catch (_: Exception) {
            }
        }
    }
}
