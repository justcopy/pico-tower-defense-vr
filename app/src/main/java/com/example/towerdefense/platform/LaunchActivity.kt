package com.example.towerdefense.platform

import android.content.pm.PackageManager
import android.os.Bundle
import androidx.core.content.ContextCompat
import com.pico.spatial.ui.platform.stub.SpatialLaunchActivity

class LaunchActivity : SpatialLaunchActivity() {
    companion object {
        const val HAND_TRACKING_REQUEST = 1001
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        requestHandTrackingPermission()
    }

    private fun requestHandTrackingPermission() {
        val permission = "com.picovr.permission.HAND_TRACKING"
        if (ContextCompat.checkSelfPermission(this, permission) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(permission), HAND_TRACKING_REQUEST)
        }
    }
}
