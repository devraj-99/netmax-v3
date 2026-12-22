package com.nuvio.app.features.linkplay

/** Content type used by watch progress / continue watching entries created from a pasted link. */
const val LinkPlaybackContentType = "link"

/** Title used when a link does not carry a usable file name. */
const val DefaultLinkPlaybackTitle = "Video from link"

data class LinkPlaybackTarget(
    val requestUrl: String,
    val playbackUrl: String,
    val streamType: String?,
    val contentType: String?,
    val contentLengthBytes: Long?,
    val suggestedTitle: String,
)

enum class LinkPlaybackFailureReason {
    EmptyLink,
    InvalidLink,
    UnsupportedScheme,
    Unreachable,
    NotFound,
    NotAVideo,
    Timeout,
    Unknown,
}

sealed interface LinkPlaybackResult {
    data class Ready(val target: LinkPlaybackTarget) : LinkPlaybackResult

    data class Failed(
        val reason: LinkPlaybackFailureReason,
        val detail: String? = null,
    ) : LinkPlaybackResult
}
