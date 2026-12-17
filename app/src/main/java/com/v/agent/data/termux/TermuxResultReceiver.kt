package com.v.agent.data.termux

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.v.agent.AgentApp

class TermuxResultReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != TermuxBridge.ACTION_RESULT) return
        val token = intent.getStringExtra(TermuxBridge.EXTRA_TOKEN).orEmpty()
        val stdout = intent.getStringExtra(TermuxBridge.EXTRA_STDOUT).orEmpty()
        val stderr = intent.getStringExtra(TermuxBridge.EXTRA_STDERR).orEmpty()
        val exit = intent.getIntExtra(TermuxBridge.EXTRA_EXIT, -1)
        (context.applicationContext as? AgentApp)?.container?.termux?.deliverResult(token, stdout, stderr, exit)
    }
}
