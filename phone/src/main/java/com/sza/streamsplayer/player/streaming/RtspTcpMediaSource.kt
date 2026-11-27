package com.sza.streamsplayer.player.streaming

import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.rtsp.RtspMediaSource
import androidx.media3.exoplayer.source.MediaSource

/**
 * STREAM-BANK 06 section 9: every `rtsp://` source of the phone interleaves RTP on the RTSP TCP connection, the
 * chain FastMediaSorter reaches through `FullStreamProtocolSupport.createRtspMediaSource`. The engine default asks
 * UDP first and a TCP-only server answers 461, so a player that leaves RTSP to `DefaultMediaSourceFactory` (the
 * reachability probe, the inline and service audio players) must build its RTSP source here.
 */
@UnstableApi
internal fun createRtspTcpMediaSource(mediaItem: MediaItem): MediaSource =
    RtspMediaSource.Factory()
        .setForceUseRtpTcp(true)
        .setSocketFactory(SdpSessionNameSocketFactory())
        .createMediaSource(mediaItem)

/** True for an `rtsp://` address, the scheme compared the way the classifier and the Wear factory compare it. */
internal fun isRtspAddress(url: String): Boolean = url.startsWith("rtsp://", ignoreCase = true)
