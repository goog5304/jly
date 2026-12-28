package com.ace6jly.app

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.provider.DocumentsContract
import android.widget.Button
import android.widget.EditText
import android.widget.RadioGroup
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import java.io.File

class SettingsActivity : AppCompatActivity() {

    private var currentSide: CameraSide = CameraSide.BACK

    private lateinit var rgSide: RadioGroup
    private lateinit var rgResolution: RadioGroup
    private lateinit var rgFps: RadioGroup
    private lateinit var etPrefix: EditText
    private lateinit var rgNaming: RadioGroup
    private lateinit var rgExt: RadioGroup
    private lateinit var etSavePath: EditText
    private lateinit var btnPickFolder: Button
    private lateinit var btnOpenFolder: Button
    private lateinit var rgSlice: RadioGroup
    private lateinit var rgQuota: RadioGroup
    private lateinit var btnSaveSettings: Button

    private val folderPickerLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { uri: Uri? ->
        if (uri != null) {
            val realPath = resolveTreeUriToPath(uri)
            if (realPath != null) {
                etSavePath.setText(realPath)
            } else {
                Toast.makeText(this, "已选择目录，如路径未自动转换可手动微调", Toast.LENGTH_SHORT).show()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_settings)

        bindViews()
        loadSideToUi(currentSide)

        rgSide.setOnCheckedChangeListener { _, checkedId ->
            currentSide = if (checkedId == R.id.rbSideFront) CameraSide.FRONT else CameraSide.BACK
            loadSideToUi(currentSide)
        }

        btnPickFolder.setOnClickListener {
            folderPickerLauncher.launch(null)
        }

        btnOpenFolder.setOnClickListener {
            openCurrentFolder()
        }

        btnSaveSettings.setOnClickListener {
            saveUiToSide(currentSide)
        }
    }

    private fun bindViews() {
        rgSide = findViewById(R.id.rgSide)
        rgResolution = findViewById(R.id.rgResolution)
        rgFps = findViewById(R.id.rgFps)
        etPrefix = findViewById(R.id.etPrefix)
        rgNaming = findViewById(R.id.rgNaming)
        rgExt = findViewById(R.id.rgExt)
        etSavePath = findViewById(R.id.etSavePath)
        btnPickFolder = findViewById(R.id.btnPickFolder)
        btnOpenFolder = findViewById(R.id.btnOpenFolder)
        rgSlice = findViewById(R.id.rgSlice)
        rgQuota = findViewById(R.id.rgQuota)
        btnSaveSettings = findViewById(R.id.btnSaveSettings)
    }
    private fun loadSideToUi(side: CameraSide) {
        val profile = ConfigManager.loadProfile(this, side)

        rgResolution.check(if (profile.is4K) R.id.rbRes4K else R.id.rbRes1080)

        rgFps.check(
            when (profile.fps) {
                120 -> R.id.rbFps120
                60 -> R.id.rbFps60
                else -> R.id.rbFps30
            }
        )

        etPrefix.setText(profile.prefix)

        rgNaming.check(
            when (profile.namingRule) {
                NamingRule.MMDD_HHMMSS -> R.id.rbNamingMmDd
                NamingRule.DATE_SEQ -> R.id.rbNamingSeq
                else -> R.id.rbNamingYyyyMmDd
            }
        )

        rgExt.check(if (profile.extension.equals(".mkv", true)) R.id.rbExtMkv else R.id.rbExtMp4)
        etSavePath.setText(profile.savePath)

        rgSlice.check(
            when (profile.sliceMinutes) {
                3 -> R.id.rbSlice3
                5 -> R.id.rbSlice5
                else -> R.id.rbSlice10
            }
        )

        rgQuota.check(
            when (profile.maxFolderGB) {
                20 -> R.id.rbQuota20
                100 -> R.id.rbQuota100
                else -> R.id.rbQuota50
            }
        )

        btnSaveSettings.text = "保存【${side.displayName}】设置"
    }

    private fun saveUiToSide(side: CameraSide) {
        val is4K = rgResolution.checkedRadioButtonId == R.id.rbRes4K
        val fps = when (rgFps.checkedRadioButtonId) {
            R.id.rbFps120 -> 120
            R.id.rbFps60 -> 60
            else -> 30
        }
        val prefix = etPrefix.text.toString()
        val naming = when (rgNaming.checkedRadioButtonId) {
            R.id.rbNamingMmDd -> NamingRule.MMDD_HHMMSS
            R.id.rbNamingSeq -> NamingRule.DATE_SEQ
            else -> NamingRule.YYYYMMDD_HHMMSS
        }
        val ext = if (rgExt.checkedRadioButtonId == R.id.rbExtMkv) ".mkv" else ".mp4"
        val rawPath = etSavePath.text.toString().trim().ifEmpty {
            File(Environment.getExternalStorageDirectory(), "路过的风景").absolutePath
        }
        val slice = when (rgSlice.checkedRadioButtonId) {
            R.id.rbSlice3 -> 3
            R.id.rbSlice5 -> 5
            else -> 10
        }
        val quota = when (rgQuota.checkedRadioButtonId) {
            R.id.rbQuota20 -> 20
            R.id.rbQuota100 -> 100
            else -> 50
        }

        val profile = CameraProfile(side, is4K, fps, prefix, naming, ext, rawPath, slice, quota)
        ConfigManager.saveProfile(this, profile)
        File(rawPath).mkdirs()
        Toast.makeText(this, "已保存【${side.displayName}】设置", Toast.LENGTH_SHORT).show()
    }

    private fun openCurrentFolder() {
        val path = etSavePath.text.toString().trim()
        val dir = File(path)
        if (!dir.exists()) dir.mkdirs()

        val root = Environment.getExternalStorageDirectory().absolutePath
        val relative = if (path.startsWith(root)) path.removePrefix(root).trimStart('/') else ""
        val docId = if (relative.isEmpty()) "primary:" else "primary:$relative"
        val treeUri = DocumentsContract.buildDocumentUri("com.android.externalstorage.documents", docId)

        try {
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(treeUri, "vnd.android.document/directory")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            startActivity(intent)
        } catch (_: Exception) {
            Toast.makeText(this, "目录路径：$path", Toast.LENGTH_LONG).show()
        }
    }

    private fun resolveTreeUriToPath(uri: Uri): String? {
        val docId = DocumentsContract.getTreeDocumentId(uri)
        val parts = docId.split(":")
        if (parts.isNotEmpty() && parts[0].equals("primary", ignoreCase = true)) {
            val sub = if (parts.size > 1) parts[1] else ""
            return File(Environment.getExternalStorageDirectory(), sub).absolutePath
        }
        return null
    }
}
