package nl.fordis.app

import android.app.Application

class FordisApp : Application() {
    lateinit var runtime: FordisRuntime
        private set

    override fun onCreate() {
        super.onCreate()
        runtime = FordisRuntime(this)
    }
}
