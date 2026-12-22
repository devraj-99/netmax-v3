package com.nuvio.app.features.linkplay

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL

private const val ConnectTimeoutMs = 12_000
private const val ReadTimeoutMs = 12_000
private const val MaxRedirects = 6
private const val UserAgent = "NetMax-Android"

actual suspend fun resolveLinkPlayback(rawInput: String): LinkPlaybackResult =
    withContext(Dispatchers.IO) {
        when (val normalized = normalizeLinkInput(rawInput)) {
            is NormalizedLink.Invalid -> LinkPlaybackResult.Failed(normalized.reason)
            is NormalizedLink.Valid -> probeLink(normalized.url)
        }
    }

private sealed interface ProbeOutcome {
    data class Success(val response: ProbeResponse) : ProbeOutcome
    data class Failure(val reason: LinkPlaybackFailureReason, val detail: String? = null) : ProbeOutcome
    data class Retry(val detail: String? = null) : ProbeOutcome
}

private data class ProbeResponse(
    val requestUrl: String,
    val finalUrl: String,
    val statusCode: Int,
    val contentType: String?,
    val contentDisposition: String?,
    val contentLengthBytes: Long?,
)

private fun probeLink(startUrl: String): LinkPlaybackResult {
    val headOutcome = followRedirects(startUrl, useHead = true)
    val outcome = when (headOutcome) {
        is ProbeOutcome.Retry -> followRedirects(startUrl, useHead = false)
        else -> headOutcome
    }
    return when (outcome) {
        is ProbeOutcome.Retry -> LinkPlaybackResult.Failed(LinkPlaybackFailureReason.Unreachable, outcome.detail)
        is ProbeOutcome.Failure -> LinkPlaybackResult.Failed(outcome.reason, outcome.detail)
        is ProbeOutcome.Success -> buildResult(outcome.response)
    }
}

private fun followRedirects(startUrl: String, useHead: Boolean): ProbeOutcome {
    var currentUrl = startUrl
    var redirects = 0
    while (redirects <= MaxRedirects) {
        val connection = try {
            (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                connectTimeout = ConnectTimeoutMs
                readTimeout = ReadTimeoutMs
                requestMethod = if (useHead) "HEAD" else "GET"
                if (!useHead) setRequestProperty("Range", "bytes=0-0")
                setRequestProperty("User-Agent", UserAgent)
                setRequestProperty("Accept", "*/*")
            }
        } catch (timeout: SocketTimeoutException) {
            return ProbeOutcome.Failure(LinkPlaybackFailureReason.Timeout)
        } catch (error: IOException) {
            return ProbeOutcome.Failure(LinkPlaybackFailureReason.Unreachable, error.describe())
        } catch (error: Exception) {
            return ProbeOutcome.Failure(LinkPlaybackFailureReason.InvalidLink)
        }

        try {
            val status = connection.responseCode
            if (status in 300..399) {
                val location = connection.getHeaderField("Location")
                if (location.isNullOrBlank()) {
                    return ProbeOutcome.Failure(LinkPlaybackFailureReason.Unreachable, "HTTP $status")
                }
                val nextUrl = runCatching { URL(URL(currentUrl), location).toString() }.getOrNull()
                    ?: return ProbeOutcome.Failure(LinkPlaybackFailureReason.InvalidLink)
                if (nextUrl.startsWith("http://", ignoreCase = true) ||
                    nextUrl.startsWith("https://", ignoreCase = true)
                ) {
                    currentUrl = nextUrl
                    redirects += 1
                    continue
                }
                return ProbeOutcome.Failure(
                    reason = LinkPlaybackFailureReason.UnsupportedScheme,
                    detail = nextUrl.substringBefore(':'),
                )
            }
            if (useHead && (status == 400 || status == 403 || status == 405 || status == 501)) {
                return ProbeOutcome.Retry("HTTP $status")
            }
            if (status == 404 || status == 410) {
                return ProbeOutcome.Failure(LinkPlaybackFailureReason.NotFound, "HTTP $status")
            }
            if (status == 401 || status == 403) {
                return ProbeOutcome.Failure(
                    reason = LinkPlaybackFailureReason.Unreachable,
                    detail = "HTTP $status - the link may have expired",
                )
            }
            if (status !in 200..299) {
                return ProbeOutcome.Failure(LinkPlaybackFailureReason.Unreachable, "HTTP $status")
            }
            return ProbeOutcome.Success(
                ProbeResponse(
                    requestUrl = startUrl,
                    finalUrl = connection.url?.toString() ?: currentUrl,
                    statusCode = status,
                    contentType = connection.contentType,
                    contentDisposition = connection.getHeaderField("Content-Disposition"),
                    contentLengthBytes = connection.getHeaderField("Content-Length")?.trim()?.toLongOrNull()
                        ?.takeIf { it > 0L },
                ),
            )
        } catch (timeout: SocketTimeoutException) {
            return ProbeOutcome.Failure(LinkPlaybackFailureReason.Timeout)
        } catch (error: IOException) {
            return ProbeOutcome.Failure(LinkPlaybackFailureReason.Unreachable, error.describe())
        } catch (error: Exception) {
            return ProbeOutcome.Failure(LinkPlaybackFailureReason.Unknown)
        } finally {
            runCatching { connection.disconnect() }
        }
    }
    return ProbeOutcome.Failure(LinkPlaybackFailureReason.Unreachable, "Too many redirects")
}

private fun buildResult(response: ProbeResponse): LinkPlaybackResult {
    val contentType = response.contentType?.substringBefore(';')?.trim()?.takeIf { it.isNotEmpty() }
    if (!isPlayableLinkContentType(contentType, response.finalUrl)) {
        return LinkPlaybackResult.Failed(LinkPlaybackFailureReason.NotAVideo, contentType)
    }
    return LinkPlaybackResult.Ready(
        LinkPlaybackTarget(
            requestUrl = response.requestUrl,
            playbackUrl = response.finalUrl,
            streamType = streamTypeForLink(contentType, response.finalUrl),
            contentType = contentType,
            contentLengthBytes = response.contentLengthBytes,
            suggestedTitle = titleFromLink(response.finalUrl, response.contentDisposition),
        ),
    )
}

private fun IOException.describe(): String? =
    message?.trim()?.take(160)?.takeIf { it.isNotEmpty() }
        ?: this::class.simpleName
