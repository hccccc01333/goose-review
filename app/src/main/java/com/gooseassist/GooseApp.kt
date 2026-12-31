package com.gooseassist

import android.app.Application
import com.gooseassist.assist.ServiceLocator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class GooseApp : Application() {
    private val processStart=System.currentTimeMillis()
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        com.gooseassist.perception.OpenCvRuntime.ensureReady()
        ServiceLocator.init(this)
        appScope.launch {
            com.gooseassist.assist.SelfIdentityStore.load(this@GooseApp)?.let {
                com.gooseassist.assist.AssistRuntime.selfName.compareAndSet(null,it)
            }
            // Only repair interrupted recorder sessions. Imports are already complete.
            val db=com.gooseassist.data.db.AppDatabase.get(this@GooseApp)
            val old=db.gameDao().latestUnfinished() ?: return@launch
            if(old.startedAt<processStart) {
                val end=db.eventDao().lastRecordedAt(old.id) ?: old.startedAt
                db.gameDao().finishGame(old.id,maxOf(end,old.startedAt))
            }
        }
    }
}
