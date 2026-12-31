package id.minggu.bayarin

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import java.util.Calendar

/** Pengingat harian "Catat keuanganmu hari ini". Pengaturan disimpan di SharedPreferences agar alarm tetap jalan walau aplikasi ditutup. */
object Reminder {
    private const val PREF = "pengingat"
    private const val CH_PREFIX = "pengingat_"
    private const val NOTIF_ID = 1001

    fun prefs(c: Context) = c.getSharedPreferences(PREF, Context.MODE_PRIVATE)

    fun save(c: Context, on: Boolean, h: Int, m: Int, tone: String) {
        prefs(c).edit().putBoolean("on", on).putInt("h", h.coerceIn(0, 23)).putInt("m", m.coerceIn(0, 59)).putString("tone", tone).apply()
    }

    private fun alarmIntent(c: Context) = PendingIntent.getBroadcast(
        c, 7, Intent(c, ReminderReceiver::class.java),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    )

    fun canExact(c: Context): Boolean {
        if (Build.VERSION.SDK_INT < 31) return true
        return c.getSystemService(AlarmManager::class.java).canScheduleExactAlarms()
    }

    /** Jadwalkan alarm berikutnya (jam yang dipilih, hari ini atau besok). Dipanggil ulang setiap kali alarm berbunyi. */
    fun schedule(c: Context) {
        val am = c.getSystemService(AlarmManager::class.java)
        val pi = alarmIntent(c)
        am.cancel(pi)
        val p = prefs(c)
        if (!p.getBoolean("on", false)) return
        val cal = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, p.getInt("h", 20)); set(Calendar.MINUTE, p.getInt("m", 0))
            set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
            if (timeInMillis <= System.currentTimeMillis() + 1000) add(Calendar.DAY_OF_MONTH, 1)
        }
        val t = cal.timeInMillis
        val ok = canExact(c) && runCatching { am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, t, pi) }.isSuccess
        if (!ok) runCatching { am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, t, pi) }
    }

    fun cancel(c: Context) {
        c.getSystemService(AlarmManager::class.java).cancel(alarmIntent(c))
    }

    /** Nada dari pengaturan; kosong atau tidak valid = nada notifikasi bawaan perangkat. */
    private fun toneUri(c: Context, s: String): Uri {
        val def = Settings.System.DEFAULT_NOTIFICATION_URI
        if (s.isEmpty()) return def
        val u = runCatching { Uri.parse(s) }.getOrNull() ?: return def
        val ok = u.authority?.endsWith(".files") == true ||
            runCatching { RingtoneManager.getRingtone(c, u)?.getTitle(c) != null }.getOrDefault(false)
        return if (ok) u else def
    }

    /** Suara notifikasi melekat pada channel dan tidak bisa diubah setelah dibuat, jadi tiap nada punya channel sendiri. */
    private fun channel(c: Context, tone: String): String {
        val nm = c.getSystemService(NotificationManager::class.java)
        val id = CH_PREFIX + (if (tone.isEmpty()) "bawaan" else Integer.toHexString(tone.hashCode()))
        if (nm.getNotificationChannel(id) == null) {
            val ch = NotificationChannel(id, "Pengingat catat keuangan", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "Pengingat harian untuk mencatat keuangan"
                setSound(
                    toneUri(c, tone),
                    AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_NOTIFICATION)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()
                )
                enableVibration(true)
            }
            nm.createNotificationChannel(ch)
        }
        nm.notificationChannels.filter { it.id.startsWith(CH_PREFIX) && it.id != id }.forEach { nm.deleteNotificationChannel(it.id) }
        return id
    }

    fun show(c: Context) {
        if (!NotificationManagerCompat.from(c).areNotificationsEnabled()) return
        val tone = prefs(c).getString("tone", "") ?: ""
        // Android 9 ke bawah: izin baca nada custom hilang setelah restart, jadi diberikan ulang
        if (Build.VERSION.SDK_INT < 29 && tone.isNotEmpty()) runCatching {
            val u = Uri.parse(tone)
            if (u.authority == "${c.packageName}.files")
                c.grantUriPermission("com.android.systemui", u, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val open = PendingIntent.getActivity(
            c, 8, Intent(c, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val n = NotificationCompat.Builder(c, channel(c, tone))
            .setSmallIcon(R.drawable.ic_stat_reminder)
            .setContentTitle("Bayarin")
            .setContentText(if (java.util.Locale.getDefault().language in listOf("in", "id")) "Catat keuanganmu hari ini" else "Record your finances today")
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setAutoCancel(true)
            .setContentIntent(open)
            .build()
        runCatching { NotificationManagerCompat.from(c).notify(NOTIF_ID, n) }
    }
}

class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        Reminder.show(c)
        Reminder.schedule(c) // jadwalkan lagi untuk besok
    }
}

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        Reminder.schedule(c) // alarm hilang setelah restart atau pembaruan aplikasi
    }
}
