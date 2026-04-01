package com.example.cameraimu.model

import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

data class Recording(
    val id: String = UUID.randomUUID().toString(),
    val date: Date,
    val videoFile: File,
    val csvFile: File
) {
    val displayName: String
        get() {
            val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault())
            return fmt.format(date)
        }

    val videoFileSize: String get() = formatSize(videoFile.length())
    val csvFileSize: String get() = formatSize(csvFile.length())

    private fun formatSize(bytes: Long): String {
        if (bytes < 1024) return "$bytes B"
        val kb = bytes / 1024.0
        if (kb < 1024) return "%.1f KB".format(kb)
        val mb = kb / 1024.0
        if (mb < 1024) return "%.1f MB".format(mb)
        val gb = mb / 1024.0
        return "%.1f GB".format(gb)
    }
}
