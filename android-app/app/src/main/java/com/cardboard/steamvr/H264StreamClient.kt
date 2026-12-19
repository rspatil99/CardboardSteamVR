package com.cardboard.steamvr

import android.media.MediaCodec
import android.media.MediaFormat
import android.os.Build
import android.view.Surface
import java.io.BufferedInputStream
import java.io.DataInputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Connects over TCP to pc-server/streamer.py and decodes length-prefixed H.264 Annex-B frames
 * directly onto the OpenGL SurfaceTexture using hardware MediaCodec.
 */
class H264StreamClient(
    private val hostIp: String,
    private val videoPort: Int,
    private val outputSurface: Surface,
    private val onStatus: (String) -> Unit
) {
    private val running = AtomicBoolean(false)
    private var workerThread: Thread? = null
    private var socket: Socket? = null
    private var codec: MediaCodec? = null

    fun start() {
        if (running.getAndSet(true)) return
        workerThread = Thread({
            while (running.get()) {
                try {
                    onStatus("Connecting to $hostIp:$videoPort...")
                    val sock = Socket()
                    sock.tcpNoDelay = true
                    sock.connect(InetSocketAddress(hostIp, videoPort), 4000)
                    socket = sock
                    onStatus("Connected! Waiting for video...")

                    val input = DataInputStream(BufferedInputStream(sock.getInputStream(), 65536))
                    // Read stream header: width (int32 BE), height (int32 BE)
                    val width = input.readInt().coerceIn(320, 4096)
                    val height = input.readInt().coerceIn(240, 2160)

                    val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height).apply {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                            setInteger(MediaFormat.KEY_LOW_LATENCY, 1)
                        }
                        setInteger(MediaFormat.KEY_PRIORITY, 0)
                    }

                    val mc = MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
                    mc.configure(format, outputSurface, null, 0)
                    mc.start()
                    codec = mc

                    onStatus("Streaming ${width}x${height} H.264")
                    val bufferInfo = MediaCodec.BufferInfo()
                    var frameCount = 0L

                    while (running.get()) {
                        val frameLen = input.readInt()
                        if (frameLen <= 0 || frameLen > 4 * 1024 * 1024) {
                            throw IllegalStateException("Invalid frame size: $frameLen")
                        }
                        val frameData = ByteArray(frameLen)
                        input.readFully(frameData)

                        val inIdx = mc.dequeueInputBuffer(10_000)
                        if (inIdx >= 0) {
                            val inBuf = mc.getInputBuffer(inIdx)
                            inBuf?.clear()
                            inBuf?.put(frameData)
                            mc.queueInputBuffer(inIdx, 0, frameLen, frameCount * 16666L, 0)
                            frameCount++
                        }

                        var outIdx = mc.dequeueOutputBuffer(bufferInfo, 0)
                        while (outIdx >= 0) {
                            mc.releaseOutputBuffer(outIdx, true)
                            outIdx = mc.dequeueOutputBuffer(bufferInfo, 0)
                        }
                    }
                } catch (e: Exception) {
                    if (running.get()) {
                        onStatus("Disconnected: ${e.message ?: "retrying..."}")
                        cleanupConnection()
                        try {
                            Thread.sleep(1500)
                        } catch (_: InterruptedException) {
                            break
                        }
                    }
                }
            }
            cleanupConnection()
        }, "H264StreamClient").apply { start() }
    }

    fun stop() {
        running.set(false)
        cleanupConnection()
        workerThread?.interrupt()
    }

    private fun cleanupConnection() {
        try { socket?.close() } catch (_: Exception) {}
        socket = null
        try {
            codec?.stop()
            codec?.release()
        } catch (_: Exception) {}
        codec = null
    }
}
