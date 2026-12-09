package nl.fordos.app

import android.app.Application

class FordosApp : Application() {
    lateinit var runtime: FordosRuntime
        private set

    override fun onCreate() {
        super.onCreate()
        runtime = FordosRuntime(this)
    }
}
