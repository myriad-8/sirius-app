package com.sahithi.sirius

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        WakeManager.onRing(context, intent.getIntExtra("stage", -1), intent.getBooleanExtra("last", true))
    }
}
