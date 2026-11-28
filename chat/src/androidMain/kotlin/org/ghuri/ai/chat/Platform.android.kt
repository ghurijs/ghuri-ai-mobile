package org.ghuri.ai.chat

import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.engine.okhttp.OkHttp
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers

internal actual fun defaultEngine(): HttpClientEngine = OkHttp.create()

/** Android reads `state` with collectAsStateWithLifecycle(); `watch` calls back where the state changed. */
internal actual fun watchDispatcher(): CoroutineDispatcher = Dispatchers.Unconfined

/** Android keeps the process running for a while after the app leaves the screen: nothing to ask for. */
internal actual class BackgroundGrace actual constructor() {
    actual fun begin() {}
    actual fun end() {}
}

internal actual fun platformImagePreparer(): ImagePreparer = AndroidImagePreparer
