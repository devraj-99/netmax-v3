package com.nuvio.app.features.linkplay

/**
 * Checks a pasted link on the network: follows redirects, reads the content type and returns the
 * playable target, or a failure the dialog can show. Implemented per platform.
 */
expect suspend fun resolveLinkPlayback(rawInput: String): LinkPlaybackResult
