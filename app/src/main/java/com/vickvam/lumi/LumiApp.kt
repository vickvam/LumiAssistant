package com.vickvam.lumi

import android.app.Application
import com.vickvam.lumi.core.ChatEngine
import com.vickvam.lumi.core.RunManager
import com.vickvam.lumi.data.AppStore
import com.vickvam.lumi.work.BuildWatchWorker

class LumiApp : Application() {
    lateinit var store: AppStore
        private set
    lateinit var engine: ChatEngine
        private set
    lateinit var runs: RunManager
        private set

    override fun onCreate() {
        super.onCreate()
        store = AppStore(this)
        com.vickvam.lumi.api.PlanAuth.vault = store.secure
        engine = ChatEngine(store)
        runs = RunManager(this, store, engine)
        BuildWatchWorker.createChannel(this)
    }
}
