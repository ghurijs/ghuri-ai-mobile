package org.ghuri.ai.chat

import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.engine.darwin.Darwin
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import platform.UIKit.UIApplication
import platform.UIKit.UIBackgroundTaskIdentifier
import platform.UIKit.UIBackgroundTaskInvalid

internal actual fun defaultEngine(): HttpClientEngine = Darwin.create()

/** SwiftUI reads state on the main thread. */
internal actual fun watchDispatcher(): CoroutineDispatcher = Dispatchers.Main

/**
 * The system's background time (about 30 s) for a reply being written when the app leaves the screen, so a short
 * reply can finish (docs/mobile-client.md, section 3). Ended when the turn ends or the time is up.
 */
internal actual class BackgroundGrace actual constructor() {
    private var task: UIBackgroundTaskIdentifier = UIBackgroundTaskInvalid

    actual fun begin() {
        if (task != UIBackgroundTaskInvalid) return
        task = UIApplication.sharedApplication.beginBackgroundTaskWithName("Ghuri AI reply") { end() }
    }

    actual fun end() {
        val t = task
        if (t == UIBackgroundTaskInvalid) return
        task = UIBackgroundTaskInvalid
        UIApplication.sharedApplication.endBackgroundTask(t)
    }
}

internal actual fun platformImagePreparer(): ImagePreparer = IosImagePreparer
