package com.example.towerdefense.content

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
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
import com.pico.spatial.tracking.hmd.HMDPose
import com.pico.spatial.tracking.hmd.HMDTrackingData
import com.pico.spatial.tracking.hmd.HMDTrackingProvider
import com.pico.spatial.ui.design.Button
import com.pico.spatial.ui.design.PicoTheme
import com.pico.spatial.ui.design.Text
import com.pico.spatial.ui.foundation.content.AttachmentPanelStyle
import com.pico.spatial.ui.foundation.content.SpatialView
import com.pico.spatial.ui.platform.Material
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** 沙盘参数（米）：棋盘 16x12，单格 5cm → 0.8m x 0.6m，悬浮倾斜面向用户。 */
private const val CELL = 0.05f
private const val HEIGHT_UNIT = 0.085f
private const val TILT_DEG = 46f
private const val BOARD_Y = 0.05f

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

private class HmdState {
    @Volatile var pose: HMDPose? = null
}

private class Shot(val entity: Entity, val from: Vector3, val to: Vector3, val dur: Float, var t: Float = 0f)

/** 塔顶高度（用于弹道发射点）。 */
private fun towerTopY(kind: TowerKind): Float = when (kind) {
    TowerKind.ARROW -> 0.135f
    TowerKind.ICE -> 0.078f
    TowerKind.FIRE -> 0.055f
    TowerKind.LIGHTNING -> 0.082f
    TowerKind.BARRICADE -> 0.032f
}

/** 木质箭塔：AI 生成 GLB 模型（失败时木块兜底）。 */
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

/** 兽人小队：程序化低多边形模型（绿皮 + 武器 + 盾/狼/巨棒）。 */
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

/** 弹道实体：箭矢 / 冰弹 / 火球 / 闪电束。 */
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
 * 桌面战争式立体沙盘塔防：
 * 悬浮倾斜的木质棋盘沙盘 + 高低起伏地形 + 木箭塔/冰/火/雷元素塔 + 兽人小队 +
 * 手部追踪捏合建塔 + 弹道/行走/粒子动画。
 */
@Composable
@Suppress("FunctionName")
fun GameScene() {
    PicoTheme {
        val engine = remember { GameEngine() }
        val hud = remember { mutableStateOf(engine.hudText()) }
        val msg = remember { mutableStateOf(engine.message) }
        val selectedKind = remember { mutableStateOf(TowerKind.ARROW) }
        val root = remember { Entity() }
        val gameEntities = remember { mutableMapOf<Int, Entity>() }
        val animPhase = remember { mutableMapOf<Int, Float>() }
        val prevCooldown = remember { mutableMapOf<Int, Float>() }
        val shots = remember { mutableListOf<Shot>() }
        val orbiters = remember { mutableListOf<Entity>() }
        val sceneBuilt = remember { mutableStateOf(false) }
        val timeHolder = remember { FloatArray(1) }
        val aligned = remember { BooleanArray(1) }

        val handProvider = remember { HandTrackingProvider() }
        val handData by handProvider.dataFlow.collectAsState(null)
        val handState = remember { HandState() }
        handState.aim = handData?.rightAim ?: handData?.leftAim
        handState.pinch = handData?.rightPinch ?: handData?.leftPinch

        val hmdProvider = remember { HMDTrackingProvider() }
        val hmdData by hmdProvider.dataFlow.collectAsState(
            initial = HMDTrackingData(HMDPose(Vector3.ZERO, Quat.identity()), 0L)
        )
        val hmdState = remember { HmdState() }
        // 头显初始占位数据位于原点，真实位姿（眼高 ~1.6m）到达后才用于朝向对齐
        hmdState.pose = if (hmdData.hmdPose.position.length() > 0.01f) hmdData.hmdPose else null

        val pinchActive = remember { mutableStateOf(false) }
        val pinchCooldown = remember { mutableStateOf(0f) }
        val hoverMaterial = remember { UnlitMaterial.create().apply { setBaseColor(colorOf(0x7EE0A1)) } }
        val pointerEntity = remember { Entity() }
        val hoverEntity = remember { Entity() }

        DisposableEffect(handProvider, hmdProvider) {
            handProvider.start()
            hmdProvider.start()
            onDispose {
                handProvider.stop()
                hmdProvider.stop()
            }
        }

        SpatialView(
            attachments = {
                AttachmentPanel(
                    id = "hud",
                    style = AttachmentPanelStyle(backgroundMaterial = Material.Regular, cornerRadius = 14.dp)
                ) {
                    Column(modifier = Modifier.padding(14.dp).width(600.dp)) {
                        Text(text = "桌面战争 · 立体沙盘塔防", color = Color(0xFFFFE2A8))
                        Text(text = hud.value, color = Color(0xFFFFF3D6))
                        Text(text = msg.value, color = Color(0xFFB8E986))
                        Text(text = "当前选择：${selectedKind.value.label}（${selectedKind.value.desc}）", color = Color(0xFF9FE1FF))
                        Row {
                            Button(onClick = { selectedKind.value = TowerKind.ARROW }) { Text("箭塔 50") }
                            Button(onClick = { selectedKind.value = TowerKind.ICE }) { Text("冰塔 100") }
                            Button(onClick = { selectedKind.value = TowerKind.FIRE }) { Text("火塔 140") }
                        }
                        Row {
                            Button(onClick = { selectedKind.value = TowerKind.LIGHTNING }) { Text("雷塔 180") }
                            Button(onClick = { selectedKind.value = TowerKind.BARRICADE }) { Text("木栅 30") }
                            Button(onClick = { engine.startWave() }) { Text("开始波次") }
                            Button(onClick = { engine.useSkill() }) { Text("箭雨") }
                        }
                    }
                }
            },
            initial = { content, attachments ->
                if (!sceneBuilt.value) {
                    val tiltRad = (TILT_DEG * PI / 180.0).toFloat()

                    // 1. 沙盘根实体：悬浮 + 倾斜 46° 面向用户（局部 +Z 指向用户）
                    root.components.get<TransformComponent>()?.apply {
                        setPosition(Vector3(0f, BOARD_Y, 0f))
                        setQuaternion(Quat(Vector3(1f, 0f, 0f), tiltRad))
                    }
                    content.addEntity(root)

                    val W = GameEngine.COLS * CELL
                    val D = GameEngine.ROWS * CELL

                    // 2. 木框底座 + 边条 + 铜钉
                    root.addChild(box(matOf(0x3B2A1C), W + 0.10f, 0.034f, D + 0.10f, 0f, -0.020f, 0f))
                    val woodMid = matOf(0x8A6238)
                    root.addChild(box(woodMid, W + 0.10f, 0.012f, 0.014f, 0f, 0f, -(D / 2f + 0.043f)))
                    root.addChild(box(woodMid, W + 0.10f, 0.012f, 0.014f, 0f, 0f, (D / 2f + 0.043f)))
                    root.addChild(box(woodMid, 0.014f, 0.012f, D + 0.10f, -(W / 2f + 0.043f), 0f, 0f))
                    root.addChild(box(woodMid, 0.014f, 0.012f, D + 0.10f, (W / 2f + 0.043f), 0f, 0f))
                    val brass = matOf(0xFFD84D)
                    for (sx in listOf(-1f, 1f)) {
                        for (sz in listOf(-1f, 1f)) {
                            root.addChild(ball(brass, 0.007f, sx * (W / 2f + 0.043f), 0.006f, sz * (D / 2f + 0.043f)))
                        }
                    }

                    // 3. 格子：草地 / 石板路贴图 + 高度地形（立体台阶）
                    val grassTex = try { TextureResource.load("textures/grass.png") } catch (e: Exception) { null }
                    val stoneTex = try { TextureResource.load("textures/stone.png") } catch (e: Exception) { null }
                    val grassMats = Array(3) { k ->
                        val tint = when (k) { 0 -> 0.78f; 1 -> 0.90f; else -> 1.0f }
                        UnlitMaterial.create().apply {
                            if (grassTex != null) {
                                setBaseColorTexture(grassTex)
                                setBaseColor(shadeOf(0xFFFFFF, tint))
                            } else setBaseColor(shadeOf(0x5F9E3F, tint))
                        }
                    }
                    val stoneMats = Array(3) { k ->
                        val tint = when (k) { 0 -> 0.78f; 1 -> 0.90f; else -> 1.0f }
                        UnlitMaterial.create().apply {
                            if (stoneTex != null) {
                                setBaseColorTexture(stoneTex)
                                setBaseColor(shadeOf(0xFFFFFF, tint))
                            } else setBaseColor(shadeOf(0xB8A98A, tint))
                        }
                    }
                    val pathCells = engine.path.toSet()
                    for (gy in 0 until GameEngine.ROWS) {
                        for (gx in 0 until GameEngine.COLS) {
                            val c = Cell(gx, gy)
                            val isPath = pathCells.contains(c)
                            val hNorm = engine.elevationOf(c)
                            val h = hNorm * HEIGHT_UNIT
                            val k = when { hNorm < 0.45f -> 0; hNorm < 0.72f -> 1; else -> 2 }
                            val mat = if (isPath) stoneMats[k] else grassMats[k]
                            val cx = engine.cellCenterX(c, CELL)
                            val cz = engine.cellCenterZ(c, CELL)
                            // 顶面位于 y = h，向下延伸到 y = -0.008 接住底座
                            root.addChild(box(mat, CELL * 0.97f, h + 0.008f, CELL * 0.97f, cx, h / 2f - 0.004f, cz))
                        }
                    }
                    // 增益地块：金色符文薄板
                    for (gy in 0 until GameEngine.ROWS) {
                        for (gx in 0 until GameEngine.COLS) {
                            val c = Cell(gx, gy)
                            val buff = engine.buffAt(c)
                            if (buff != TileBuff.NONE) {
                                val h = engine.elevationOf(c) * HEIGHT_UNIT
                                root.addChild(box(matOf(buff.colorHex), CELL * 0.52f, 0.003f, CELL * 0.52f,
                                    engine.cellCenterX(c, CELL), h + 0.003f, engine.cellCenterZ(c, CELL)))
                            }
                        }
                    }

                    // 4. 起点绿旗 / 终点木栅营门 + 红旗
                    val startH = engine.elevationOf(GameEngine.START) * HEIGHT_UNIT
                    val startFlag = Entity()
                    startFlag.addChild(box(matOf(0x5A4632), 0.004f, 0.06f, 0.004f, 0f, 0.03f, 0f))
                    startFlag.addChild(box(matOf(0x6FBF4A), 0.022f, 0.014f, 0.003f, 0.011f, 0.05f, 0f))
                    startFlag.at(engine.cellCenterX(GameEngine.START, CELL), startH, engine.cellCenterZ(GameEngine.START, CELL))
                    root.addChild(startFlag)

                    val endH = engine.elevationOf(GameEngine.END) * HEIGHT_UNIT
                    val endGate = Entity()
                    val gateWood = matOf(0x6B4A2E)
                    endGate.addChild(box(gateWood, 0.007f, 0.05f, 0.007f, -0.018f, 0.025f, 0f))
                    endGate.addChild(box(gateWood, 0.007f, 0.05f, 0.007f, 0.018f, 0.025f, 0f))
                    endGate.addChild(box(gateWood, 0.05f, 0.007f, 0.007f, 0f, 0.05f, 0f))
                    endGate.addChild(box(matOf(0xFF6B4A), 0.02f, 0.012f, 0.003f, 0f, 0.062f, 0f))
                    endGate.at(engine.cellCenterX(GameEngine.END, CELL), endH, engine.cellCenterZ(GameEngine.END, CELL))
                    root.addChild(endGate)

                    // 5. 悬浮金色微粒环（绕沙盘上方缓慢旋转）
                    val orbMat = matOf(0xFFE9A0)
                    for (i in 0 until 6) {
                        val e = ball(orbMat, 0.004f, 0f, 0.17f, 0f)
                        orbiters.add(e)
                        root.addChild(e)
                    }

                    // 6. 悬停高亮 + 指尖光点
                    hoverEntity.components.set(
                        ModelComponent(MeshResource.createBox(Vector3(CELL * 0.92f, 0.004f, CELL * 0.92f)), hoverMaterial)
                    )
                    hoverEntity.enabled = false
                    root.addChild(hoverEntity)

                    pointerEntity.components.set(ModelComponent(MeshResource.createSphere(0.006f), matOf(0xFFD84D)))
                    pointerEntity.enabled = false
                    root.addChild(pointerEntity)

                    // 7. HUD 附件面板：挂在沙盘下方
                    val hudEntity = attachments.entity("hud")
                    if (hudEntity != null) {
                        hudEntity.components.get<TransformComponent>()?.setPosition(Vector3(0f, -0.40f, 0.14f))
                        content.addEntity(hudEntity)
                    }

                    sceneBuilt.value = true

                    // 8. 每帧逻辑
                    content.subscribe(SceneEvents.Update::class.java) { event ->
                        val dt = event.deltaTime
                        engine.update(dt, CELL)
                        timeHolder[0] += dt
                        val time = timeHolder[0]

                        // HMD 朝向对齐：让沙盘 +Z 面朝用户（仅首次有效数据时对齐一次）
                        if (!aligned[0]) {
                            val pose = hmdState.pose
                            if (pose != null) {
                                val f = pose.rotation.rotateVector(Vector3.FORWARD)
                                val len = sqrt(f.x * f.x + f.z * f.z)
                                if (len > 0.01f) {
                                    val yaw = atan2(-f.x / len, -f.z / len)
                                    val q = Quat(Vector3(0f, 1f, 0f), yaw) * Quat(Vector3(1f, 0f, 0f), tiltRad)
                                    root.components.get<TransformComponent>()?.setQuaternion(q)
                                    aligned[0] = true
                                }
                            }
                        }

                        // 手部射线 → 沙盘局部坐标 → 与格子顶面求交
                        val aim = handState.aim
                        val pinch = handState.pinch
                        var targetCell: Cell? = null
                        var hitPoint: Vector3? = null
                        if (aim != null && aim.isReady) {
                            val lo = root.convertPositionFrom(aim.aimPose.position, null)
                            val lr = root.convertRotationFrom(aim.aimPose.rotation, null)
                            val ld = lr.rotateVector(Vector3.FORWARD)
                            if (ld.y < -0.0001f) {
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
                            }
                        }

                        if (hitPoint != null && targetCell != null) {
                            pointerEntity.enabled = true
                            pointerEntity.components.get<TransformComponent>()?.setPosition(
                                Vector3(hitPoint.x, hitPoint.y + 0.014f, hitPoint.z))
                            hoverEntity.enabled = true
                            hoverEntity.components.get<TransformComponent>()?.setPosition(
                                Vector3(engine.cellCenterX(targetCell, CELL), hitPoint.y + 0.006f,
                                    engine.cellCenterZ(targetCell, CELL)))
                            val canPlace = engine.canBuild(targetCell) && engine.resources >= selectedKind.value.cost
                            hoverMaterial.setBaseColor(colorOf(if (canPlace) 0x7EE0A1 else 0xFF6B6B))
                        } else {
                            pointerEntity.enabled = false
                            hoverEntity.enabled = false
                        }

                        // 捏合边沿触发建塔
                        pinchCooldown.value = (pinchCooldown.value - dt).coerceAtLeast(0f)
                        val pinching = pinch != null && pinch.isReady && pinch.pinchValue > 0.7f
                        if (pinching && !pinchActive.value && pinchCooldown.value <= 0f && targetCell != null) {
                            engine.build(targetCell, selectedKind.value)
                            pinchCooldown.value = 0.35f
                        }
                        pinchActive.value = pinching

                        // 塔：位置/旋转/脉冲动画 + 开火弹道
                        for (t in engine.towers) {
                            val e = gameEntities.getOrPut(t.id) {
                                val holder = buildTowerEntity(t.kind)
                                root.addChild(holder)
                                holder
                            }
                            val h = engine.elevationOf(t.cell) * HEIGHT_UNIT
                            val cx = engine.cellCenterX(t.cell, CELL)
                            val cz = engine.cellCenterZ(t.cell, CELL)
                            val phase = (animPhase[t.id] ?: 0f) + dt
                            animPhase[t.id] = phase
                            val prev = prevCooldown[t.id] ?: 0f
                            val justFired = t.cooldown > prev + 0.01f
                            prevCooldown[t.id] = t.cooldown
                            val pulse = if (justFired) 1.13f else 1f
                            val spin = when (t.kind) {
                                TowerKind.ARROW, TowerKind.BARRICADE -> 0f
                                else -> (phase * 45f) % 360f
                            }
                            e.components.get<TransformComponent>()?.apply {
                                setPosition(Vector3(cx, h, cz))
                                setEulerAngles(EulerAngles(0f, spin, 0f))
                                setScaleVector(Vector3(pulse, pulse, pulse))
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
                                    ) ?: GameEngine.END
                                    val th = engine.elevationOf(pc) * HEIGHT_UNIT
                                    val from = Vector3(cx, h + towerTopY(t.kind), cz)
                                    val to = Vector3(target.x, th + 0.03f, target.z)
                                    val dist = sqrt(
                                        (to.x - from.x) * (to.x - from.x) +
                                            (to.z - from.z) * (to.z - from.z) +
                                            (to.y - from.y) * (to.y - from.y)
                                    )
                                    val dur = (dist / 0.55f).coerceIn(0.10f, 0.30f)
                                    val shot = makeShotEntity(t.kind)
                                    shot.at(from.x, from.y, from.z)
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
                            val y = s.from.y + (s.to.y - s.from.y) * k + sin(k * PI.toFloat()) * 0.035f
                            s.entity.components.get<TransformComponent>()?.setPosition(Vector3(x, y, z))
                            if (k >= 1f) {
                                s.entity.destroy()
                                sit.remove()
                            }
                        }

                        // 兽人：沿路径地形高度行走 + 跳动动画 + 朝向
                        for (en in engine.enemies) {
                            val e = gameEntities.getOrPut(en.id) {
                                val holder = buildOrcEntity(en.kind)
                                root.addChild(holder)
                                holder
                            }
                            val phase = (animPhase[en.id] ?: 0f) + dt
                            animPhase[en.id] = phase
                            val pIdx = en.pathIndex.coerceIn(0, (engine.path.size - 1).coerceAtLeast(0))
                            val cell = engine.path.getOrNull(pIdx) ?: GameEngine.END
                            val h = engine.elevationOf(cell) * HEIGHT_UNIT
                            val bob = abs(sin(phase * 7f)) * 0.0035f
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
                            gameEntities.remove(id)?.destroy()
                            animPhase.remove(id)
                            prevCooldown.remove(id)
                        }

                        // 悬浮微粒环
                        for (i in orbiters.indices) {
                            val ang = time * 0.55f + i * (2f * PI.toFloat() / orbiters.size)
                            val ox = cos(ang) * 0.44f
                            val oz = sin(ang) * 0.33f
                            val oy = 0.17f + sin(time * 1.4f + i * 1.3f) * 0.015f
                            orbiters[i].components.get<TransformComponent>()?.setPosition(Vector3(ox, oy, oz))
                        }

                        val text = engine.hudText()
                        if (hud.value != text) hud.value = text
                        if (msg.value != engine.message) msg.value = engine.message
                    }
                }
            }
        )
    }
}
