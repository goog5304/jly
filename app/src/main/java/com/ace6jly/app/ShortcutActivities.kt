package com.ace6jly.app

import android.app.Activity
import android.os.Bundle

/**
 * MacroDroid 入口 1：切换前置摄像头录制
 */
class ToggleFrontActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        HouService.sendAction(this, HouService.ACTION_TOGGLE_FRONT)
        finish()
        overridePendingTransition(0, 0)
    }
}

/**
 * MacroDroid 入口 2：切换后置摄像头录制
 */
class ToggleBackActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        HouService.sendAction(this, HouService.ACTION_TOGGLE_BACK)
        finish()
        overridePendingTransition(0, 0)
    }
}

/**
 * MacroDroid 入口 3：停止全部录制并保存
 */
class StopAllActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        HouService.sendAction(this, HouService.ACTION_STOP_ALL)
        finish()
        overridePendingTransition(0, 0)
    }
}
