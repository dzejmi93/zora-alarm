package rs.zora.alarm

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build

/**
 * Alarmi se zakazuju kao sistemski budilnik (setAlarmClock): zvone tačno i u režimu
 * štednje (Doze), a aplikacija između alarma ne radi ništa u pozadini.
 */
object Scheduler {
    const val EXTRA_ID = "id"
    const val EXTRA_SNOOZE = "snooze"
    const val TIMER_ID = -1
    private const val SNOOZE_BASE = 2_000_000
    const val SNOOZE_MIN = 5

    private fun pi(ctx: Context, req: Int, alarmId: Int, snooze: Boolean = false): PendingIntent {
        val i = Intent(ctx, AlarmReceiver::class.java)
            .putExtra(EXTRA_ID, alarmId)
            .putExtra(EXTRA_SNOOZE, snooze)
        return PendingIntent.getBroadcast(
            ctx, req, i, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun showPi(ctx: Context): PendingIntent = PendingIntent.getActivity(
        ctx, 0, Intent(ctx, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
    )

    private fun setAt(ctx: Context, req: Int, alarmId: Int, time: Long, snooze: Boolean = false) {
        val am = ctx.getSystemService(AlarmManager::class.java)
        val op = pi(ctx, req, alarmId, snooze)
        if (Build.VERSION.SDK_INT >= 31 && !am.canScheduleExactAlarms()) {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, time, op)
        } else {
            am.setAlarmClock(AlarmManager.AlarmClockInfo(time, showPi(ctx)), op)
        }
    }

    fun schedule(ctx: Context, a: Alarm) {
        val t = a.nextTrigger()
        if (t == null) cancel(ctx, a.id) else setAt(ctx, a.id, a.id, t)
    }

    fun cancel(ctx: Context, id: Int) {
        val am = ctx.getSystemService(AlarmManager::class.java)
        am.cancel(pi(ctx, id, id))
        if (id != TIMER_ID) am.cancel(pi(ctx, id + SNOOZE_BASE, id, true))
    }

    fun snooze(ctx: Context, id: Int) {
        if (id == TIMER_ID) return
        setAt(ctx, id + SNOOZE_BASE, id, System.currentTimeMillis() + SNOOZE_MIN * 60_000L, true)
    }

    fun startTimer(ctx: Context, end: Long) {
        Store.setTimerEnd(ctx, end)
        setAt(ctx, TIMER_ID, TIMER_ID, end)
    }

    fun cancelTimer(ctx: Context) {
        Store.setTimerEnd(ctx, 0L)
        cancel(ctx, TIMER_ID)
    }

    fun rescheduleAll(ctx: Context) {
        Store.alarms(ctx).forEach { schedule(ctx, it) }
        val te = Store.timerEnd(ctx)
        if (te > System.currentTimeMillis()) setAt(ctx, TIMER_ID, TIMER_ID, te) else if (te != 0L) Store.setTimerEnd(ctx, 0L)
    }
}
