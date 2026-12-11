package com.aegis.browser

import android.app.Application
import com.aegis.browser.di.AppContainer

/**
 * Process entry point.
 *
 * Owns the one [AppContainer] instance; everything downstream (the ViewModel,
 * the WebView kernel, the repositories) reads it from here, so there is exactly
 * one Room database, one DataStore, one OkHttp client and one extension host per
 * process.
 */
class AegisApplication : Application() {

    /** The application's object graph. Valid from [onCreate] onwards. */
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
    }

    override fun onTerminate() {
        // Only reached on emulators, but keeps the collector from outliving the
        // process inside a test harness.
        runCatching { container.close() }
        super.onTerminate()
    }
}
