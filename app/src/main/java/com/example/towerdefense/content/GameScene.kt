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
import com.pico.spatial.core.ecs.resource.TextureResource
import com.pico.spatial.core.ecs.resource.UnlitMaterial
import com.pico.spatial.core.math.Color4
import com.pico.spatial.core.math.EulerAngles
import com.pico.spatial.core.math.Vector3
import com.pico.spatial.tracking.hand.HandTrackingProvider
import com.pico.spatial.ui.design.Button
import com.pico.spatial.ui.design.PicoTheme
import com.pico.spatial.ui.design.Text
import com.pico.spatial.ui.foundation.content.SpatialView
import kotlin.math.sin

private fun colorOf(hex: Int): Color4 = Color4(
    ((hex shr 16) and 0xFF) / 255f,
    ((hex shr 8) and 0xFF) / 255f,
    (hex and 0xFF) / 255f,
    1f
)

private class HandState {
    @Volatile var aim: com.pico.spatial.tracking.hand.HandAim? = null
    @Volatile var pinch: com.pico.spatial.tracking.hand.HandPinch? = null
}

/** AI 生成的模型 URI */
private fun towerModelUri(kind: TowerKind): String = when (kind) {
    TowerKind.GUN -> "asset://models/tower_gun.glb"
    TowerKind.CANNON -> "asset://models/tower_cannon.glb"
    TowerKind.HEAVY -> "asset://models/tower_heavy.glb"
    TowerKind.LASER -> "asset://models/tower_laser.glb"
    TowerKind.BARRIER -> ""
}

/**
 * 3D 塔防沙盘：AI 模型 + 贴图 + 动画 + 手部追踪交互。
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
        val animPhase = remember { mutableMapOf<Int, Float>() }
        val cellBuilt = remember { mutableStateOf(false) }
        val cellSize = 0.16f

        val handProvider = remember { HandTrackingProvider() }
        val handData by handProvider.dataFlow.collectAsState(null)
        val handState = remember { HandState() }
        handState.aim = handData?.rightAim ?: handData?.leftAim
        handState.pinch = handData?.rightPinch ?: handData?.leftPinch
        val pinchActive = remember { mutableStateOf(false) }
        val pinchCooldown = remember { mutableStateOf(0f) }
        val hoverMaterial = remember { UnlitMaterial.create().apply { setBaseColor(colorOf(0x7EE0A1)) } }
        val pointerEntity = remember { Entity() }
        val hoverEntity = remember { Entity() }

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
                    // AI 生成的科技地面贴图
                    val floorTexture = try { TextureResource.load("textures/grid-floor.png") } catch (e: Exception) { null }
                    val tileMesh = MeshResource.createBox(Vector3(cellSize * 0.92f, 0.006f, cellSize * 0.92f))
                    for (gy in 0 until GameEngine.ROWS) {
                        for (gx in 0 until GameEngine.COLS) {
                            val isPath = engine.path.any { it.x == gx && it.y == gy }
                            val mat = UnlitMaterial.create().apply {
                                if (floorTexture != null && !isPath) {
                                    setBaseColorTexture(floorTexture)
                                    setBaseColor(colorOf(0x99AABB))
                                } else {
                                    setBaseColor(colorOf(if (isPath) 0x3A5A78 else if (((gx + gy) and 1) == 0) 0x24384C else 0x2A4055))
                                }
                            }
                            val tile = Entity().apply {
                                components.set(ModelComponent(tileMesh, mat))
                                components.get<TransformComponent>()?.setPosition(
                                    Vector3(engine.cellCenterX(Cell(gx, gy), cellSize), 0f,
                                        engine.cellCenterZ(Cell(gx, gy), cellSize))
                                )
                            }
                            root.addChild(tile)
                        }
                    }
                    val markMesh = MeshResource.createBox(Vector3(cellSize * 0.8f, 0.012f, cellSize * 0.8f))
                    val startMark = Entity().apply {
                        components.set(ModelComponent(markMesh, UnlitMaterial.create().apply { setBaseColor(colorOf(0x4ADE80)) }))
                        components.get<TransformComponent>()?.setPosition(
                            Vector3(engine.cellCenterX(GameEngine.START, cellSize), 0.01f, engine.cellCenterZ(GameEngine.START, cellSize)))
                    }
                    val endMark = Entity().apply {
                        components.set(ModelComponent(markMesh, UnlitMaterial.create().apply { setBaseColor(colorOf(0xFF6B6B)) }))
                        components.get<TransformComponent>()?.setPosition(
                            Vector3(engine.cellCenterX(GameEngine.END, cellSize), 0.01f, engine.cellCenterZ(GameEngine.END, cellSize)))
                    }
                    root.addChild(startMark); root.addChild(endMark)

                    val hoverMesh = MeshResource.createBox(Vector3(cellSize * 0.94f, 0.01f, cellSize * 0.94f))
                    hoverEntity.apply {
                        components.set(ModelComponent(hoverMesh, hoverMaterial))
                        components.get<TransformComponent>()?.setPosition(Vector3(0f, 0.02f, 0f))
                        enabled = false
                    }
                    root.addChild(hoverEntity)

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

                    // 手部射线 → 格子
                    val aim = handState.aim
                    val pinch = handState.pinch
                    var targetCell: Cell? = null
                    if (aim != null && aim.isReady) {
                        val origin = aim.aimPose.position
                        val direction = aim.aimPose.rotation.rotateVector(Vector3.FORWARD)
                        if (direction.y < -0.0001f) {
                            val t = -origin.y / direction.y
                            if (t > 0f) {
                                val hitX = origin.x + direction.x * t
                                val hitZ = origin.z + direction.z * t
                                val gx = ((hitX + GameEngine.COLS * cellSize / 2f) / cellSize).toInt()
                                val gy = ((hitZ + GameEngine.ROWS * cellSize / 2f) / cellSize).toInt()
                                if (gx in 0 until GameEngine.COLS && gy in 0 until GameEngine.ROWS) targetCell = Cell(gx, gy)
                                pointerEntity.enabled = true
                                pointerEntity.components.get<TransformComponent>()?.setPosition(Vector3(hitX, 0.03f, hitZ))
                            } else pointerEntity.enabled = false
                        } else pointerEntity.enabled = false
                    } else pointerEntity.enabled = false

                    if (targetCell != null) {
                        hoverEntity.enabled = true
                        hoverEntity.components.get<TransformComponent>()?.setPosition(
                            Vector3(engine.cellCenterX(targetCell, cellSize), 0.02f, engine.cellCenterZ(targetCell, cellSize)))
                        val canPlace = engine.canBuild(targetCell) && engine.resources >= selectedKind.value.cost
                        hoverMaterial.setBaseColor(colorOf(if (canPlace) 0x7EE0A1 else 0xFF6B6B))
                    } else hoverEntity.enabled = false

                    pinchCooldown.value = (pinchCooldown.value - dt).coerceAtLeast(0f)
                    val pinching = pinch != null && pinch.isReady && pinch.pinchValue > 0.7f
                    if (pinching && !pinchActive.value && pinchCooldown.value <= 0f && targetCell != null) {
                        engine.build(targetCell, selectedKind.value)
                        pinchCooldown.value = 0.35f
                    }
                    pinchActive.value = pinching

                    // 塔：AI 模型 + 旋转扫描 + 开火脉冲动画
                    for (t in engine.towers) {
                        val e = gameEntities.getOrPut(t.id) {
                            val entity = Entity()
                            val uri = towerModelUri(t.kind)
                            if (uri.isNotEmpty()) {
                                try {
                                    entity.addChild(Entity.load(uri))
                                } catch (ex: Exception) {
                                    entity.components.set(ModelComponent(
                                        MeshResource.createBox(Vector3(cellSize * 0.6f, 0.1f, cellSize * 0.6f)),
                                        UnlitMaterial.create().apply { setBaseColor(colorOf(t.kind.colorHex)) }))
                                }
                            } else {
                                entity.components.set(ModelComponent(
                                    MeshResource.createBox(Vector3(cellSize * 0.7f, 0.06f, cellSize * 0.7f)),
                                    UnlitMaterial.create().apply { setBaseColor(colorOf(0x7A8B9C)) }))
                            }
                            root.addChild(entity)
                            entity
                        }
                        val phase = (animPhase[t.id] ?: 0f) + dt
                        animPhase[t.id] = phase
                        e.components.get<TransformComponent>()?.apply {
                            setPosition(Vector3(engine.cellCenterX(t.cell, cellSize), 0.02f, engine.cellCenterZ(t.cell, cellSize)))
                            // 炮塔持续旋转扫描；开火瞬间放大脉冲
                            setEulerAngles(EulerAngles(0f, (phase * 50f) % 360f, 0f))
                            val pulse = if (t.cooldown > t.kind.cooldown * 0.7f) 1.15f else 1f
                            setScaleVector(Vector3(pulse, pulse, pulse))
                        }
                    }

                    // 敌人：AI 坦克模型 + 上下浮动动画
                    for (en in engine.enemies) {
                        val e = gameEntities.getOrPut(en.id) {
                            val entity = Entity()
                            try {
                                entity.addChild(Entity.load("asset://models/enemy_tank.glb"))
                                entity.components.get<TransformComponent>()?.setScaleVector(Vector3(0.3f, 0.3f, 0.3f))
                            } catch (ex: Exception) {
                                entity.components.set(ModelComponent(
                                    MeshResource.createSphere(0.04f),
                                    UnlitMaterial.create().apply { setBaseColor(colorOf(en.kind.colorHex)) }))
                            }
                            root.addChild(entity)
                            entity
                        }
                        val phase = (animPhase[en.id] ?: 0f) + dt
                        animPhase[en.id] = phase
                        val bob = sin(phase * 6f) * 0.005f
                        e.components.get<TransformComponent>()?.setPosition(Vector3(en.x, 0.03f + bob, en.z))
                    }

                    val alive = (engine.towers.map { it.id } + engine.enemies.map { it.id }).toSet()
                    val dead = gameEntities.keys.filter { it !in alive }
                    dead.forEach { id -> gameEntities.remove(id)?.destroy(); animPhase.remove(id) }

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
