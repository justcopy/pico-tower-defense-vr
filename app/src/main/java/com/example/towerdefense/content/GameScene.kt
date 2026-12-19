package com.example.towerdefense.content

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.example.towerdefense.game.Cell
import com.example.towerdefense.game.EnemyKind
import com.example.towerdefense.game.GameEngine
import com.example.towerdefense.game.LevelTheme
import com.example.towerdefense.game.TileBuff
import com.example.towerdefense.game.TowerKind
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.ModelComponent
import com.pico.spatial.core.ecs.TransformComponent
import com.pico.spatial.core.ecs.event.SceneEvents
import com.pico.spatial.core.ecs.resource.MeshResource
import com.pico.spatial.core.ecs.resource.TextureResource
import com.pico.spatial.core.ecs.resource.UnlitMaterial
import com.pico.spatial.core.math.Color4
import com.pico.spatial.core.math.EulerAngles
import com.pico.spatial.core.math.Quat
import com.pico.spatial.core.math.Vector3
import com.pico.spatial.tracking.hand.HandAim
import com.pico.spatial.tracking.hand.HandPinch
import com.pico.spatial.tracking.hand.HandTrackingProvider
import com.pico.spatial.ui.design.Button
import com.pico.spatial.ui.design.PicoTheme
import com.pico.spatial.ui.design.Text
import com.pico.spatial.ui.foundation.content.SpatialView
import com.pico.spatial.ui.foundation.content.attachmentPanelComponent
import com.pico.spatial.ui.foundation.content.panelSize
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** 沙盘参数（米）：棋盘 16x12，单格 7cm → 1.12m x 0.84m，悬浮倾斜面向用户。 */
private const val CELL = 0.07f
private const val HEIGHT_UNIT = 0.115f
private const val TILT_DEG = 15f
private const val BOARD_Y = 0.95f
private const val BOARD_Z = -0.80f
/** HUD 面板固定摆位（世界坐标，米）：眼高略上、沙盘后方一点。 */
private const val HUD_Y = 1.50f
private const val HUD_Z = -1.32f
/** 模型整体缩放（相对原 5cm 单格基准的 1.4 倍）。 */
private const val S = 1.4f

private fun colorOf(hex: Int): Color4 = Color4(
    ((hex shr 16) and 0xFF) / 255f,
    ((hex shr 8) and 0xFF) / 255f,
    (hex and 0xFF) / 255f,
    1f
)

private fun shadeOf(hex: Int, k: Float): Color4 = Color4(
    (((hex shr 16) and 0xFF) / 255f * k).coerceAtMost(1f),
    (((hex shr 8) and 0xFF) / 255f * k).coerceAtMost(1f),
    ((hex and 0xFF) / 255f * k).coerceAtMost(1f),
    1f
)

private fun matOf(hex: Int): UnlitMaterial = UnlitMaterial.create().apply { setBaseColor(colorOf(hex)) }

private fun tinted(t: Color4, k: Float): Color4 = t.adjustBrightness(k)

private fun grassTint(theme: LevelTheme): Color4 = when (theme) {
    LevelTheme.MEADOW -> Color4(1f, 1f, 1f, 1f)
    LevelTheme.FROST -> Color4(0.72f, 0.86f, 1.0f, 1f)
    LevelTheme.LAVA -> Color4(1.0f, 0.70f, 0.52f, 1f)
    LevelTheme.STORM -> Color4(0.72f, 0.70f, 1.0f, 1f)
}

private fun stoneTint(theme: LevelTheme): Color4 = when (theme) {
    LevelTheme.MEADOW -> Color4(1f, 1f, 1f, 1f)
    LevelTheme.FROST -> Color4(0.80f, 0.88f, 1.0f, 1f)
    LevelTheme.LAVA -> Color4(1.0f, 0.78f, 0.62f, 1f)
    LevelTheme.STORM -> Color4(0.78f, 0.76f, 1.0f, 1f)
}

private fun rockColor(theme: LevelTheme): Int = when (theme) {
    LevelTheme.MEADOW -> 0x6E6455
    LevelTheme.FROST -> 0x7C8B9C
    LevelTheme.LAVA -> 0x5A4038
    LevelTheme.STORM -> 0x565270
}

private fun Entity.at(x: Float, y: Float, z: Float): Entity {
    components.get<TransformComponent>()?.setPosition(Vector3(x, y, z))
    return this
}

private fun Entity.rot(pitch: Float, yaw: Float, roll: Float): Entity {
    components.get<TransformComponent>()?.setEulerAngles(EulerAngles(pitch, yaw, roll))
    return this
}

private fun Entity.scaled(s: Float): Entity {
    components.get<TransformComponent>()?.setScaleVector(Vector3(s, s, s))
    return this
}

private fun box(mat: UnlitMaterial, sx: Float, sy: Float, sz: Float, x: Float, y: Float, z: Float): Entity =
    Entity().apply {
        components.set(ModelComponent(MeshResource.createBox(Vector3(sx, sy, sz)), mat))
        at(x, y, z)
    }

private fun ball(mat: UnlitMaterial, r: Float, x: Float, y: Float, z: Float): Entity =
    Entity().apply {
        components.set(ModelComponent(MeshResource.createSphere(r), mat))
        at(x, y, z)
    }

private class HandState {
    @Volatile var aim: HandAim? = null
    @Volatile var pinch: HandPinch? = null
}

private class Shot(val entity: Entity, val from: Vector3, val to: Vector3, val dur: Float, var t: Float = 0f)

/** 沙盘前缘的立体控制按钮（由手部射线 + 捏合触发）。 */
private class ControlButton(
    val action: String,
    val kind: TowerKind?,
    val center: Vector3,
    val half: Vector3,
    val entity: Entity,
    val mat: UnlitMaterial,
    val baseHex: Int
) {
    @Volatile var enabled: Boolean = true
    @Volatile var lastTint: Int = Int.MIN_VALUE
}

private fun brightColor(hex: Int, k: Float): Color4 = Color4(
    (((hex shr 16) and 0xFF) / 255f * k).coerceIn(0f, 1f),
    (((hex shr 8) and 0xFF) / 255f * k).coerceIn(0f, 1f),
    ((hex and 0xFF) / 255f * k).coerceIn(0f, 1f),
    1f
)

/** 射线与轴对齐包围盒求交，返回最近正向距离，未命中返回 -1。 */
private fun rayBox(o: Vector3, d: Vector3, c: Vector3, h: Vector3): Float {
    var tmin = -1e9f
    var tmax = 1e9f
    val ox = floatArrayOf(o.x, o.y, o.z)
    val dx = floatArrayOf(d.x, d.y, d.z)
    val cx = floatArrayOf(c.x, c.y, c.z)
    val hx = floatArrayOf(h.x, h.y, h.z)
    for (i in 0..2) {
        if (abs(dx[i]) < 1e-7f) {
            if (ox[i] < cx[i] - hx[i] || ox[i] > cx[i] + hx[i]) return -1f
        } else {
            var t1 = (cx[i] - hx[i] - ox[i]) / dx[i]
            var t2 = (cx[i] + hx[i] - ox[i]) / dx[i]
            if (t1 > t2) { val tmp = t1; t1 = t2; t2 = tmp }
            if (t1 > tmin) tmin = t1
            if (t2 < tmax) tmax = t2
            if (tmin > tmax) return -1f
        }
    }
    return if (tmax < 0f) -1f else if (tmin > 0f) tmin else tmax
}

/** 塔顶高度（基准尺寸，用于弹道发射点）。 */
private fun towerTopY(kind: TowerKind): Float = when (kind) {
    TowerKind.ARROW -> 0.135f
    TowerKind.ICE -> 0.078f
    TowerKind.FIRE -> 0.055f
    TowerKind.LIGHTNING -> 0.082f
    TowerKind.BARRICADE -> 0.032f
}

/** 木质箭塔：AI 生成 GLB 模型（失败时木块兜底）。基准尺寸（5cm 单格）。 */
private fun buildTowerEntity(kind: TowerKind): Entity {
    val holder = Entity()
    when (kind) {
        TowerKind.ARROW -> {
            try {
                val offset = Entity()
                offset.addChild(Entity.load("asset://models/tower_arrow.glb"))
                offset.at(0f, 0.926f, 0f)
                holder.addChild(offset)
                holder.scaled(0.075f)
            } catch (ex: Exception) {
                val wood = matOf(0x8A6238)
                holder.addChild(box(wood, 0.026f, 0.05f, 0.026f, 0f, 0.025f, 0f))
                holder.addChild(box(wood, 0.04f, 0.008f, 0.04f, 0f, 0.054f, 0f))
                holder.addChild(box(matOf(0x3B2A1C), 0.012f, 0.05f, 0.012f, 0f, 0.084f, 0f))
            }
        }
        TowerKind.ICE -> {
            val stone = matOf(0x8A8F98)
            val ice = matOf(0x7FD4F0)
            val iceLight = matOf(0xB8ECFF)
            holder.addChild(box(stone, 0.032f, 0.016f, 0.032f, 0f, 0.008f, 0f))
            holder.addChild(box(ice, 0.010f, 0.055f, 0.010f, 0f, 0.042f, 0f))
            holder.addChild(box(ice, 0.008f, 0.038f, 0.008f, 0.012f, 0.035f, 0.003f).rot(0f, 0f, -16f))
            holder.addChild(box(ice, 0.008f, 0.034f, 0.008f, -0.011f, 0.033f, -0.004f).rot(0f, 0f, 14f))
            holder.addChild(ball(iceLight, 0.009f, 0f, 0.072f, 0f))
        }
        TowerKind.FIRE -> {
            val stone = matOf(0x7A756C)
            val wood = matOf(0x6B4A2E)
            holder.addChild(box(stone, 0.032f, 0.018f, 0.032f, 0f, 0.009f, 0f))
            holder.addChild(box(wood, 0.026f, 0.012f, 0.026f, 0f, 0.024f, 0f))
            holder.addChild(ball(matOf(0xFF7A33), 0.013f, 0f, 0.045f, 0f))
            holder.addChild(ball(matOf(0xFFD84D), 0.007f, 0f, 0.055f, 0f))
        }
        TowerKind.LIGHTNING -> {
            val wood = matOf(0x6B4A2E)
            val yellow = matOf(0xFFD84D)
            holder.addChild(box(matOf(0x8A8F98), 0.03f, 0.01f, 0.03f, 0f, 0.005f, 0f))
            holder.addChild(box(wood, 0.012f, 0.062f, 0.012f, 0f, 0.036f, 0f))
            holder.addChild(box(wood, 0.04f, 0.006f, 0.006f, 0f, 0.058f, 0f))
            holder.addChild(ball(yellow, 0.012f, 0f, 0.074f, 0f))
            holder.addChild(ball(yellow, 0.005f, 0.018f, 0.058f, 0f))
            holder.addChild(ball(yellow, 0.005f, -0.018f, 0.058f, 0f))
        }
        TowerKind.BARRICADE -> {
            val wood = matOf(0x8A6A45)
            holder.addChild(box(wood, 0.006f, 0.032f, 0.006f, -0.014f, 0.016f, 0f))
            holder.addChild(box(wood, 0.006f, 0.032f, 0.006f, 0f, 0.016f, 0f))
            holder.addChild(box(wood, 0.006f, 0.032f, 0.006f, 0.014f, 0.016f, 0f))
            holder.addChild(box(matOf(0x6B4A2E), 0.042f, 0.005f, 0.005f, 0f, 0.022f, 0f))
        }
    }
    return holder
}

/** 兽人小队：程序化低多边形模型（绿皮 + 武器 + 盾/狼/巨棒）。基准尺寸。 */
private fun buildOrcEntity(kind: EnemyKind): Entity {
    val holder = Entity()
    val scale = when (kind) {
        EnemyKind.BRUTE -> 1.55f
        EnemyKind.SHIELD -> 1.2f
        EnemyKind.WARG -> 0.95f
        else -> 1f
    }
    val skin = matOf(0x6FBF4A)
    val skinDark = matOf(0x4E9A3E)
    val cloth = matOf(0x5A4632)
    val iron = matOf(0x9AA0A8)
    val eye = matOf(0xFF3B30)

    holder.addChild(box(cloth, 0.006f, 0.010f, 0.006f, -0.005f, 0.005f, 0f))
    holder.addChild(box(cloth, 0.006f, 0.010f, 0.006f, 0.005f, 0.005f, 0f))
    holder.addChild(box(skinDark, 0.019f, 0.018f, 0.013f, 0f, 0.019f, 0f))
    holder.addChild(ball(skin, 0.0095f, 0f, 0.034f, 0f))
    holder.addChild(ball(eye, 0.0022f, -0.0035f, 0.0355f, 0.0075f))
    holder.addChild(ball(eye, 0.0022f, 0.0035f, 0.0355f, 0.0075f))
    when (kind) {
        EnemyKind.BRUTE -> {
            holder.addChild(box(cloth, 0.008f, 0.036f, 0.008f, 0.014f, 0.022f, 0.002f).rot(0f, 0f, -12f))
            holder.addChild(ball(matOf(0x6E5A40), 0.008f, 0.02f, 0.04f, 0.002f))
        }
        EnemyKind.SHIELD -> {
            holder.addChild(box(iron, 0.004f, 0.024f, 0.018f, -0.013f, 0.02f, 0.004f))
            holder.addChild(box(iron, 0.004f, 0.024f, 0.005f, 0.012f, 0.022f, 0f).rot(0f, 0f, -10f))
        }
        EnemyKind.WARG -> {
            holder.addChild(box(matOf(0x7A6A52), 0.026f, 0.010f, 0.010f, 0f, 0.004f, 0f))
            holder.addChild(box(matOf(0x7A6A52), 0.006f, 0.008f, 0.006f, 0.014f, 0.009f, 0.004f))
            holder.addChild(box(iron, 0.0035f, 0.022f, 0.0035f, 0.012f, 0.02f, 0.002f).rot(0f, 0f, -14f))
        }
        else -> {
            holder.addChild(box(iron, 0.0035f, 0.022f, 0.0035f, 0.012f, 0.02f, 0.002f).rot(0f, 0f, -14f))
            holder.addChild(box(iron, 0.009f, 0.007f, 0.003f, 0.0155f, 0.031f, 0.002f))
        }
    }
    holder.scaled(scale)
    return holder
}

/** 弹道实体：箭矢 / 冰弹 / 火球 / 闪电束。基准尺寸。 */
private fun makeShotEntity(kind: TowerKind): Entity = when (kind) {
    TowerKind.ARROW -> Entity().apply {
        components.set(ModelComponent(MeshResource.createBox(Vector3(0.003f, 0.003f, 0.034f)), matOf(0xE8C87A)))
    }
    TowerKind.ICE -> Entity().apply {
        components.set(ModelComponent(MeshResource.createSphere(0.0065f), matOf(0x9FE6FF)))
    }
    TowerKind.FIRE -> Entity().apply {
        components.set(ModelComponent(MeshResource.createSphere(0.0075f), matOf(0xFF9A3D)))
    }
    TowerKind.LIGHTNING -> Entity().apply {
        components.set(ModelComponent(MeshResource.createBox(Vector3(0.0025f, 0.0025f, 0.05f)), matOf(0xFFE36B)))
    }
    TowerKind.BARRICADE -> Entity()
}

/**
 * 出怪入口：兽人营地洞口。局部 +Z 为出怪方向（朝路径前进方向）。
 * 石拱门 + 黑色洞口 + 兽人头骨 + 绿旗 + 两侧火把（火球加入 torches 做闪烁动画）。
 */
private fun buildSpawnGate(torches: MutableList<Entity>): Entity {
    val gate = Entity()
    val dark = matOf(0x140E0A)
    val stone = matOf(0x5A5348)
    val stoneLight = matOf(0x7E7666)
    val wood = matOf(0x5A3D24)
    val green = matOf(0x3F9A3A)
    val bone = matOf(0xEDE3C8)
    val fire = matOf(0xFF9A3D)
    val fireCore = matOf(0xFFE36B)

    // 洞口内腔
    gate.addChild(box(dark, 0.046f, 0.062f, 0.008f, 0f, 0.031f, 0f))
    // 左右石柱
    gate.addChild(box(stone, 0.012f, 0.078f, 0.018f, -0.029f, 0.039f, 0f))
    gate.addChild(box(stone, 0.012f, 0.078f, 0.018f, 0.029f, 0.039f, 0f))
    // 顶梁
    gate.addChild(box(stoneLight, 0.078f, 0.014f, 0.022f, 0f, 0.083f, 0f))
    // 兽人头骨 + 獠牙
    gate.addChild(ball(bone, 0.009f, 0f, 0.098f, 0.004f))
    gate.addChild(box(bone, 0.003f, 0.010f, 0.003f, -0.006f, 0.090f, 0.009f))
    gate.addChild(box(bone, 0.003f, 0.010f, 0.003f, 0.006f, 0.090f, 0.009f))
    // 门楣绿旗
    gate.addChild(box(green, 0.028f, 0.011f, 0.003f, 0f, 0.070f, 0.012f))
    // 两侧火把杆
    gate.addChild(box(wood, 0.004f, 0.050f, 0.004f, -0.043f, 0.025f, 0.010f))
    gate.addChild(box(wood, 0.004f, 0.050f, 0.004f, 0.043f, 0.025f, 0.010f))
    // 火把火焰（记录以做闪烁）
    for (sx in listOf(-1f, 1f)) {
        val f = ball(fire, 0.0085f, sx * 0.043f, 0.060f, 0.010f)
        gate.addChild(f)
        torches.add(f)
        gate.addChild(ball(fireCore, 0.0045f, sx * 0.043f, 0.064f, 0.010f))
    }
    // 门口暗色土垫
    gate.addChild(box(matOf(0x2A1F16), 0.050f, 0.003f, 0.058f, 0f, 0.0015f, 0.022f))
    return gate
}

/** 终点基地：木栅营地大门 + 两座箭楼 + 红旗。局部 +Z 面向敌人来向。 */
private fun buildBaseGate(): Entity {
    val g = Entity()
    val wood = matOf(0x6B4A2E)
    val woodDark = matOf(0x4A3320)
    val roof = matOf(0x8A3B2E)
    val red = matOf(0xD9483B)
    val gold = matOf(0xFFD84D)
    val plank = matOf(0x8A6238)

    // 底座
    g.addChild(box(woodDark, 0.100f, 0.010f, 0.080f, 0f, 0.005f, 0f))
    // 两侧箭楼
    for (sx in listOf(-1f, 1f)) {
        g.addChild(box(wood, 0.020f, 0.075f, 0.020f, sx * 0.038f, 0.0375f, 0f))
        g.addChild(box(roof, 0.028f, 0.014f, 0.028f, sx * 0.038f, 0.082f, 0f))
        g.addChild(ball(gold, 0.005f, sx * 0.038f, 0.094f, 0f))
    }
    // 中间城门
    g.addChild(box(woodDark, 0.048f, 0.045f, 0.010f, 0f, 0.027f, 0f))
    g.addChild(box(wood, 0.056f, 0.010f, 0.014f, 0f, 0.053f, 0f))
    for (i in -1..1) {
        g.addChild(box(plank, 0.003f, 0.040f, 0.012f, i * 0.014f, 0.024f, 0.002f))
    }
    // 红旗
    g.addChild(box(woodDark, 0.003f, 0.045f, 0.003f, 0f, 0.085f, 0f))
    g.addChild(box(red, 0.024f, 0.014f, 0.003f, 0.013f, 0.100f, 0f))
    // 两侧木栅围栏
    for (sx in listOf(-1f, 1f)) {
        for (i in -1..1) {
            g.addChild(box(wood, 0.005f, 0.030f, 0.005f, sx * 0.056f, 0.015f, i * 0.020f))
        }
        g.addChild(box(woodDark, 0.004f, 0.005f, 0.052f, sx * 0.056f, 0.022f, 0f))
    }
    return g
}

/**
 * 桌面战争式立体沙盘塔防：
 * 悬浮倾斜的木质棋盘沙盘（1.12m x 0.84m）+ 高低起伏地形 + 兽人营地出怪入口 +
 * 木箭塔/冰/火/雷元素塔 + 兽人小队 + 4 个关卡 + 手部追踪捏合建塔 + 动画。
 */
@Composable
@Suppress("FunctionName")
fun GameScene() {
    PicoTheme {
        val engine = remember { GameEngine() }
        val hud = remember { mutableStateOf(engine.hudText()) }
        val msg = remember { mutableStateOf(engine.message) }
        val levelName = remember { mutableStateOf(engine.level.name) }
        val wavePreview = remember { mutableStateOf(engine.nextWavePreview()) }
        val phase = remember { mutableStateOf(0) }
        val hasNext = remember { mutableStateOf(engine.hasNextLevel) }
        val towerList = remember { mutableStateOf(engine.level.towers) }
        val selectedKind = remember { mutableStateOf(engine.level.towers.first()) }

        val rootRef = remember { arrayOfNulls<Entity>(1) }
        val hoverRef = remember { arrayOfNulls<Entity>(1) }
        val pointerRef = remember { arrayOfNulls<Entity>(1) }
        val gameEntities = remember { mutableMapOf<Int, Entity>() }
        val animPhase = remember { mutableMapOf<Int, Float>() }
        val prevCooldown = remember { mutableMapOf<Int, Float>() }
        val shots = remember { mutableListOf<Shot>() }
        val orbiters = remember { mutableListOf<Entity>() }
        val torches = remember { mutableListOf<Entity>() }
        val sceneBuilt = remember { mutableStateOf(false) }
        val sceneVer = remember { intArrayOf(-1) }
        val timeHolder = remember { FloatArray(1) }
        val tiltRef = remember { floatArrayOf(TILT_DEG) }
        val controls = remember { mutableListOf<ControlButton>() }
        val hint = remember { mutableStateOf("捏合绿色 ▶ 按钮开始波次；捏合彩色塔按钮选塔；捏合草地格子建塔") }

        val handProvider = remember { HandTrackingProvider() }
        val handData by handProvider.dataFlow.collectAsState(null)
        val handState = remember { HandState() }
        handState.aim = handData?.rightAim ?: handData?.leftAim
        handState.pinch = handData?.rightPinch ?: handData?.leftPinch

        val pinchActive = remember { mutableStateOf(false) }
        val pinchCooldown = remember { mutableStateOf(0f) }
        val hoverMaterial = remember { UnlitMaterial.create().apply { setBaseColor(colorOf(0x7EE0A1)) } }

        DisposableEffect(handProvider) {
            handProvider.start()
            onDispose { handProvider.stop() }
        }

        // HUD 2D 面板作为组件挂到 3D 实体上（不走 SpatialView.attachments，避免撑出空白 2D 窗口）
        val hudPanel = attachmentPanelComponent(size = panelSize(720.dp, 250.dp)) {
            Column(modifier = Modifier.padding(14.dp)) {
                Text(text = "桌面战争 · 立体沙盘塔防 — ${levelName.value}", color = Color(0xFFFFE2A8))
                Text(text = hud.value, color = Color(0xFFFFF3D6))
                Text(text = msg.value, color = Color(0xFFB8E986))
                Text(text = "下一波：${wavePreview.value}", color = Color(0xFFFFC46B))
                Text(
                    text = "可用塔：${towerList.value.joinToString(" / ") { it.label }}    当前：${selectedKind.value.label}（${selectedKind.value.desc}）",
                    color = Color(0xFF9FE1FF)
                )
                Text(text = hint.value, color = Color(0xFFFFD27A))
                Row {
                    towerList.value.forEach { kind ->
                        Button(onClick = { selectedKind.value = kind }) { Text("${kind.label} ${kind.cost}") }
                    }
                }
                Row {
                    if (phase.value == 0) {
                        Button(onClick = { engine.startWave() }) { Text("开始波次") }
                        Button(onClick = { engine.useSkill() }) { Text("箭雨") }
                    }
                    if (phase.value == 1) {
                        if (hasNext.value) {
                            Button(onClick = { engine.advanceLevel() }) { Text("进入下一关") }
                        }
                        Button(onClick = { engine.restartLevel() }) { Text("重玩本关") }
                    }
                    if (phase.value == 2) {
                        Button(onClick = { engine.restartLevel() }) { Text("重新挑战") }
                    }
                }
            }
        }

        SpatialView(
            initial = { content, _ ->
                if (!sceneBuilt.value) {
                    // 构建当前关卡的全部 3D 实体（切关 / 重开时也会重新调用）
                    val buildScene = fun() {
                        val root = Entity()
                        rootRef[0] = root
                        val level = engine.level
                        val tiltRad = (tiltRef[0] * PI / 180.0).toFloat()
                        val q0 = Quat(Vector3(1f, 0f, 0f), tiltRad)
                        root.components.get<TransformComponent>()?.apply {
                            setPosition(Vector3(0f, BOARD_Y, BOARD_Z))
                            setQuaternion(q0)
                        }
                        content.addEntity(root)

                        val W = GameEngine.COLS * CELL
                        val D = GameEngine.ROWS * CELL

                        // 1. 木框底座 + 边条 + 铜钉
                        val border = CELL * 1.5f
                        root.addChild(box(matOf(0x3B2A1C), W + border, 0.048f, D + border, 0f, -0.028f, 0f))
                        val woodMid = matOf(0x8A6238)
                        val rimOff = border / 2f
                        root.addChild(box(woodMid, W + border, 0.017f, 0.020f, 0f, 0f, -(D / 2f + rimOff)))
                        root.addChild(box(woodMid, W + border, 0.017f, 0.020f, 0f, 0f, (D / 2f + rimOff)))
                        root.addChild(box(woodMid, 0.020f, 0.017f, D + border, -(W / 2f + rimOff), 0f, 0f))
                        root.addChild(box(woodMid, 0.020f, 0.017f, D + border, (W / 2f + rimOff), 0f, 0f))
                        val brass = matOf(0xFFD84D)
                        for (sx in listOf(-1f, 1f)) {
                            for (sz in listOf(-1f, 1f)) {
                                root.addChild(ball(brass, 0.010f, sx * (W / 2f + rimOff), 0.008f, sz * (D / 2f + rimOff)))
                            }
                        }

                        // 2. 格子：草地 / 石板路贴图 + 主题色调 + 高度地形
                        val grassTex = try { TextureResource.load("textures/grass.png") } catch (e: Exception) { null }
                        val stoneTex = try { TextureResource.load("textures/stone.png") } catch (e: Exception) { null }
                        val gTint = grassTint(level.theme)
                        val sTint = stoneTint(level.theme)
                        val grassMats = Array(3) { k ->
                            val f = when (k) { 0 -> 0.78f; 1 -> 0.90f; else -> 1.0f }
                            UnlitMaterial.create().apply {
                                if (grassTex != null) {
                                    setBaseColorTexture(grassTex)
                                    setBaseColor(tinted(gTint, f))
                                } else setBaseColor(shadeOf(0x5F9E3F, f))
                            }
                        }
                        val stoneMats = Array(3) { k ->
                            val f = when (k) { 0 -> 0.78f; 1 -> 0.90f; else -> 1.0f }
                            UnlitMaterial.create().apply {
                                if (stoneTex != null) {
                                    setBaseColorTexture(stoneTex)
                                    setBaseColor(tinted(sTint, f))
                                } else setBaseColor(shadeOf(0xB8A98A, f))
                            }
                        }
                        val rockBase = rockColor(level.theme)
                        val rockMats = Array(3) { k ->
                            matOf(shadeHex(rockBase, when (k) { 0 -> 0.72f; 1 -> 0.86f; else -> 1.0f }))
                        }

                        val pathCells = engine.path.toSet()
                        for (gy in 0 until GameEngine.ROWS) {
                            for (gx in 0 until GameEngine.COLS) {
                                val c = Cell(gx, gy)
                                val cx = engine.cellCenterX(c, CELL)
                                val cz = engine.cellCenterZ(c, CELL)
                                val hNorm = engine.elevationOf(c)
                                val h = hNorm * HEIGHT_UNIT
                                if (engine.isWall(c)) {
                                    // 岩石山体障碍
                                    val k = if (hNorm < 0.80f) 1 else 2
                                    root.addChild(box(rockMats[k], CELL * 0.99f, h + 0.012f, CELL * 0.99f, cx, h / 2f - 0.006f, cz))
                                    root.addChild(box(rockMats[2], CELL * 0.56f, CELL * 0.20f, CELL * 0.52f, cx, h + CELL * 0.07f, cz))
                                    root.addChild(box(rockMats[1], CELL * 0.30f, CELL * 0.16f, CELL * 0.30f, cx + CELL * 0.20f, h + CELL * 0.04f, cz - CELL * 0.18f))
                                } else {
                                    val isPath = pathCells.contains(c)
                                    val k = when { hNorm < 0.45f -> 0; hNorm < 0.72f -> 1; else -> 2 }
                                    val mat = if (isPath) stoneMats[k] else grassMats[k]
                                    // 顶面位于 y = h，向下延伸到 y = -0.012 接住底座
                                    root.addChild(box(mat, CELL * 0.97f, h + 0.012f, CELL * 0.97f, cx, h / 2f - 0.006f, cz))
                                }
                            }
                        }
                        // 增益地块：金色符文薄板
                        for (gy in 0 until GameEngine.ROWS) {
                            for (gx in 0 until GameEngine.COLS) {
                                val c = Cell(gx, gy)
                                val buff = engine.buffAt(c)
                                if (buff != TileBuff.NONE) {
                                    val h = engine.elevationOf(c) * HEIGHT_UNIT
                                    root.addChild(box(matOf(buff.colorHex), CELL * 0.52f, 0.004f, CELL * 0.52f,
                                        engine.cellCenterX(c, CELL), h + 0.004f, engine.cellCenterZ(c, CELL)))
                                    root.addChild(box(matOf(0xFFF2C0), CELL * 0.20f, 0.005f, CELL * 0.20f,
                                        engine.cellCenterX(c, CELL), h + 0.005f, engine.cellCenterZ(c, CELL)))
                                }
                            }
                        }

                        // 3. 出怪入口：兽人营地洞口（立在起点格后沿，朝向路径前进方向）
                        val startC = level.start
                        val nextC = engine.path.getOrNull(1) ?: startC
                        val sdx = (nextC.x - startC.x).toFloat()
                        val sdz = (nextC.y - startC.y).toFloat()
                        val sLen = sqrt(sdx * sdx + sdz * sdz).coerceAtLeast(0.001f)
                        val spawnYaw = Math.toDegrees(atan2((sdx / sLen).toDouble(), (sdz / sLen).toDouble())).toFloat()
                        val gate = buildSpawnGate(torches)
                        val startH = engine.elevationOf(startC) * HEIGHT_UNIT
                        gate.at(
                            engine.cellCenterX(startC, CELL) - sdx / sLen * CELL * 0.32f,
                            startH,
                            engine.cellCenterZ(startC, CELL) - sdz / sLen * CELL * 0.32f
                        ).rot(0f, spawnYaw, 0f).scaled(S)
                        root.addChild(gate)

                        // 4. 终点基地：木栅营地大门 + 箭楼 + 红旗（朝向来路）
                        val endC = level.end
                        val prevC = engine.path.getOrNull(engine.path.size - 2) ?: endC
                        val edx = (prevC.x - endC.x).toFloat()
                        val edz = (prevC.y - endC.y).toFloat()
                        val eLen = sqrt(edx * edx + edz * edz).coerceAtLeast(0.001f)
                        val baseYaw = Math.toDegrees(atan2((edx / eLen).toDouble(), (edz / eLen).toDouble())).toFloat()
                        val baseGate = buildBaseGate()
                        val endH = engine.elevationOf(endC) * HEIGHT_UNIT
                        baseGate.at(
                            engine.cellCenterX(endC, CELL) - edx / eLen * CELL * 0.30f,
                            endH,
                            engine.cellCenterZ(endC, CELL) - edz / eLen * CELL * 0.30f
                        ).rot(0f, baseYaw, 0f).scaled(S)
                        root.addChild(baseGate)

                        // 5. 悬浮金色微粒环（绕沙盘上方缓慢旋转）
                        val orbMat = matOf(0xFFE9A0)
                        for (i in 0 until 8) {
                            val e = ball(orbMat, 0.004f * S, 0f, 0.20f, 0f)
                            orbiters.add(e)
                            root.addChild(e)
                        }

                        // 6. 悬停高亮 + 指尖光点
                        val hover = Entity()
                        hover.components.set(
                            ModelComponent(MeshResource.createBox(Vector3(CELL * 0.92f, 0.005f, CELL * 0.92f)), hoverMaterial)
                        )
                        hover.enabled = false
                        root.addChild(hover)
                        hoverRef[0] = hover

                        val pointer = Entity()
                        pointer.components.set(ModelComponent(MeshResource.createSphere(0.009f * S), matOf(0xFFD84D)))
                        pointer.enabled = false
                        root.addChild(pointer)
                        pointerRef[0] = pointer

                        // 6.5 前缘立体控制条：开始/箭雨/选塔按钮（手部射线 + 捏合触发）
                        controls.clear()
                        val rimZ = GameEngine.ROWS * CELL / 2f + border / 2f
                        root.addChild(box(matOf(0x2B1E14), 1.20f, 0.010f, 0.094f, 0f, 0.014f, rimZ))
                        val btnY = 0.034f
                        fun addButton(action: String, kind: TowerKind?, x: Float, hx: Float, hex: Int) {
                            val mat = UnlitMaterial.create().apply { setBaseColor(brightColor(hex, 0.85f)) }
                            val e = Entity()
                            e.components.set(ModelComponent(MeshResource.createBox(Vector3(hx * 2f, 0.028f, 0.074f)), mat))
                            e.at(x, btnY, rimZ)
                            root.addChild(e)
                            when (action) {
                                "start" -> {
                                    val white = matOf(0xFFFFFF)
                                    e.addChild(box(white, 0.008f, 0.030f, 0.006f, -0.008f, 0.016f, 0f))
                                    val t1 = box(white, 0.006f, 0.024f, 0.006f, 0.002f, 0.021f, 0f)
                                    t1.components.get<TransformComponent>()?.setEulerAngles(EulerAngles(0f, 0f, -55f))
                                    e.addChild(t1)
                                    val t2 = box(white, 0.006f, 0.024f, 0.006f, 0.002f, 0.011f, 0f)
                                    t2.components.get<TransformComponent>()?.setEulerAngles(EulerAngles(0f, 0f, 55f))
                                    e.addChild(t2)
                                }
                                "skill" -> {
                                    val gold = matOf(0xFFE066)
                                    e.addChild(ball(gold, 0.006f, -0.012f, 0.024f, 0.010f))
                                    e.addChild(ball(gold, 0.006f, 0f, 0.032f, 0.010f))
                                    e.addChild(ball(gold, 0.006f, 0.012f, 0.024f, 0.010f))
                                }
                                "tower" -> {
                                    kind?.let {
                                        val icon = buildTowerEntity(it)
                                        icon.scaled(0.42f).at(0f, 0.014f, 0f)
                                        e.addChild(icon)
                                    }
                                }
                                "tiltUp", "tiltDown" -> {
                                    val white = matOf(0xFFFFFF)
                                    val up = action == "tiltUp"
                                    val yy = if (up) 0.006f else 0.022f
                                    val a = box(white, 0.026f, 0.006f, 0.006f, -0.008f, yy, 0f)
                                    a.components.get<TransformComponent>()?.setEulerAngles(EulerAngles(0f, 0f, if (up) -35f else 35f))
                                    e.addChild(a)
                                    val b = box(white, 0.026f, 0.006f, 0.006f, 0.008f, yy, 0f)
                                    b.components.get<TransformComponent>()?.setEulerAngles(EulerAngles(0f, 0f, if (up) 35f else -35f))
                                    e.addChild(b)
                                }
                            }
                            controls.add(ControlButton(action, kind, Vector3(x, btnY, rimZ), Vector3(hx, 0.022f, 0.042f), e, mat, hex))
                        }
                        engine.level.towers.forEachIndexed { i, kind ->
                            addButton("tower", kind, -0.52f + i * 0.118f, 0.050f, kind.colorHex)
                        }
                        addButton("start", null, 0.135f, 0.085f, 0x3FBF5F)
                        addButton("skill", null, 0.300f, 0.060f, 0x3F8FE0)
                        addButton("tiltDown", null, 0.425f, 0.045f, 0x8A7F6A)
                        addButton("tiltUp", null, 0.525f, 0.045f, 0x8A7F6A)
                    }

                    buildScene()
                    sceneVer[0] = engine.sceneVersion
                    sceneBuilt.value = true

                    // HUD 2D 面板：固定摆在正前方略高处，面板正面朝用户（+Z）
                    val hudEntity = Entity()
                    hudEntity.components.get<TransformComponent>()?.apply {
                        setPosition(Vector3(0f, HUD_Y, HUD_Z))
                        setQuaternion(Quat.identity())
                    }
                    hudEntity.components.set(hudPanel)
                    content.addEntity(hudEntity)

                    // 7. 每帧逻辑
                    content.subscribe(SceneEvents.Update::class.java) { event ->
                        val dt = event.deltaTime

                        // 切关 / 重开：销毁旧场景并重建
                        if (engine.sceneVersion != sceneVer[0]) {
                            gameEntities.clear()
                            shots.clear()
                            orbiters.clear()
                            torches.clear()
                            animPhase.clear()
                            prevCooldown.clear()
                            hoverRef[0] = null
                            pointerRef[0] = null
                            rootRef[0]?.let { runCatching { it.destroy(true) } }
                            buildScene()
                            sceneVer[0] = engine.sceneVersion
                            selectedKind.value = engine.level.towers.first()
                            levelName.value = engine.level.name
                            towerList.value = engine.level.towers
                        }
                        val root = rootRef[0]
                        if (root == null) return@subscribe

                        engine.update(dt, CELL)
                        timeHolder[0] += dt
                        val time = timeHolder[0]

                        // 沙盘倾角（可由前缘 ▲▼ 按钮调节）
                        root.components.get<TransformComponent>()?.setQuaternion(
                            Quat(Vector3(1f, 0f, 0f), (tiltRef[0] * PI / 180.0).toFloat())
                        )

                        // 手部射线 → 沙盘局部坐标 → 先测前缘控制按钮，再与格子顶面求交
                        val aim = handState.aim
                        val pinch = handState.pinch
                        var targetCell: Cell? = null
                        var hitPoint: Vector3? = null
                        var hitButton: ControlButton? = null
                        var pointerPos: Vector3? = null
                        if (aim != null && aim.isReady) {
                            val lo = root.convertPositionFrom(aim.aimPose.position, null)
                            val lr = root.convertRotationFrom(aim.aimPose.rotation, null)
                            val ld = lr.rotateVector(Vector3.BACK)
                            var bestT = Float.MAX_VALUE
                            for (b in controls) {
                                if (!b.enabled) continue
                                val t = rayBox(lo, ld, Vector3(b.center.x, 0.036f, b.center.z), Vector3(b.half.x, 0.026f, b.half.z))
                                if (t > 0f && t < bestT) {
                                    bestT = t
                                    hitButton = b
                                }
                            }
                            if (hitButton != null) {
                                pointerPos = Vector3(lo.x + ld.x * bestT, lo.y + ld.y * bestT + 0.018f, lo.z + ld.z * bestT)
                            } else if (ld.y < -0.0001f) {
                                var planeH = 0f
                                var iter = 0
                                while (iter++ < 4) {
                                    val t = (planeH - lo.y) / ld.y
                                    if (t <= 0f) { targetCell = null; hitPoint = null; break }
                                    val hx = lo.x + ld.x * t
                                    val hz = lo.z + ld.z * t
                                    val gx = ((hx + GameEngine.COLS * CELL / 2f) / CELL).toInt()
                                    val gy = ((hz + GameEngine.ROWS * CELL / 2f) / CELL).toInt()
                                    if (gx !in 0 until GameEngine.COLS || gy !in 0 until GameEngine.ROWS) {
                                        targetCell = null
                                        hitPoint = null
                                        break
                                    }
                                    val g = Cell(gx, gy)
                                    val nh = engine.elevationOf(g) * HEIGHT_UNIT
                                    targetCell = g
                                    hitPoint = Vector3(hx, nh, hz)
                                    if (abs(nh - planeH) < 0.0008f) break
                                    planeH = nh
                                }
                                if (hitPoint != null) {
                                    pointerPos = Vector3(hitPoint.x, hitPoint.y + 0.020f, hitPoint.z)
                                }
                            }
                        }

                        val hover = hoverRef[0]
                        val pointer = pointerRef[0]
                        if (pointer != null && pointerPos != null) {
                            pointer.enabled = true
                            pointer.components.get<TransformComponent>()?.setPosition(pointerPos)
                        } else {
                            pointer?.enabled = false
                        }
                        if (hitButton == null && hitPoint != null && targetCell != null && hover != null) {
                            hover.enabled = true
                            hover.components.get<TransformComponent>()?.setPosition(
                                Vector3(engine.cellCenterX(targetCell, CELL), hitPoint.y + 0.008f,
                                    engine.cellCenterZ(targetCell, CELL)))
                            val canPlace = engine.canBuild(targetCell) &&
                                engine.resources >= selectedKind.value.cost &&
                                selectedKind.value in engine.level.towers
                            hoverMaterial.setBaseColor(colorOf(if (canPlace) 0x7EE0A1 else 0xFF6B6B))
                        } else {
                            hover?.enabled = false
                        }

                        // 按钮状态与配色（准备/进行=绿开始+蓝箭雨+彩色选塔；通关=金下一关+橙重玩；失败=红重来）
                        val victoryNow = engine.victory
                        val overNow = engine.gameOver
                        for (b in controls) {
                            b.enabled = when (b.action) {
                                "start", "tiltUp", "tiltDown" -> true
                                else -> !victoryNow && !overNow
                            }
                            val selected = b.action == "tower" && b.kind == selectedKind.value && !victoryNow && !overNow
                            val hl = b === hitButton
                            val k = when {
                                !b.enabled -> 0.30f
                                hl -> 1.50f
                                selected -> 1.25f
                                else -> 0.85f
                            }
                            val tintHex = when {
                                b.action == "start" && victoryNow -> 0xFFC83D
                                b.action == "start" && overNow -> 0xE04B3F
                                b.action == "skill" && victoryNow -> 0xE07A3F
                                else -> b.baseHex
                            }
                            val tintKey = tintHex * 100 + (k * 100f).toInt()
                            if (b.lastTint != tintKey) {
                                b.lastTint = tintKey
                                b.mat.setBaseColor(brightColor(tintHex, k))
                            }
                            val y = if (hl) 0.043f else if (selected) 0.039f else 0.034f
                            b.entity.components.get<TransformComponent>()?.setPosition(Vector3(b.center.x, y, b.center.z))
                        }

                        // 捏合边沿触发：优先按钮，其次建塔
                        pinchCooldown.value = (pinchCooldown.value - dt).coerceAtLeast(0f)
                        val pinching = pinch != null && pinch.isReady && pinch.pinchValue > 0.7f
                        if (pinching && !pinchActive.value && pinchCooldown.value <= 0f) {
                            val btn = hitButton
                            if (btn != null) {
                                when (btn.action) {
                                    "start" -> when {
                                        engine.victory -> if (engine.hasNextLevel) engine.advanceLevel() else engine.restartLevel()
                                        engine.gameOver -> engine.restartLevel()
                                        else -> engine.startWave()
                                    }
                                    "skill" -> when {
                                        engine.victory -> engine.restartLevel()
                                        engine.gameOver -> {}
                                        else -> engine.useSkill()
                                    }
                                    "tower" -> btn.kind?.let { k ->
                                        if (!engine.victory && !engine.gameOver && k in engine.level.towers) {
                                            selectedKind.value = k
                                        }
                                    }
                                    "tiltUp" -> tiltRef[0] = (tiltRef[0] + 8f).coerceAtMost(50f)
                                    "tiltDown" -> tiltRef[0] = (tiltRef[0] - 8f).coerceAtLeast(0f)
                                }
                                pinchCooldown.value = 0.45f
                            } else if (targetCell != null) {
                                engine.build(targetCell, selectedKind.value)
                                pinchCooldown.value = 0.35f
                            }
                        }
                        pinchActive.value = pinching

                        // 塔：位置/旋转/脉冲动画 + 开火弹道
                        for (t in engine.towers) {
                            val e = gameEntities.getOrPut(t.id) {
                                val outer = Entity()
                                outer.scaled(S)
                                outer.addChild(buildTowerEntity(t.kind))
                                root.addChild(outer)
                                outer
                            }
                            val h = engine.elevationOf(t.cell) * HEIGHT_UNIT
                            val cx = engine.cellCenterX(t.cell, CELL)
                            val cz = engine.cellCenterZ(t.cell, CELL)
                            val phaseT = (animPhase[t.id] ?: 0f) + dt
                            animPhase[t.id] = phaseT
                            val prev = prevCooldown[t.id] ?: 0f
                            val justFired = t.cooldown > prev + 0.01f
                            prevCooldown[t.id] = t.cooldown
                            val pulse = if (justFired) 1.13f else 1f
                            val spin = when (t.kind) {
                                TowerKind.ARROW, TowerKind.BARRICADE -> 0f
                                else -> (phaseT * 45f) % 360f
                            }
                            val sc = S * pulse
                            e.components.get<TransformComponent>()?.apply {
                                setPosition(Vector3(cx, h, cz))
                                setEulerAngles(EulerAngles(0f, spin, 0f))
                                setScaleVector(Vector3(sc, sc, sc))
                            }
                            if (justFired && t.kind.range > 0f) {
                                val rangeWorld = t.kind.range * CELL * (if (t.buff == TileBuff.RANGE) 1.3f else 1f)
                                val target = engine.enemies.filter {
                                    val dx = it.x - cx
                                    val dz = it.z - cz
                                    dx * dx + dz * dz <= rangeWorld * rangeWorld
                                }.maxByOrNull { it.pathIndex }
                                if (target != null) {
                                    val pc = engine.path.getOrNull(
                                        target.pathIndex.coerceIn(0, (engine.path.size - 1).coerceAtLeast(0))
                                    ) ?: engine.level.end
                                    val th = engine.elevationOf(pc) * HEIGHT_UNIT
                                    val from = Vector3(cx, h + towerTopY(t.kind) * S, cz)
                                    val to = Vector3(target.x, th + 0.042f, target.z)
                                    val dist = sqrt(
                                        (to.x - from.x) * (to.x - from.x) +
                                            (to.z - from.z) * (to.z - from.z) +
                                            (to.y - from.y) * (to.y - from.y)
                                    )
                                    val dur = (dist / 0.75f).coerceIn(0.10f, 0.30f)
                                    val shot = makeShotEntity(t.kind)
                                    shot.at(from.x, from.y, from.z)
                                    shot.scaled(S)
                                    root.addChild(shot)
                                    shots.add(Shot(shot, from, to, dur))
                                }
                            }
                        }

                        // 弹道飞行
                        val sit = shots.iterator()
                        while (sit.hasNext()) {
                            val s = sit.next()
                            s.t += dt
                            val k = (s.t / s.dur).coerceIn(0f, 1f)
                            val x = s.from.x + (s.to.x - s.from.x) * k
                            val z = s.from.z + (s.to.z - s.from.z) * k
                            val y = s.from.y + (s.to.y - s.from.y) * k + sin(k * PI.toFloat()) * 0.050f
                            s.entity.components.get<TransformComponent>()?.setPosition(Vector3(x, y, z))
                            if (k >= 1f) {
                                s.entity.destroy()
                                sit.remove()
                            }
                        }

                        // 兽人：沿路径地形高度行走 + 跳动动画 + 朝向
                        for (en in engine.enemies) {
                            val e = gameEntities.getOrPut(en.id) {
                                val outer = Entity()
                                outer.scaled(S)
                                outer.addChild(buildOrcEntity(en.kind))
                                root.addChild(outer)
                                outer
                            }
                            val phaseE = (animPhase[en.id] ?: 0f) + dt
                            animPhase[en.id] = phaseE
                            val pIdx = en.pathIndex.coerceIn(0, (engine.path.size - 1).coerceAtLeast(0))
                            val cell = engine.path.getOrNull(pIdx) ?: engine.level.end
                            val h = engine.elevationOf(cell) * HEIGHT_UNIT
                            val bob = abs(sin(phaseE * 7f)) * 0.005f
                            val next = engine.path.getOrNull(pIdx + 1) ?: cell
                            val yaw = Math.toDegrees(
                                atan2((next.x - cell.x).toDouble(), (next.y - cell.y).toDouble())
                            ).toFloat()
                            e.components.get<TransformComponent>()?.apply {
                                setPosition(Vector3(en.x, h + bob, en.z))
                                setEulerAngles(EulerAngles(0f, yaw, 0f))
                            }
                        }

                        // 清理已死亡的塔/敌人实体
                        val alive = (engine.towers.map { it.id } + engine.enemies.map { it.id }).toSet()
                        val dead = gameEntities.keys.filter { it !in alive }
                        dead.forEach { id ->
                            gameEntities.remove(id)?.destroy(true)
                            animPhase.remove(id)
                            prevCooldown.remove(id)
                        }

                        // 悬浮微粒环
                        val W = GameEngine.COLS * CELL
                        val D = GameEngine.ROWS * CELL
                        for (i in orbiters.indices) {
                            val ang = time * 0.55f + i * (2f * PI.toFloat() / orbiters.size)
                            val ox = cos(ang) * W * 0.58f
                            val oz = sin(ang) * D * 0.58f
                            val oy = 0.22f + sin(time * 1.4f + i * 1.3f) * 0.02f
                            orbiters[i].components.get<TransformComponent>()?.setPosition(Vector3(ox, oy, oz))
                        }

                        // 入口火把闪烁
                        for (i in torches.indices) {
                            val sc = 1f + 0.28f * sin(time * 9f + i * 1.7f)
                            torches[i].components.get<TransformComponent>()?.setScaleVector(Vector3(sc, sc * 1.15f, sc))
                        }

                        // 同步 HUD 状态
                        val text = engine.hudText()
                        if (hud.value != text) hud.value = text
                        if (msg.value != engine.message) msg.value = engine.message
                        val lvName = engine.level.name
                        if (levelName.value != lvName) {
                            levelName.value = lvName
                            towerList.value = engine.level.towers
                        }
                        val wp = engine.nextWavePreview()
                        if (wavePreview.value != wp) wavePreview.value = wp
                        val ph = if (engine.victory) 1 else if (engine.gameOver) 2 else 0
                        if (phase.value != ph) phase.value = ph
                        val hintText = when {
                            engine.victory && engine.hasNextLevel -> "通关！捏合金色按钮进入下一关；捏合橙色按钮重玩本关"
                            engine.victory -> "全部通关！捏合金色按钮重玩本关"
                            engine.gameOver -> "基地失守！捏合红色按钮重新挑战"
                            engine.running -> "波次进行中：捏合草地/符文格建塔；捏合蓝色按钮放箭雨"
                            else -> "捏合绿色 ▶ 开始波次；彩色塔按钮选塔；捏合草地建塔；▲▼ 调沙盘倾角"
                        }
                        if (hint.value != hintText) hint.value = hintText
                        if (hasNext.value != engine.hasNextLevel) hasNext.value = engine.hasNextLevel
                        if (selectedKind.value !in engine.level.towers) {
                            selectedKind.value = engine.level.towers.first()
                        }
                    }
                }
            }
        )
    }
}

private fun shadeHex(hex: Int, k: Float): Int {
    val r = (((hex shr 16) and 0xFF) * k).toInt().coerceIn(0, 255)
    val g = (((hex shr 8) and 0xFF) * k).toInt().coerceIn(0, 255)
    val b = ((hex and 0xFF) * k).toInt().coerceIn(0, 255)
    return (r shl 16) or (g shl 8) or b
}
