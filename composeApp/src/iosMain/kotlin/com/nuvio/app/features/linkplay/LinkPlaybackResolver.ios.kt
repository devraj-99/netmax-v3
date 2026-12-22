package com.nuvio.app.features.linkplay

actual suspend fun resolveLinkPlayback(rawInput: String): LinkPlaybackResult =
    LinkPlaybackResult.Failed(
        reason = LinkPlaybackFailureReason.Unknown,
        detail = "Link playback is only available on Android",
    )
