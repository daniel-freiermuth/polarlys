package dev.daniel.polarlys

import android.app.Application
import android.content.Context
import dev.daniel.polarlys.alert.Notifications
import dev.daniel.polarlys.data.Repository
import java.io.File

class PolarlysApp : Application() {
    /** One for the UI and the background check: an HTTP cache directory allows a single owner. */
    val repository by lazy {
        // In cacheDir: Android may clear it under storage pressure; everything there can be downloaded again.
        Repository.create(File(cacheDir, "http"))
    }

    override fun onCreate() {
        super.onCreate()
        Notifications.createChannels(this)
    }
}

val Context.repository: Repository get() = (applicationContext as PolarlysApp).repository
