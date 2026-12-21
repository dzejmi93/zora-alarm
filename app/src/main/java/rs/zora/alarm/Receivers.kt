package rs.zora.alarm

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat

class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        val id = intent.getIntExtra(Scheduler.EXTRA_ID, 0)
        val snooze = intent.getBooleanExtra(Scheduler.EXTRA_SNOOZE, false)
        if (id == Scheduler.TIMER_ID) {
            Store.setTimerEnd(ctx, 0L)
        } else {
            val a = Store.get(ctx, id) ?: return
            if (a.repeats()) Scheduler.schedule(ctx, a)
            else if (!snooze) Store.upsert(ctx, a.copy(enabled = false))
        }
        val s = Intent(ctx, AlarmService::class.java).putExtra(Scheduler.EXTRA_ID, id)
        ContextCompat.startForegroundService(ctx, s)
    }
}

/** Posle restarta telefona, promene vremena ili ažuriranja aplikacije ponovo zakazuje alarme. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        Scheduler.rescheduleAll(ctx)
    }
}
