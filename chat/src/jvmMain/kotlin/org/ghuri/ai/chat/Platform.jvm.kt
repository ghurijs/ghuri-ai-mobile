package org.ghuri.ai.chat

import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.engine.okhttp.OkHttp
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers

internal actual fun defaultEngine(): HttpClientEngine = OkHttp.create()

internal actual fun watchDispatcher(): CoroutineDispatcher = Dispatchers.Unconfined

internal actual class BackgroundGrace actual constructor() {
    actual fun begin() {}
    actual fun end() {}
}

/** The JVM target is for tests and tools, not for phones: photos are sent as they are. */
internal actual fun platformImagePreparer(): ImagePreparer = ImagePreparer { bytes, contentType, _, _ ->
    PreparedImage(bytes, contentType)
}
