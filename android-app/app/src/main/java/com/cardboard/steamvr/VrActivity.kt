package com.cardboard.steamvr

import android.opengl.GLSurfaceView
import android.os.Bundle
import android.view.GestureDetector
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import androidx.appcompat.app.AppCompatActivity
import com.cardboard.steamvr.databinding.ActivityVrBinding

class VrActivity : AppCompatActivity() {

    private lateinit var binding: ActivityVrBinding
    private lateinit var headTracker: HeadTracker
    private var streamClient: H264StreamClient? = null
    private lateinit var gestureDetector: GestureDetector

    private var demoMode = false
    private var hostIp = "127.0.0.1"
    private var videoPort = 9944
    private var trackingPort = 9945

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityVrBinding.inflate(layoutInflater)
        setContentView(binding.root)
        hideSystemUi()

        demoMode = intent.getBooleanExtra("demo_mode", false)
        hostIp = intent.getStringExtra("host_ip") ?: "127.0.0.1"
        videoPort = intent.getIntExtra("video_port", 9944)
        trackingPort = intent.getIntExtra("tracking_port", 9945)
        val distortion = intent.getBooleanExtra("distortion_enabled", true)
        val monoInput = intent.getBooleanExtra("mono_input", false)
        val k1 = intent.getFloatExtra("k1", 0.28f)

        headTracker = HeadTracker(this, hostIp, trackingPort, sendOverUdp = !demoMode)

        if (demoMode) {
            binding.tvVrOverlay.text = "3DoF Demo Mode — Double-tap to Recenter"
        }

        val renderer = CardboardRenderer(
            headTracker = headTracker,
            demoMode = demoMode,
            distortionEnabled = distortion,
            monoInput = monoInput,
            k1 = k1
        ) { videoSurface ->
            if (!demoMode) {
                streamClient = H264StreamClient(hostIp, videoPort, videoSurface) { status ->
                    runOnUiThread {
                        binding.tvVrOverlay.text = status
                    }
                }.also { it.start() }
            }
        }

        binding.glSurfaceView.setEGLContextClientVersion(3)
        binding.glSurfaceView.setRenderer(renderer)
        binding.glSurfaceView.renderMode = GLSurfaceView.RENDERMODE_CONTINUOUSLY

        gestureDetector = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onDoubleTap(e: MotionEvent): Boolean {
                headTracker.recenter()
                binding.tvVrOverlay.text = "View Recentered"
                return true
            }

            override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                headTracker.setButton(HeadTracker.BTN_RIGHT_TRIGGER, true)
                binding.glSurfaceView.postDelayed({
                    headTracker.setButton(HeadTracker.BTN_RIGHT_TRIGGER, false)
                }, 120)
                return true
            }
        })
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        return gestureDetector.onTouchEvent(event) || super.onTouchEvent(event)
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        return when (keyCode) {
            KeyEvent.KEYCODE_VOLUME_UP -> {
                headTracker.setButton(HeadTracker.BTN_RIGHT_TRIGGER, true)
                true
            }
            KeyEvent.KEYCODE_VOLUME_DOWN -> {
                headTracker.setButton(HeadTracker.BTN_LEFT_TRIGGER, true)
                true
            }
            else -> super.onKeyDown(keyCode, event)
        }
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent?): Boolean {
        return when (keyCode) {
            KeyEvent.KEYCODE_VOLUME_UP -> {
                headTracker.setButton(HeadTracker.BTN_RIGHT_TRIGGER, false)
                true
            }
            KeyEvent.KEYCODE_VOLUME_DOWN -> {
                headTracker.setButton(HeadTracker.BTN_LEFT_TRIGGER, false)
                true
            }
            else -> super.onKeyUp(keyCode, event)
        }
    }

    override fun onResume() {
        super.onResume()
        hideSystemUi()
        binding.glSurfaceView.onResume()
        headTracker.start()
    }

    override fun onPause() {
        super.onPause()
        headTracker.stop()
        binding.glSurfaceView.onPause()
    }

    override fun onDestroy() {
        super.onDestroy()
        streamClient?.stop()
    }

    private fun hideSystemUi() {
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
            window.insetsController?.let { controller ->
                controller.hide(WindowInsets.Type.statusBars() or WindowInsets.Type.navigationBars())
                controller.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
        } else {
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility = (
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                    or View.SYSTEM_UI_FLAG_FULLSCREEN
                    or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                )
        }
    }
}
