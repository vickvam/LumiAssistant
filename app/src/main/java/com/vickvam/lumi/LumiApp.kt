package com.vickvam.lumi

import android.app.Application
import com.vickvam.lumi.core.ChatEngine
import com.vickvam.lumi.data.AppStore
import com.vickvam.lumi.work.BuildWatchWorker

class LumiApp : Application() {
    lateinit var store: AppStore
        private set
    lateinit var engine: ChatEngine
        private set

    override fun onCreate() {
        super.onCreate()
        store = AppStore(this)
        engine = ChatEngine(store)
        BuildWatchWorker.createChannel(this)
    }
}
