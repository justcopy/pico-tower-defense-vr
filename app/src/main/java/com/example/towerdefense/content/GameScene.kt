package com.example.towerdefense.content

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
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
import com.example.towerdefense.game.GameEngine
import com.example.towerdefense.game.TowerKind
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.ModelComponent
import com.pico.spatial.core.ecs.TransformComponent
import com.pico.spatial.core.ecs.event.SceneEvents
import com.pico.spatial.core.ecs.resource.MeshResource
import com.pico.spatial.core.ecs.resource.UnlitMaterial
import com.pico.spatial.core.math.Color4
import com.pico.spatial.core.math.Vector3
import com.pico.spatial.tracking.hand.HandTrackingProvider
import com.pico.spatial.ui.design.Button
import com.pico.spatial.ui.design.PicoTheme
import com.pico.spatial.ui.design.Text
import com.pico.spatial.ui.foundation.content.SpatialView

private fun colorOf(hex: Int): Color4 = Color4(
    ((hex shr 16) and 0xFF) / 255f,
    ((hex shr 8) and 0xFF) / 255f,
    (hex and 0xFF) / 255f,
    1f
)

/** 在 Composable 与每帧 update 回调之间传递最新的手部数据。 */
private class HandState {
    @Volatile
    var aim: com.pico.spatial.tracking.hand.HandAim? = null
    @Volatile
    var pinch: com.pico.spatial.tracking.hand.HandPinch? = null
}

/**
 * 3D 塔防沙盘场景。
 * 交互：手部追踪 —— 手掌射线指向沙盘格子，捏合(pinch)放置当前选中的塔。
 * 同时保留空间 UI 按钮用于切换塔种 / 开波次 / 空袭。
 */
@Composable
@Suppress("FunctionName")
fun GameScene() {
    PicoTheme {
        val engine = remember { GameEngine() }
        val hud = remember { mutableStateOf(engine.hudText()) }
        val selectedKind = remember { mutableStateOf(TowerKind.GUN) }
        val root = remember { Entity() }
        val gameEntities = remember { mutableMapOf<Int, Entity>() }
        val cellBuilt = remember { mutableStateOf(false) }
        val pointerEntity = remember { Entity() }
        val hoverEntity = remember { Entity() }
        val cellSize = 0.16f

        // 手部追踪
        val handProvider = remember { HandTrackingProvider() }
        val handData by handProvider.dataFlow.collectAsState(null)
        val handState = remember { HandState() }
        // 每次重组把最新手数据写入 holder，供每帧 update 回调读取
        handState.aim = handData?.rightAim ?: handData?.leftAim
        handState.pinch = handData?.rightPinch ?: handData?.leftPinch
        // 捏合状态与冷却（防止一次捏合连续建塔）
        val pinchActive = remember { mutableStateOf(false) }
        val pinchCooldown = remember { mutableStateOf(0f) }
        // 悬停高亮材质（持有引用以便改色）
        val hoverMaterial = remember { UnlitMaterial.create().apply { setBaseColor(colorOf(0x7EE0A1)) } }

        DisposableEffect(handProvider) {
            handProvider.start()
            onDispose { handProvider.stop() }
        }

        Column(modifier = Modifier.background(Color.Transparent).padding(16.dp)) {
            Text(text = "桌面战线 · PICO 塔防", color = Color.White)
            Text(text = hud.value, color = Color(0xFFFFD166))
            Text(text = "手势：指向沙盘格子，捏合放塔", color = Color(0xFF9FE1FF))

            SpatialView(modifier = Modifier.weight(1f).background(Color.Transparent)) { content, _ ->
                if (!cellBuilt.value) {
                    val tileMesh = MeshResource.createBox(Vector3(cellSize * 0.92f, 0.006f, cellSize * 0.92f))
                    for (gy in 0 until GameEngine.ROWS) {
                        for (gx in 0 until GameEngine.COLS) {
                            val isPath = engine.path.any { it.x == gx && it.y == gy }
                            val shade = if (isPath) 0x2C4258 else if (((gx + gy) and 1) == 0) 0x1E2D3E else 0x223245
                            val mat = UnlitMaterial.create().apply { setBaseColor(colorOf(shade)) }
                            val tile = Entity().apply {
                                components.set(ModelComponent(tileMesh, mat))
                                components.get<TransformComponent>()?.setPosition(
                                    Vector3(
                                        engine.cellCenterX(Cell(gx, gy), cellSize),
                                        0f,
                                        engine.cellCenterZ(Cell(gx, gy), cellSize)
                                    )
                                )
                            }
                            root.addChild(tile)
                        }
                    }
                    val markMesh = MeshResource.createBox(Vector3(cellSize * 0.8f, 0.012f, cellSize * 0.8f))
                    val startMark = Entity().apply {
                        components.set(ModelComponent(markMesh, UnlitMaterial.create().apply { setBaseColor(colorOf(0x4ADE80)) }))
                        components.get<TransformComponent>()?.setPosition(
                            Vector3(engine.cellCenterX(GameEngine.START, cellSize), 0.01f,
                                engine.cellCenterZ(GameEngine.START, cellSize))
                        )
                    }
                    val endMark = Entity().apply {
                        components.set(ModelComponent(markMesh, UnlitMaterial.create().apply { setBaseColor(colorOf(0xFF6B6B)) }))
                        components.get<TransformComponent>()?.setPosition(
                            Vector3(engine.cellCenterX(GameEngine.END, cellSize), 0.01f,
                                engine.cellCenterZ(GameEngine.END, cellSize))
                        )
                    }
                    root.addChild(startMark); root.addChild(endMark)

                    // 悬停高亮块（默认隐藏）
                    val hoverMesh = MeshResource.createBox(Vector3(cellSize * 0.94f, 0.01f, cellSize * 0.94f))
                    hoverEntity.apply {
                        components.set(ModelComponent(hoverMesh, hoverMaterial))
                        components.get<TransformComponent>()?.setPosition(Vector3(0f, 0.02f, 0f))
                        enabled = false
                    }
                    root.addChild(hoverEntity)

                    // 手部射线指针（小球 + 细长射线）
                    val dotMesh = MeshResource.createSphere(0.012f)
                    pointerEntity.apply {
                        components.set(ModelComponent(dotMesh, UnlitMaterial.create().apply { setBaseColor(colorOf(0xFFD166)) }))
                        enabled = false
                    }
                    root.addChild(pointerEntity)

                    content.addEntity(root)
                    cellBuilt.value = true
                }

                content.subscribe(SceneEvents.Update::class.java) { event ->
                    val dt = event.deltaTime
                    engine.update(dt, cellSize)

                    // ---- 手部射线 → 沙盘格子 ----
                    // 读 handState（remember 稳定对象），每次重组已写入最新手数据
                    val aim = handState.aim
                    val pinch = handState.pinch
                    var targetCell: Cell? = null
                    if (aim != null && aim.isReady) {
                        val origin = aim.aimPose.position
                        val direction = aim.aimPose.rotation.rotateVector(Vector3.FORWARD)
                        // 与 y=0 平面求交： t = -origin.y / direction.y
                        if (direction.y < -0.0001f) {
                            val t = -origin.y / direction.y
                            if (t > 0f) {
                                val hitX = origin.x + direction.x * t
                                val hitZ = origin.z + direction.z * t
                                val gx = ((hitX + GameEngine.COLS * cellSize / 2f) / cellSize).toInt()
                                val gy = ((hitZ + GameEngine.ROWS * cellSize / 2f) / cellSize).toInt()
                                if (gx in 0 until GameEngine.COLS && gy in 0 until GameEngine.ROWS) {
                                    targetCell = Cell(gx, gy)
                                }
                                pointerEntity.enabled = true
                                pointerEntity.components.get<TransformComponent>()?.setPosition(
                                    Vector3(hitX, 0.03f, hitZ)
                                )
                            } else pointerEntity.enabled = false
                        } else pointerEntity.enabled = false
                    } else pointerEntity.enabled = false

                    if (targetCell != null) {
                        hoverEntity.enabled = true
                        hoverEntity.components.get<TransformComponent>()?.setPosition(
                            Vector3(engine.cellCenterX(targetCell, cellSize), 0.02f,
                                engine.cellCenterZ(targetCell, cellSize))
                        )
                        val canPlace = engine.canBuild(targetCell) && engine.resources >= selectedKind.value.cost
                        hoverMaterial.setBaseColor(colorOf(if (canPlace) 0x7EE0A1 else 0xFF6B6B))
                    } else hoverEntity.enabled = false

                    // ---- 捏合建塔（边沿触发 + 冷却）----
                    pinchCooldown.value = (pinchCooldown.value - dt).coerceAtLeast(0f)
                    val pinching = pinch != null && pinch.isReady && pinch.pinchValue > 0.7f
                    if (pinching && !pinchActive.value) {
                        if (pinchCooldown.value <= 0f && targetCell != null) {
                            engine.build(targetCell, selectedKind.value)
                            pinchCooldown.value = 0.35f
                        }
                    }
                    pinchActive.value = pinching

                    // ---- 同步塔与敌人实体 ----
                    for (t in engine.towers) {
                        val e = gameEntities.getOrPut(t.id) {
                            val mesh = MeshResource.createBox(Vector3(cellSize * 0.6f, 0.1f, cellSize * 0.6f))
                            val mat = UnlitMaterial.create().apply { setBaseColor(colorOf(t.kind.colorHex)) }
                            Entity().apply {
                                components.set(ModelComponent(mesh, mat))
                                root.addChild(this)
                            }
                        }
                        e.components.get<TransformComponent>()?.setPosition(
                            Vector3(engine.cellCenterX(t.cell, cellSize), 0.06f, engine.cellCenterZ(t.cell, cellSize))
                        )
                    }
                    for (en in engine.enemies) {
                        val e = gameEntities.getOrPut(en.id) {
                            val radius = if (en.kind.boss) 0.055f else 0.04f
                            val mesh = MeshResource.createSphere(radius)
                            val mat = UnlitMaterial.create().apply { setBaseColor(colorOf(en.kind.colorHex)) }
                            Entity().apply {
                                components.set(ModelComponent(mesh, mat))
                                root.addChild(this)
                            }
                        }
                        e.components.get<TransformComponent>()?.setPosition(Vector3(en.x, 0.06f, en.z))
                    }
                    val alive = (engine.towers.map { it.id } + engine.enemies.map { it.id }).toSet()
                    val dead = gameEntities.keys.filter { it !in alive }
                    dead.forEach { id -> gameEntities.remove(id)?.destroy() }

                    hud.value = engine.hudText() + "  [${engine.message}]"
                }
            }

            Text(text = "选择塔：${selectedKind.value.name} (${selectedKind.value.cost})", color = Color.White)
            TowerKind.BUILDABLE.forEach { kind ->
                Button(onClick = { selectedKind.value = kind }) { Text(text = "${kind.name} ${kind.cost}") }
            }
            Button(onClick = { engine.startWave() }) { Text("开始波次") }
            Button(onClick = { engine.useSkill() }) { Text("空袭") }
        }
    }
}
