package dev.blackorange.mdm

import android.app.Application

class MdmApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Prefs.init(this)
        Native.start(this)
    }
}
