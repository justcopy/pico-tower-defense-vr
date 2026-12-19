package com.example.towerdefense.game

import kotlin.math.abs

/** 塔类型：参照《桌面战争:兵团乱斗》的武器体系。 */
enum class TowerKind(val cost: Int, val range: Float, val damage: Float, val cooldown: Float,
                     val strongVs: Armor?, val weakVs: Armor?, val colorHex: Int) {
    BARRIER(5, 0f, 0f, 0f, null, null, 0x7A8B9C),
    GUN(60, 4.5f, 6f, 0.35f, Armor.INFANTRY, Armor.ARMOR, 0x7EE0A1),
    CANNON(150, 4f, 16f, 1.1f, null, null, 0xFFD166),
    HEAVY(260, 3.5f, 40f, 0.7f, Armor.ARMOR, Armor.INFANTRY, 0xFF8FA3),
    LASER(500, 6f, 26f, 0.12f, null, null, 0xA78BFA);

    companion object {
        val BUILDABLE = listOf(BARRIER, GUN, CANNON, HEAVY, LASER)
    }
}

enum class Armor { INFANTRY, ARMOR }

/** 敌人类型。 */
enum class EnemyKind(val hp: Float, val speed: Float, val armor: Armor,
                     val reward: Int, val colorHex: Int, val boss: Boolean = false) {
    INFANTRY(40f, 0.42f, Armor.INFANTRY, 9, 0x9FE1FF),
    RUNNER(28f, 0.72f, Armor.INFANTRY, 8, 0xC8FF9F),
    TANK(190f, 0.24f, Armor.ARMOR, 22, 0xFFB36B),
    BRUTE(340f, 0.20f, Armor.ARMOR, 40, 0xFF7B7B, true);
}

data class Cell(val x: Int, val y: Int)

data class TowerState(
    val kind: TowerKind,
    val cell: Cell,
    var level: Int = 1,
    var cooldown: Float = 0f,
    var spent: Int = 0,
    var id: Int = 0
)

data class EnemyState(
    val kind: EnemyKind,
    var hp: Float,
    var maxHp: Float,
    var pathIndex: Int = 0,
    var seg: Float = 0f,
    var x: Float = 0f,
    var z: Float = 0f,
    var id: Int = 0
)

/**
 * 纯逻辑游戏引擎，无 SDK 依赖，可单元测试。
 * 负责：网格寻路、建造合法性、塔攻击、敌人推进、波次、资源、伤害克制。
 */
class GameEngine {
    companion object {
        const val COLS = 16
        const val ROWS = 12
        val START = Cell(0, 6)
        val END = Cell(COLS - 1, 6)
    }

    private val grid = Array(ROWS) { IntArray(COLS) }
    var path: List<Cell> = emptyList()
        private set
    val towers = mutableListOf<TowerState>()
    val enemies = mutableListOf<EnemyState>()
    var resources = 240
        private set
    var wave = 0
        private set
    var hp = 100
        private set
    var kills = 0
        private set
    var running = false
        private set
    var gameOver = false
        private set
    var skillReady = false
        private set
    var message: String = ""
        private set

    private var spawnQueue = mutableListOf<EnemyKind>()
    private var spawnTimer = 0f
    private var nextId = 1
    private val dirs = arrayOf(1 to 0, -1 to 0, 0 to 1, 0 to -1)

    init { recomputePath() }

    fun cellAt(x: Float, z: Float, cellSize: Float): Cell? {
        val cx = ((x + COLS * cellSize / 2f) / cellSize).toInt()
        val cy = ((z + ROWS * cellSize / 2f) / cellSize).toInt()
        return if (cx in 0 until COLS && cy in 0 until ROWS) Cell(cx, cy) else null
    }

    fun cellCenterX(c: Cell, cellSize: Float) = -COLS * cellSize / 2f + (c.x + 0.5f) * cellSize
    fun cellCenterZ(c: Cell, cellSize: Float) = -ROWS * cellSize / 2f + (c.y + 0.5f) * cellSize

    private fun recomputePath(): Boolean {
        val q = ArrayDeque<Cell>()
        val seen = HashSet<Cell>()
        val prev = HashMap<Cell, Cell>()
        q.add(END); seen.add(END)
        while (q.isNotEmpty()) {
            val cur = q.removeFirst()
            if (cur == START) {
                val p = mutableListOf<Cell>()
                var c: Cell? = cur
                while (c != null) { p.add(c); c = prev[c] }
                path = p.asReversed()
                return true
            }
            for ((dx, dy) in dirs) {
                val n = Cell(cur.x + dx, cur.y + dy)
                if (n.x !in 0 until COLS || n.y !in 0 until ROWS) continue
                if (seen.contains(n) || grid[n.y][n.x] != 0) continue
                seen.add(n); prev[n] = cur; q.add(n)
            }
        }
        return false
    }

    fun canBuild(cell: Cell): Boolean {
        if (cell.x !in 0 until COLS || cell.y !in 0 until ROWS) return false
        if (grid[cell.y][cell.x] != 0) return false
        grid[cell.y][cell.x] = 1
        val ok = recomputePath()
        grid[cell.y][cell.x] = 0
        recomputePath()
        return ok
    }

    fun towerAt(cell: Cell) = towers.firstOrNull { it.cell == cell }

    fun build(cell: Cell, kind: TowerKind): Boolean {
        if (gameOver) return false
        if (resources < kind.cost) { message = "资源不足"; return false }
        if (!canBuild(cell)) { message = "不能封死路径"; return false }
        grid[cell.y][cell.x] = 1
        recomputePath()
        towers.add(TowerState(kind, cell, spent = kind.cost, id = nextId++))
        resources -= kind.cost
        message = "部署 ${kind.name}"
        return true
    }

    fun upgrade(tower: TowerState): Boolean {
        val cost = (tower.kind.cost * 0.8f * tower.level).toInt()
        if (resources < cost) { message = "升级资源不足"; return false }
        resources -= cost
        tower.spent += cost
        tower.level++
        message = "升级至 Lv.${tower.level}"
        return true
    }

    fun sell(tower: TowerState) {
        val back = (tower.spent * 0.5f).toInt()
        resources += back
        grid[tower.cell.y][tower.cell.x] = 0
        towers.remove(tower)
        recomputePath()
        message = "回收返还 $back"
    }

    fun startWave() {
        if (running || gameOver) return
        wave++
        resources += 40 + wave * 12
        skillReady = true
        val count = 6 + wave * 3
        spawnQueue.clear()
        for (i in 0 until count) {
            var type = EnemyKind.INFANTRY
            val r = ((i * 0.37f + wave * 0.11f) % 1f)
            if (wave >= 3 && r < 0.22f + wave * 0.01f) type = EnemyKind.TANK
            else if (r < 0.30f) type = EnemyKind.RUNNER
            if (wave >= 6 && i == count - 1) type = EnemyKind.BRUTE
            spawnQueue.add(type)
        }
        running = true
        spawnTimer = 0f
        message = "第 $wave 波来袭"
    }

    fun useSkill() {
        if (!skillReady || !running) return
        skillReady = false
        val dead = enemies.filter { it.hp <= 0f }
        enemies.forEach { it.hp -= 70f }
        val nowDead = enemies.filter { it.hp <= 0f && !dead.contains(it) }
        nowDead.forEach { resources += it.kind.reward; kills++ }
        enemies.removeAll { it.hp <= 0f }
        message = "空袭！"
    }

    fun damageMultiplier(tower: TowerKind, armor: Armor): Float {
        if (tower.strongVs == armor) return 2f
        if (tower.weakVs == armor) return 0.5f
        if (tower == TowerKind.CANNON || tower == TowerKind.LASER)
            return if (armor == Armor.ARMOR) 0.5f else 1f
        return 1f
    }

    private fun damage(enemy: EnemyState, raw: Float, tower: TowerKind) {
        enemy.hp -= raw * damageMultiplier(tower, enemy.kind.armor)
        if (enemy.hp <= 0f) {
            resources += enemy.kind.reward
            kills++
        }
    }

    /** 每帧推进。dt 单位秒。返回本帧是否有敌人死亡（供渲染层同步）。 */
    fun update(dt: Float, cellSize: Float): Boolean {
        if (gameOver) return false
        val step = dt.coerceAtMost(0.05f)
        var changed = false

        if (running) {
            spawnTimer -= step
            if (spawnQueue.isNotEmpty() && spawnTimer <= 0f) {
                val kind = spawnQueue.removeAt(0)
                val startPos = cellCenter(START, cellSize)
                enemies.add(EnemyState(kind, kind.hp, kind.hp,
                    x = startPos.first, z = startPos.second, id = nextId++))
                spawnTimer = maxOf(0.32f, 0.85f - wave * 0.02f)
            }
            if (spawnQueue.isEmpty() && enemies.isEmpty()) {
                running = false
                message = "第 $wave 波防守成功"
            }
        }

        // 敌人沿路径推进（路径按格坐标，位置按世界坐标）
        val deadByLeak = mutableListOf<EnemyState>()
        for (e in enemies) {
            if (e.pathIndex >= path.size - 1) {
                hp -= if (e.kind.boss) 20 else 4
                e.hp = -1f
                deadByLeak.add(e)
                continue
            }
            val a = path[e.pathIndex]
            val b = path[e.pathIndex + 1]
            val d = 1f // 相邻格间距按 cellSize，speed 已是格/秒
            e.seg += e.kind.speed * step / 1f
            var guard = 0
            while (e.seg >= d && e.pathIndex < path.size - 1 && guard++ < 8) {
                e.seg -= d
                e.pathIndex++
            }
            if (e.pathIndex < path.size - 1) {
                val c1 = path[e.pathIndex]
                val c2 = path[e.pathIndex + 1]
                val w1 = cellCenter(c1, cellSize)
                val w2 = cellCenter(c2, cellSize)
                val t = (e.seg / d).coerceIn(0f, 1f)
                e.x = w1.first + (w2.first - w1.first) * t
                e.z = w1.second + (w2.second - w1.second) * t
            } else {
                val w = cellCenter(END, cellSize)
                e.x = w.first; e.z = w.second
            }
        }
        enemies.removeAll { it.hp <= 0f }
        if (deadByLeak.isNotEmpty()) changed = true

        // 塔攻击
        for (t in towers) {
            if (t.kind.range <= 0f) continue
            t.cooldown -= step
            if (t.cooldown > 0f) continue
            val tc = cellCenter(t.cell, cellSize)
            val rangeWorld = t.kind.range * cellSize * Math.pow(1.08, t.level - 1.0).toFloat()
            val targets = enemies.filter { e ->
                val dx = e.x - tc.first; val dz = e.z - tc.second
                dx * dx + dz * dz <= rangeWorld * rangeWorld
            }.sortedByDescending { it.pathIndex }
            if (targets.isEmpty()) continue
            t.cooldown = t.kind.cooldown
            val dmg = t.kind.damage * Math.pow(1.45, t.level - 1.0).toFloat()
            val hits: List<EnemyState> = when {
                t.kind == TowerKind.LASER -> targets.take(3)
                t.kind == TowerKind.CANNON -> {
                    val first = targets[0]
                    enemies.filter {
                        val dx = it.x - first.x; val dz = it.z - first.z
                        dx * dx + dz * dz <= (1.5f * cellSize) * (1.5f * cellSize)
                    }.take(6)
                }
                else -> listOf(targets[0])
            }
            for (e in hits) damage(e, dmg, t.kind)
            enemies.removeAll { it.hp <= 0f }
            changed = true
        }

        if (hp <= 0) { gameOver = true; running = false; message = "总部陷落" }
        return changed
    }

    private fun cellCenter(c: Cell, cellSize: Float): Pair<Float, Float> =
        cellCenterX(c, cellSize) to cellCenterZ(c, cellSize)

    fun hudText() = "资源 $resources    波次 $wave    总部 ${maxOf(0, hp)}    击杀 $kills"
}
