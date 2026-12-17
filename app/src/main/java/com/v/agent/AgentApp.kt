package com.v.agent

import android.app.Application
import com.v.agent.di.AppContainer

class AgentApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
    }
}
