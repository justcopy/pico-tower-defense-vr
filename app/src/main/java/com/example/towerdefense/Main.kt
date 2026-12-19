package com.example.towerdefense

import com.example.towerdefense.content.GameScene
import com.pico.spatial.ui.foundation.dsl.DefaultStage
import com.pico.spatial.ui.foundation.dsl.SpatialAppScope

fun mainApp(scope: SpatialAppScope) =
    with(scope) {
        // 默认 Stage：应用启动即进入 Full Space 沉浸空间（手部追踪只在 Full Space 可用）
        DefaultStage {
            GameScene()
        }
    }
