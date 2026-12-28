package com.ace6jly.app

import android.content.Context
import android.os.Environment
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class CameraSide(val key: String, val displayName: String) {
    FRONT("front", "前置摄像头"),
    BACK("back", "后置摄像头")
}

enum class NamingRule(val code: Int, val label: String) {
    YYYYMMDD_HHMMSS(0, "年月日时分秒 (20261228222030)"),
    MMDD_HHMMSS(1, "月日时分秒 (1228222030)"),
    DATE_SEQ(2, "日期_序号 (20261228_001)");

    companion object {
        fun fromCode(code: Int): NamingRule = entries.firstOrNull { it.code == code } ?: YYYYMMDD_HHMMSS
    }
}

data class CameraProfile(
    val side: CameraSide,
    val is4K: Boolean,               // true = 4K (3840x2160), false = 1080P (1920x1080)
    val fps: Int,                    // 30, 60, 120
    val prefix: String,              // 例如 "rec_"
    val namingRule: NamingRule,      // 命名规则
    val extension: String,           // ".mp4" 或 ".mkv"
    val savePath: String,            // 例如 "/storage/emulated/0/路过的风景"
    val sliceMinutes: Int,           // 3, 5, 10
    val maxFolderGB: Int             // 20, 50, 100
) {
    fun buildOutputFile(context: Context): File {
        val dir = File(savePath)
        if (!dir.exists()) {
            dir.mkdirs()
        }

        val now = Date()
        val baseName = when (namingRule) {
            NamingRule.YYYYMMDD_HHMMSS -> {
                SimpleDateFormat("yyyyMMddHHmmss", Locale.getDefault()).format(now)
            }
            NamingRule.MMDD_HHMMSS -> {
                SimpleDateFormat("MMddHHmmss", Locale.getDefault()).format(now)
            }
            NamingRule.DATE_SEQ -> {
                val datePart = SimpleDateFormat("yyyyMMdd", Locale.getDefault()).format(now)
                val prefs = context.getSharedPreferences("seq_prefs", Context.MODE_PRIVATE)
                val lastDate = prefs.getString("last_date_${side.key}", "")
                val nextSeq = if (lastDate == datePart) {
                    prefs.getInt("seq_${side.key}", 0) + 1
                } else {
                    1
                }
                prefs.edit()
                    .putString("last_date_${side.key}", datePart)
                    .putInt("seq_${side.key}", nextSeq)
                    .apply()
                "${datePart}_${String.format(Locale.US, "%03d", nextSeq)}"
            }
        }

        val cleanExt = if (extension.startsWith(".")) extension else ".$extension"
        val fileName = "${prefix}${baseName}${cleanExt}"
        return File(dir, fileName)
    }
}

object ConfigManager {
    private const val PREF_NAME = "ace_dashcam_profiles"

    fun loadProfile(context: Context, side: CameraSide): CameraProfile {
        val prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        val p = side.key

        val defaultPath = if (side == CameraSide.BACK) {
            File(Environment.getExternalStorageDirectory(), "路过的风景").absolutePath
        } else {
            File(Environment.getExternalStorageDirectory(), "前置记录").absolutePath
        }
        val defaultPrefix = if (side == CameraSide.BACK) "rec_" else "front_"

        return CameraProfile(
            side = side,
            is4K = prefs.getBoolean("${p}_is4k", side == CameraSide.BACK),
            fps = prefs.getInt("${p}_fps", if (side == CameraSide.BACK) 60 else 30),
            prefix = prefs.getString("${p}_prefix", defaultPrefix) ?: defaultPrefix,
            namingRule = NamingRule.fromCode(prefs.getInt("${p}_naming", NamingRule.YYYYMMDD_HHMMSS.code)),
            extension = prefs.getString("${p}_ext", ".mp4") ?: ".mp4",
            savePath = prefs.getString("${p}_path", defaultPath) ?: defaultPath,
            sliceMinutes = prefs.getInt("${p}_slice", 10),
            maxFolderGB = prefs.getInt("${p}_max_gb", 50)
        )
    }

    fun saveProfile(context: Context, profile: CameraProfile) {
        val prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        val p = profile.side.key
        prefs.edit()
            .putBoolean("${p}_is4k", profile.is4K)
            .putInt("${p}_fps", profile.fps)
            .putString("${p}_prefix", profile.prefix)
            .putInt("${p}_naming", profile.namingRule.code)
            .putString("${p}_ext", profile.extension)
            .putString("${p}_path", profile.savePath)
            .putInt("${p}_slice", profile.sliceMinutes)
            .putInt("${p}_max_gb", profile.maxFolderGB)
            .apply()
    }
}
