package com.example.devicemonitorv2.data.source

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.text.format.Formatter
import com.example.devicemonitorv2.domain.model.DeviceHardwareInfo
import com.example.devicemonitorv2.domain.model.ResourceUsage
import com.example.devicemonitorv2.domain.model.SystemResources
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

interface DeviceInfoDataSource {
    fun getHardwareInfo(): DeviceHardwareInfo
    suspend fun readSystemResources(): SystemResources
}

class AndroidDeviceInfoDataSource(
    private val context: Context,
) : DeviceInfoDataSource {

    override fun getHardwareInfo(): DeviceHardwareInfo {
        val socName = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            Build.SOC_MODEL.takeIf { it.isNotBlank() && it != Build.UNKNOWN }
                ?: Build.HARDWARE
        } else {
            Build.HARDWARE
        }

        return DeviceHardwareInfo(
            manufacturer = Build.MANUFACTURER.replaceFirstChar { it.uppercase() },
            model = Build.MODEL,
            socName = socName,
            androidVersion = Build.VERSION.RELEASE,
            apiLevel = Build.VERSION.SDK_INT,
        )
    }

    override suspend fun readSystemResources(): SystemResources = withContext(Dispatchers.IO) {
        SystemResources(
            storage = readStorageUsage(),
            memory = readMemoryUsage(),
        )
    }

    private fun readStorageUsage(): ResourceUsage {
        return try {
            val stat = StatFs(Environment.getDataDirectory().path)
            val blockSize = stat.blockSizeLong
            val totalBytes = stat.blockCountLong * blockSize
            val freeBytes = stat.availableBlocksLong * blockSize
            val usedBytes = (totalBytes - freeBytes).coerceAtLeast(0L)
            ResourceUsage(
                usedBytes = usedBytes,
                totalBytes = totalBytes,
                formattedUsed = Formatter.formatFileSize(context, usedBytes),
                formattedTotal = Formatter.formatFileSize(context, totalBytes),
            )
        } catch (_: Exception) {
            ResourceUsage.Empty
        }
    }

    private fun readMemoryUsage(): ResourceUsage {
        return try {
            val activityManager = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
                ?: return ResourceUsage.Empty
            val memInfo = ActivityManager.MemoryInfo()
            activityManager.getMemoryInfo(memInfo)

            val totalBytes = memInfo.totalMem
            val usedBytes = (totalBytes - memInfo.availMem).coerceAtLeast(0L)
            ResourceUsage(
                usedBytes = usedBytes,
                totalBytes = totalBytes,
                formattedUsed = Formatter.formatFileSize(context, usedBytes),
                formattedTotal = Formatter.formatFileSize(context, totalBytes),
            )
        } catch (_: Exception) {
            ResourceUsage.Empty
        }
    }
}
