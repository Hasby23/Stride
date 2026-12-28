package com.example.devicemonitorv2.domain.model

data class DeviceHardwareInfo(
    val manufacturer: String,
    val model: String,
    val socName: String,
    val androidVersion: String,
    val apiLevel: Int,
) {
    val displayName: String
        get() = if (model.startsWith(manufacturer, ignoreCase = true)) {
            model
        } else {
            "$manufacturer $model"
        }
}

data class ResourceUsage(
    val usedBytes: Long,
    val totalBytes: Long,
    val formattedUsed: String,
    val formattedTotal: String,
) {
    val fractionUsed: Float
        get() = if (totalBytes > 0L) {
            (usedBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
        } else {
            0f
        }

    val percentUsed: Int
        get() = (fractionUsed * 100f).toInt()

    companion object {
        val Empty = ResourceUsage(
            usedBytes = 0L,
            totalBytes = 0L,
            formattedUsed = "0 B",
            formattedTotal = "0 B",
        )
    }
}

data class SystemResources(
    val storage: ResourceUsage = ResourceUsage.Empty,
    val memory: ResourceUsage = ResourceUsage.Empty,
)
