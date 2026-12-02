package com.personal.fintrack

import android.app.Application
import android.content.Context
import com.personal.fintrack.capture.CapturePipeline
import com.personal.fintrack.capture.SmsSweeper
import com.personal.fintrack.capture.SweepJobService
import com.personal.fintrack.data.AppSettings
import com.personal.fintrack.data.BackupManager
import com.personal.fintrack.data.Repository
import com.personal.fintrack.data.db.AppDatabase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class FinanceApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        container.appScope.launch { container.repo.ensureSeeded() }
        SweepJobService.ensureScheduled(this)
    }
}

/** Simple manual dependency container. */
class AppContainer(app: Application) {
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    val settings = AppSettings(app)
    val db: AppDatabase by lazy { AppDatabase.build(app) }
    val repo: Repository by lazy { Repository(db, app.getSharedPreferences("demo", Context.MODE_PRIVATE)) }
    val backup: BackupManager by lazy { BackupManager(app, db) }
    val capture: CapturePipeline by lazy { CapturePipeline(db) }
    val smsSweeper: SmsSweeper by lazy { SmsSweeper(app, capture) }
}

val Context.container: AppContainer get() = (applicationContext as FinanceApp).container
