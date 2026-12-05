package com.offlineconnect.core.mesh

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.PowerManager
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

data class DevicePowerState(
    val batteryPercent: Int,
    val isCharging: Boolean,
    val isPowerSaveMode: Boolean,
)

interface ResourcePolicyChecker {
    fun getPowerState(): DevicePowerState
    fun canRelay(policy: MeshRoutingPolicy): Boolean {
        val state = getPowerState()
        if (state.isPowerSaveMode && !state.isCharging) return false
        return state.isCharging || state.batteryPercent >= policy.minBatteryPercentForRelay
    }
}

@Singleton
class AndroidBatteryResourceMonitor @Inject constructor(
    @ApplicationContext private val context: Context,
) : ResourcePolicyChecker {

    override fun getPowerState(): DevicePowerState {
        val intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, 100) ?: 100
        val scale = intent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        val status = intent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val isCharging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
            status == BatteryManager.BATTERY_STATUS_FULL
        val pct = if (scale > 0) (level * 100) / scale else 100
        val powerManager = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
        val isPowerSave = powerManager?.isPowerSaveMode == true
        return DevicePowerState(
            batteryPercent = pct,
            isCharging = isCharging,
            isPowerSaveMode = isPowerSave,
        )
    }
}
