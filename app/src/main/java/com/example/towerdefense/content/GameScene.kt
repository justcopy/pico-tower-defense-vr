package com.example.towerdefense.content

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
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

/**
 * 3D 塔防沙盘场景。使用 PICO Spatial SDK 的 ECS 实体渲染棋盘、塔与敌人，
 * SceneEvents.Update 驱动游戏循环，空间 UI 按钮控制塔种/波次/技能。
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
        val cellSize = 0.16f

        Column(modifier = Modifier.background(Color.Transparent).padding(16.dp)) {
            Text(text = "桌面战线 · PICO 塔防", color = Color.White)
            Text(text = hud.value, color = Color(0xFFFFD166))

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
                    // 起点 / 终点标记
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
                    content.addEntity(root)
                    cellBuilt.value = true
                }

                content.subscribe(SceneEvents.Update::class.java) { event ->
                    engine.update(event.deltaTime, cellSize)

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
