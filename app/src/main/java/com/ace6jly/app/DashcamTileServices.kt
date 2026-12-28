package com.ace6jly.app

import android.content.ComponentName
import android.content.Context
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService

abstract class BaseDashcamTileService(private val side: CameraSide) : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        refreshTile()
    }

    override fun onClick() {
        super.onClick()
        val action = if (side == CameraSide.FRONT) {
            HouService.ACTION_TOGGLE_FRONT
        } else {
            HouService.ACTION_TOGGLE_BACK
        }
        HouService.sendAction(this, action)

        // 乐观刷新 UI 状态，后续 HouService 状态广播会再次精准校准
        val willBeActive = if (side == CameraSide.FRONT) !HouService.isFrontRecording else !HouService.isBackRecording
        applyTileVisual(willBeActive)
    }

    private fun refreshTile() {
        val active = if (side == CameraSide.FRONT) HouService.isFrontRecording else HouService.isBackRecording
        applyTileVisual(active)
    }

    private fun applyTileVisual(active: Boolean) {
        val tile = qsTile ?: return
        tile.state = if (active) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.subtitle = if (active) "录制中" else "已停止"
        }
        tile.updateTile()
    }
}

class BackDashcamTileService : BaseDashcamTileService(CameraSide.BACK)

class FrontDashcamTileService : BaseDashcamTileService(CameraSide.FRONT)

object TileSyncHelper {
    fun requestRefreshAllTiles(context: Context) {
        try {
            TileService.requestListeningState(
                context,
                ComponentName(context, BackDashcamTileService::class.java)
            )
            TileService.requestListeningState(
                context,
                ComponentName(context, FrontDashcamTileService::class.java)
            )
        } catch (_: Exception) {
        }
    }
}
