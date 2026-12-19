package com.cardboard.steamvr

import android.content.Intent
import android.os.Bundle
import android.widget.SeekBar
import androidx.appcompat.app.AppCompatActivity
import com.cardboard.steamvr.databinding.ActivityMainBinding

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        val prefs = getSharedPreferences("cardboard_vr_prefs", MODE_PRIVATE)
        binding.etHostIp.setText(prefs.getString("host_ip", "100.64.0.1"))
        binding.etVideoPort.setText(prefs.getInt("video_port", 9944).toString())
        binding.etTrackingPort.setText(prefs.getInt("tracking_port", 9945).toString())
        binding.swDistortion.isChecked = prefs.getBoolean("distortion_enabled", true)
        binding.swMonoInput.isChecked = prefs.getBoolean("mono_input", false)

        val savedK1 = prefs.getInt("k1_int", 28)
        binding.sbDistortion.progress = savedK1
        binding.tvDistortionLabel.text = "Lens Warp (k1): ${String.format("%.2f", savedK1 / 100f)}"

        binding.sbDistortion.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                binding.tvDistortionLabel.text = "Lens Warp (k1): ${String.format("%.2f", progress / 100f)}"
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: SeekBar?) {}
        })

        binding.btnConnect.setOnClickListener {
            launchVr(demoMode = false)
        }

        binding.btnDemo.setOnClickListener {
            launchVr(demoMode = true)
        }
    }

    private fun launchVr(demoMode: Boolean) {
        val hostIp = binding.etHostIp.text?.toString()?.trim().orEmpty().ifEmpty { "127.0.0.1" }
        val videoPort = binding.etVideoPort.text?.toString()?.toIntOrNull() ?: 9944
        val trackingPort = binding.etTrackingPort.text?.toString()?.toIntOrNull() ?: 9945
        val distortion = binding.swDistortion.isChecked
        val monoInput = binding.swMonoInput.isChecked
        val k1Int = binding.sbDistortion.progress

        getSharedPreferences("cardboard_vr_prefs", MODE_PRIVATE).edit()
            .putString("host_ip", hostIp)
            .putInt("video_port", videoPort)
            .putInt("tracking_port", trackingPort)
            .putBoolean("distortion_enabled", distortion)
            .putBoolean("mono_input", monoInput)
            .putInt("k1_int", k1Int)
            .apply()

        val intent = Intent(this, VrActivity::class.java).apply {
            putExtra("demo_mode", demoMode)
            putExtra("host_ip", hostIp)
            putExtra("video_port", videoPort)
            putExtra("tracking_port", trackingPort)
            putExtra("distortion_enabled", distortion)
            putExtra("mono_input", monoInput)
            putExtra("k1", k1Int / 100f)
        }
        startActivity(intent)
    }
}
