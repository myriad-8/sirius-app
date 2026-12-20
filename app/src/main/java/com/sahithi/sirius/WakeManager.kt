package com.sahithi.sirius

import android.app.AlarmManager
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * Wake-up plan, kept on the phone so it works even without internet or the server.
 *
 * "Wake me at 7, buffer 30, every 10 min" -> rings at 7:00, 7:10, 7:20, 7:30. The LAST step is the
 * "keep going" phase: it rings non-stop and re-arms itself every minute until you type "good morning".
 */
object WakeManager {
    private const val PREFS = "wake"
    private const val KEY = "plan"
    private const val CODE_STEP = 1000
    private const val CODE_NAG = 2000
    private const val NAG_SECONDS = 60L
    private const val MAX_STEPS = 60
    const val ACTION_RING = "com.sahithi.sirius.RING"

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun loadPlan(ctx: Context): JSONObject? =
        prefs(ctx).getString(KEY, null)?.let { runCatching { JSONObject(it) }.getOrNull() }

    private fun ringIntent(ctx: Context, code: Int, stage: Int, last: Boolean, flags: Int): PendingIntent? {
        val i = Intent(ctx, AlarmReceiver::class.java).setAction(ACTION_RING)
            .putExtra("stage", stage).putExtra("last", last)
        return PendingIntent.getBroadcast(ctx, code, i, flags or PendingIntent.FLAG_IMMUTABLE)
    }

    private fun setClock(ctx: Context, whenMs: Long, code: Int, stage: Int, last: Boolean) {
        val am = ctx.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val show = PendingIntent.getActivity(ctx, 0, Intent(ctx, AlarmActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val op = ringIntent(ctx, code, stage, last, PendingIntent.FLAG_UPDATE_CURRENT) ?: return
        am.setAlarmClock(AlarmManager.AlarmClockInfo(whenMs, show), op)
    }

    private fun cancelCode(ctx: Context, code: Int) {
        val am = ctx.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val pi = ringIntent(ctx, code, 0, false, PendingIntent.FLAG_NO_CREATE) ?: return
        am.cancel(pi)
        pi.cancel()
    }

    /** Schedule a new plan (replaces any old one). */
    fun schedule(ctx: Context, atMs: Long, bufferMin: Int, intervalMin: Int) {
        cancelAll(ctx)
        val buffer = bufferMin.coerceIn(0, 240)
        val end = atMs + buffer * 60_000L
        var step = intervalMin.coerceIn(1, 60) * 60_000L
        if (buffer > 0) step = maxOf(step, (buffer * 60_000L) / (MAX_STEPS - 1))
        val steps = mutableListOf(atMs)
        var t = atMs + step
        while (t < end) {
            steps.add(t)
            t += step
        }
        if (end > atMs) steps.add(end)
        val plan = JSONObject().put("awake", false).put("steps", JSONArray(steps))
        prefs(ctx).edit().putString(KEY, plan.toString()).apply()
        arm(ctx, steps)
    }

    private fun arm(ctx: Context, steps: List<Long>) {
        val now = System.currentTimeMillis()
        steps.forEachIndexed { i, t ->
            if (t > now) setClock(ctx, t, CODE_STEP + i, i, i == steps.lastIndex)
        }
    }

    /** Called by AlarmReceiver every time one of the alarms fires. */
    fun onRing(ctx: Context, stage: Int, last: Boolean) {
        val plan = loadPlan(ctx) ?: return
        if (plan.optBoolean("awake")) return
        val continuous = last || stage < 0
        try {
            ctx.startForegroundService(Intent(ctx, RingService::class.java).putExtra("continuous", continuous))
        } catch (e: Exception) {
            RingService.postFallback(ctx)          // if Android refuses the service, at least show the full-screen alarm
        }
        if (continuous) setClock(ctx, System.currentTimeMillis() + NAG_SECONDS * 1000, CODE_NAG, -1, true)
    }

    /** She said good morning: stop everything for this plan. */
    fun markAwake(ctx: Context) {
        val plan = loadPlan(ctx) ?: JSONObject()
        prefs(ctx).edit().putString(KEY, plan.put("awake", true).toString()).apply()
        cancelAll(ctx)
    }

    fun cancelPlan(ctx: Context) {
        cancelAll(ctx)
        prefs(ctx).edit().remove(KEY).apply()
    }

    private fun cancelAll(ctx: Context) {
        for (i in 0..MAX_STEPS + 10) cancelCode(ctx, CODE_STEP + i)
        cancelCode(ctx, CODE_NAG)
        ctx.stopService(Intent(ctx, RingService::class.java))
    }

    /** After a phone restart: put the alarms back. */
    fun restore(ctx: Context) {
        val plan = loadPlan(ctx) ?: return
        if (plan.optBoolean("awake")) return
        val arr = plan.optJSONArray("steps") ?: return
        val steps = List(arr.length()) { arr.getLong(it) }
        if (steps.isEmpty()) return
        if (System.currentTimeMillis() > steps.last()) {
            setClock(ctx, System.currentTimeMillis() + 5_000, CODE_NAG, -1, true)   // past the end and not awake: ring now
        } else {
            arm(ctx, steps)
        }
    }

    /** Runs the instructions the server sent along with a reply. */
    fun handle(ctx: Context, action: JSONObject) {
        when (action.optString("type")) {
            "wakeup" -> {
                val at = runCatching {
                    LocalDateTime.parse(action.getString("at")).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
                }.getOrNull() ?: return
                schedule(ctx, at, action.optInt("buffer_minutes", 0), action.optInt("interval_minutes", 10))
                askForFullScreenPermissionOnce(ctx)
            }
            "cancel_wakeup" -> cancelPlan(ctx)
        }
    }

    /** Android 14+ may block the full-screen alarm screen until you allow it once. */
    private fun askForFullScreenPermissionOnce(ctx: Context) {
        if (Build.VERSION.SDK_INT < 34) return
        val nm = ctx.getSystemService(NotificationManager::class.java)
        if (nm.canUseFullScreenIntent() || prefs(ctx).getBoolean("asked_fsi", false)) return
        prefs(ctx).edit().putBoolean("asked_fsi", true).apply()
        runCatching {
            ctx.startActivity(
                Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, Uri.parse("package:${ctx.packageName}"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }
    }
}
