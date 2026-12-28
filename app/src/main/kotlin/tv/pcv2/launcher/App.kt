package tv.pcv2.launcher

import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Handler
import android.os.Looper
import tv.pcv2.launcher.core.Apps
import tv.pcv2.launcher.core.Avatars
import tv.pcv2.launcher.core.Store
import tv.pcv2.launcher.ui.Look
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

class App : Application() {
    lateinit var store: Store
    lateinit var apps: Apps
    lateinit var avatars: Avatars
    lateinit var session: Session
    lateinit var updater: Updater
    lateinit var sounds: Sounds
    val main = Handler(Looper.getMainLooper())
    val io: ExecutorService = Executors.newFixedThreadPool(2)

    override fun onCreate() {
        super.onCreate()
        store = Store(this)
        apps = Apps(this)
        avatars = Avatars(this)
        Look.modern = store.modernLook
        sounds = Sounds(this)
        session = Session(this)
        updater = Updater(this)

        registerReceiver(object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) {
                when (i.action) {
                    Intent.ACTION_SCREEN_OFF -> session.onScreenOff()
                    Intent.ACTION_SCREEN_ON -> session.onScreenOn()
                    Intent.ACTION_DREAMING_STARTED -> session.dreaming = true
                    Intent.ACTION_DREAMING_STOPPED -> session.dreaming = false
                }
            }
        }, IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_DREAMING_STARTED)
            addAction(Intent.ACTION_DREAMING_STOPPED)
        })
        GuardService.tryEnable(this)
    }
}

val Context.app: App get() = applicationContext as App
