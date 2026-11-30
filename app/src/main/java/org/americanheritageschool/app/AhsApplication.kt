package org.americanheritageschool.app

import android.app.Application
import org.americanheritageschool.app.core.AppSession

class AhsApplication : Application() {
    lateinit var session: AppSession
        private set

    override fun onCreate() {
        super.onCreate()
        session = AppSession(this)
        session.start()
    }
}
