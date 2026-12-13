package com.unlocker.app.diag

enum class TargetCategory(val label: String) {
    YOUTUBE_VIDEO("Видео"),
    YOUTUBE_THUMBS("Превью"),
    DPI_16K("DPI 16-20K"),
}

data class ProbeTarget(
    val key: String,
    val host: String,
    val path: String,
    val category: TargetCategory,
    val checks: List<ProbeCheckType>,
)

object TestTargets {
    val STANDARD_TARGETS: List<ProbeTarget> = listOf(
        ProbeTarget(
            key = "YouTubeWeb",
            host = "www.youtube.com",
            path = "/",
            category = TargetCategory.YOUTUBE_VIDEO,
            checks = listOf(ProbeCheckType.TLS_1_3, ProbeCheckType.TLS_1_2),
        ),
        ProbeTarget(
            key = "YouTubeVideoRedirect",
            host = "redirector.googlevideo.com",
            path = "/",
            category = TargetCategory.YOUTUBE_VIDEO,
            checks = listOf(ProbeCheckType.TLS_1_3, ProbeCheckType.TLS_1_2),
        ),
        ProbeTarget(
            key = "YouTubeCdnNode1",
            host = "rr1---sn-4g5ednsd.googlevideo.com",
            path = "/generate_204",
            category = TargetCategory.YOUTUBE_VIDEO,
            checks = listOf(ProbeCheckType.TLS_1_3, ProbeCheckType.TLS_1_2),
        ),
        ProbeTarget(
            key = "YouTubeCdnNode2",
            host = "rr1---sn-4g5e6nsz.googlevideo.com",
            path = "/generate_204",
            category = TargetCategory.YOUTUBE_VIDEO,
            checks = listOf(ProbeCheckType.TLS_1_3),
        ),
        ProbeTarget(
            key = "YouTubeManifest",
            host = "manifest.googlevideo.com",
            path = "/generate_204",
            category = TargetCategory.YOUTUBE_VIDEO,
            checks = listOf(ProbeCheckType.TLS_1_3),
        ),
        ProbeTarget(
            key = "YouTubeShort",
            host = "youtu.be",
            path = "/",
            category = TargetCategory.YOUTUBE_VIDEO,
            checks = listOf(ProbeCheckType.TLS_1_3),
        ),
        ProbeTarget(
            key = "YouTubeThumbJPEG",
            host = "i.ytimg.com",
            path = "/vi/dQw4w9WgXcQ/hqdefault.jpg",
            category = TargetCategory.YOUTUBE_THUMBS,
            checks = listOf(ProbeCheckType.HTTP_GET_BODY, ProbeCheckType.TLS_1_3),
        ),
        ProbeTarget(
            key = "YouTubeAvatar",
            host = "yt3.ggpht.com",
            path = "/",
            category = TargetCategory.YOUTUBE_THUMBS,
            checks = listOf(ProbeCheckType.TLS_1_3, ProbeCheckType.TLS_1_2),
        ),
        ProbeTarget(
            key = "GoogleGstatic",
            host = "www.gstatic.com",
            path = "/generate_204",
            category = TargetCategory.YOUTUBE_THUMBS,
            checks = listOf(ProbeCheckType.TLS_1_3),
        ),
    )

    val DPI_16K_TARGETS: List<ProbeTarget> = listOf(
        ProbeTarget(
            key = "DpiThumbMaxRes",
            host = "i.ytimg.com",
            path = "/vi/dQw4w9WgXcQ/maxresdefault.jpg",
            category = TargetCategory.DPI_16K,
            checks = listOf(ProbeCheckType.DPI_16K_RANGE),
        ),
    )
}
