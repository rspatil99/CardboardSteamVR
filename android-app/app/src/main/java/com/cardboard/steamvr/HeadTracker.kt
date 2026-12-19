package com.cardboard.steamvr

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.opengl.Matrix
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

class HeadTracker(
    context: Context,
    private val hostIp: String,
    private val trackingPort: Int,
    private val sendOverUdp: Boolean
) : SensorEventListener {

    private val sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    private val rotationSensor: Sensor? =
        sensorManager.getDefaultSensor(Sensor.TYPE_GAME_ROTATION_VECTOR)
            ?: sensorManager.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)

    private val running = AtomicBoolean(false)
    private val buttonsMask = AtomicInteger(0)

    @Volatile
    private var yawOffsetDeg = 0f
    @Volatile
    private var needRecenter = true

    // Latest quaternion (x, y, z, w) for SteamVR and rotation matrix for demo renderer
    val rotationMatrix = FloatArray(16).apply { Matrix.setIdentityM(this, 0) }
    private val rawMatrix = FloatArray(16)
    private val remappedMatrix = FloatArray(16)
    private val tempQuat = FloatArray(4)

    private var udpSocket: DatagramSocket? = null
    private var targetAddress: InetAddress? = null
    private var sendThread: Thread? = null

    fun start() {
        if (running.getAndSet(true)) return
        rotationSensor?.let {
            sensorManager.registerListener(this, it, SensorManager.SENSOR_DELAY_FASTEST)
        }
        if (sendOverUdp) {
            sendThread = Thread({
                try {
                    udpSocket = DatagramSocket()
                    targetAddress = InetAddress.getByName(hostIp)
                    val packetBuf = ByteBuffer.allocate(32).order(ByteOrder.LITTLE_ENDIAN)
                    while (running.get()) {
                        packetBuf.clear()
                        // Magic 'CSVR' (0x52565343)
                        packetBuf.putInt(0x52565343)
                        synchronized(tempQuat) {
                            packetBuf.putFloat(tempQuat[0]) // qx
                            packetBuf.putFloat(tempQuat[1]) // qy
                            packetBuf.putFloat(tempQuat[2]) // qz
                            packetBuf.putFloat(tempQuat[3]) // qw
                        }
                        packetBuf.putInt(buttonsMask.get())
                        packetBuf.putLong(System.nanoTime())
                        val bytes = packetBuf.array()
                        val pkt = DatagramPacket(bytes, bytes.size, targetAddress, trackingPort)
                        udpSocket?.send(pkt)
                        Thread.sleep(5) // ~200 Hz
                    }
                } catch (_: Exception) {
                } finally {
                    udpSocket?.close()
                }
            }, "HeadTrackerUDP").apply { start() }
        }
    }

    fun stop() {
        running.set(false)
        sensorManager.unregisterListener(this)
        sendThread?.interrupt()
        udpSocket?.close()
    }

    fun recenter() {
        needRecenter = true
    }

    fun setButton(bit: Int, pressed: Boolean) {
        while (true) {
            val cur = buttonsMask.get()
            val next = if (pressed) cur or bit else cur and bit.inv()
            if (buttonsMask.compareAndSet(cur, next)) break
        }
    }

    override fun onSensorChanged(event: SensorEvent) {
        SensorManager.getRotationMatrixFromVector(rawMatrix, event.values)
        // Phone is mounted in landscape (Cardboard): remap X->Y, Y->-X
        SensorManager.remapCoordinateSystem(
            rawMatrix,
            SensorManager.AXIS_Y,
            SensorManager.AXIS_MINUS_X,
            remappedMatrix
        )

        // Extract yaw to support instant recenter
        val orientation = FloatArray(3)
        SensorManager.getOrientation(remappedMatrix, orientation)
        val currentYawDeg = Math.toDegrees(orientation[0].toDouble()).toFloat()
        if (needRecenter) {
            yawOffsetDeg = currentYawDeg
            needRecenter = false
        }

        val adjusted = FloatArray(16)
        Matrix.setIdentityM(adjusted, 0)
        Matrix.rotateM(adjusted, 0, -yawOffsetDeg, 0f, 1f, 0f)
        val finalMat = FloatArray(16)
        Matrix.multiplyMM(finalMat, 0, remappedMatrix, 0, adjusted, 0)

        synchronized(rotationMatrix) {
            System.arraycopy(finalMat, 0, rotationMatrix, 0, 16)
        }
        matrixToQuaternion(finalMat, tempQuat)
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}

    private fun matrixToQuaternion(m: FloatArray, out: FloatArray) {
        val trace = m[0] + m[5] + m[10]
        val qw: Float
        val qx: Float
        val qy: Float
        val qz: Float
        if (trace > 0f) {
            val s = kotlin.math.sqrt(trace + 1.0f) * 2f
            qw = 0.25f * s
            qx = (m[6] - m[9]) / s
            qy = (m[8] - m[2]) / s
            qz = (m[1] - m[4]) / s
        } else if (m[0] > m[5] && m[0] > m[10]) {
            val s = kotlin.math.sqrt(1.0f + m[0] - m[5] - m[10]) * 2f
            qw = (m[6] - m[9]) / s
            qx = 0.25f * s
            qy = (m[4] + m[1]) / s
            qz = (m[8] + m[2]) / s
        } else if (m[5] > m[10]) {
            val s = kotlin.math.sqrt(1.0f + m[5] - m[0] - m[10]) * 2f
            qw = (m[8] - m[2]) / s
            qx = (m[4] + m[1]) / s
            qy = 0.25f * s
            qz = (m[9] + m[6]) / s
        } else {
            val s = kotlin.math.sqrt(1.0f + m[10] - m[0] - m[5]) * 2f
            qw = (m[1] - m[4]) / s
            qx = (m[8] + m[2]) / s
            qy = (m[9] + m[6]) / s
            qz = 0.25f * s
        }
        synchronized(out) {
            out[0] = qx
            out[1] = qy
            out[2] = qz
            out[3] = qw
        }
    }

    companion object {
        const val BTN_RIGHT_TRIGGER = 1 shl 0
        const val BTN_LEFT_TRIGGER = 1 shl 1
        const val BTN_MENU = 1 shl 2
    }
}
