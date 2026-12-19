package com.example.towerdefense.game

import kotlin.math.pow

/** 塔类型：桌面战争式经典奇幻塔防 —— 木质箭塔 + 冰/火/雷元素塔 + 木栅路障。 */
enum class TowerKind(
    val label: String,
    val cost: Int,
    val range: Float,
    val damage: Float,
    val cooldown: Float,
    val colorHex: Int,
    val desc: String
) {
    ARROW("箭塔", 50, 3.6f, 8f, 0.45f, 0x9C6B3C, "单体弓箭"),
    ICE("冰塔", 100, 3.0f, 5f, 0.80f, 0x7FD4F0, "范围减速"),
    FIRE("火塔", 140, 2.6f, 10f, 0.70f, 0xFF7A33, "范围灼烧"),
    LIGHTNING("雷塔", 180, 3.2f, 14f, 0.90f, 0xFFD84D, "连锁闪电"),
    BARRICADE("木栅", 30, 0f, 0f, 0f, 0x8A6A45, "堵路改道");

    companion object {
        val BUILDABLE = listOf(ARROW, ICE, FIRE, LIGHTNING, BARRICADE)
    }
}

/** 增益地块：建在符文格上的塔获得加成。 */
enum class TileBuff(val label: String, val colorHex: Int) {
    NONE("", 0),
    RANGE("射程+30%", 0xFFD84D),
    DAMAGE("伤害+35%", 0xFF6B4A),
    SPEED("攻速+30%", 0x7FD4F0)
}

enum class Armor { LIGHT, HEAVY }

/** 敌人：兽人军团。速度单位：格/秒。 */
enum class EnemyKind(
    val label: String,
    val hp: Float,
    val speed: Float,
    val reward: Int,
    val leakDamage: Int,
    val armor: Armor,
    val colorHex: Int,
    val boss: Boolean = false
) {
    ORC("兽人步兵", 42f, 1.00f, 8, 1, Armor.LIGHT, 0x6FBF4A),
    WARG("狼骑斥候", 30f, 1.55f, 8, 1, Armor.LIGHT, 0xA8D46A),
    SHIELD("兽人盾卫", 150f, 0.65f, 20, 2, Armor.HEAVY, 0x4E9A3E),
    BRUTE("兽人蛮兵", 360f, 0.48f, 45, 5, Armor.HEAVY, 0x3E7A32, true);
}

data class Cell(val x: Int, val y: Int)

/** 关卡主题：决定草地/石板/岩石的色调。 */
enum class LevelTheme { MEADOW, FROST, LAVA, STORM }

data class WaveDef(val enemies: List<EnemyKind>)

data class LevelDef(
    val name: String,
    val tagline: String,
    val theme: LevelTheme,
    val start: Cell,
    val end: Cell,
    val walls: Set<Cell>,
    val towers: List<TowerKind>,
    val startGold: Int,
    val baseHp: Int,
    val buffs: Map<Cell, TileBuff>,
    val waves: List<WaveDef>
)

data class TowerState(
    val kind: TowerKind,
    val cell: Cell,
    val buff: TileBuff = TileBuff.NONE,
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
    var slowTimer: Float = 0f,
    var burnTimer: Float = 0f,
    var burnDps: Float = 0f,
    var id: Int = 0
)

private fun mob(kind: EnemyKind, n: Int): List<EnemyKind> = List(n) { kind }

/** 由矩形块 [x1,y1,x2,y2]（含端点）生成障碍墙集合。 */
private fun wallsOf(vararg blocks: IntArray): Set<Cell> {
    val s = HashSet<Cell>()
    for (b in blocks) for (y in b[1]..b[3]) for (x in b[0]..b[2]) s.add(Cell(x, y))
    return s
}

/**
 * 关卡设计：4 个关卡，每关独立地图（墙 / 起点 / 终点）、可用塔类型、出怪波次表、增益符文格。
 * 第 1 关只有箭塔 + 木栅；之后逐关解锁 冰塔 → 火塔 → 雷塔，敌人从步兵/狼骑升级到盾卫、蛮兵 Boss。
 */
val LEVELS: List<LevelDef> = listOf(
    LevelDef(
        name = "第 1 关 · 绿野前哨",
        tagline = "兽人先遣队来袭。只有箭塔和木栅可用，守住木栅营地！",
        theme = LevelTheme.MEADOW,
        start = Cell(0, 6), end = Cell(15, 6),
        walls = wallsOf(intArrayOf(1, 3, 4, 3), intArrayOf(5, 9, 10, 9), intArrayOf(10, 4, 10, 8)),
        towers = listOf(TowerKind.ARROW, TowerKind.BARRICADE),
        startGold = 220, baseHp = 20,
        buffs = mapOf(
            Cell(7, 2) to TileBuff.RANGE, Cell(13, 5) to TileBuff.RANGE,
            Cell(7, 4) to TileBuff.DAMAGE, Cell(2, 5) to TileBuff.DAMAGE,
            Cell(3, 5) to TileBuff.SPEED, Cell(12, 7) to TileBuff.SPEED
        ),
        waves = listOf(
            WaveDef(mob(EnemyKind.ORC, 8)),
            WaveDef(mob(EnemyKind.ORC, 10) + mob(EnemyKind.WARG, 4)),
            WaveDef(mob(EnemyKind.ORC, 10) + mob(EnemyKind.WARG, 6) + mob(EnemyKind.ORC, 4)),
            WaveDef(mob(EnemyKind.ORC, 12) + mob(EnemyKind.SHIELD, 4) + mob(EnemyKind.WARG, 4)),
            WaveDef(mob(EnemyKind.WARG, 10) + mob(EnemyKind.ORC, 12) + mob(EnemyKind.SHIELD, 4)),
            WaveDef(mob(EnemyKind.ORC, 14) + mob(EnemyKind.SHIELD, 6) + mob(EnemyKind.BRUTE, 1))
        )
    ),
    LevelDef(
        name = "第 2 关 · 冰封峡谷",
        tagline = "峡谷蛇形长路，解锁冰塔：减速敌群，配合箭塔点杀。小心重甲盾卫！",
        theme = LevelTheme.FROST,
        start = Cell(0, 1), end = Cell(15, 8),
        walls = wallsOf(
            intArrayOf(0, 2, 0, 4), intArrayOf(1, 3, 11, 3), intArrayOf(13, 0, 13, 3),
            intArrayOf(4, 6, 15, 6), intArrayOf(14, 0, 14, 7), intArrayOf(14, 9, 14, 11),
            intArrayOf(0, 10, 2, 10)
        ),
        towers = listOf(TowerKind.ARROW, TowerKind.ICE, TowerKind.BARRICADE),
        startGold = 260, baseHp = 20,
        buffs = mapOf(
            Cell(5, 4) to TileBuff.RANGE, Cell(11, 7) to TileBuff.RANGE,
            Cell(7, 7) to TileBuff.DAMAGE, Cell(6, 1) to TileBuff.DAMAGE,
            Cell(4, 4) to TileBuff.SPEED, Cell(9, 4) to TileBuff.SPEED
        ),
        waves = listOf(
            WaveDef(mob(EnemyKind.ORC, 10) + mob(EnemyKind.WARG, 6)),
            WaveDef(mob(EnemyKind.WARG, 12) + mob(EnemyKind.ORC, 8)),
            WaveDef(mob(EnemyKind.SHIELD, 6) + mob(EnemyKind.ORC, 12)),
            WaveDef(mob(EnemyKind.WARG, 14) + mob(EnemyKind.SHIELD, 6)),
            WaveDef(mob(EnemyKind.ORC, 16) + mob(EnemyKind.SHIELD, 8)),
            WaveDef(mob(EnemyKind.SHIELD, 8) + mob(EnemyKind.WARG, 12) + mob(EnemyKind.ORC, 10)),
            WaveDef(mob(EnemyKind.ORC, 18) + mob(EnemyKind.SHIELD, 8) + mob(EnemyKind.WARG, 8)),
            WaveDef(mob(EnemyKind.SHIELD, 10) + mob(EnemyKind.BRUTE, 2) + mob(EnemyKind.WARG, 10))
        )
    ),
    LevelDef(
        name = "第 3 关 · 熔岩要塞",
        tagline = "解锁火塔：范围灼烧克制兽人群。盾卫与蛮兵混编，注意阵型搭配。",
        theme = LevelTheme.LAVA,
        start = Cell(0, 1), end = Cell(15, 10),
        walls = wallsOf(
            intArrayOf(0, 2, 0, 3), intArrayOf(1, 3, 11, 3), intArrayOf(3, 6, 15, 6),
            intArrayOf(0, 9, 11, 9), intArrayOf(14, 9, 15, 9), intArrayOf(13, 0, 13, 2)
        ),
        towers = listOf(TowerKind.ARROW, TowerKind.ICE, TowerKind.FIRE, TowerKind.BARRICADE),
        startGold = 300, baseHp = 20,
        buffs = mapOf(
            Cell(6, 1) to TileBuff.RANGE, Cell(6, 4) to TileBuff.RANGE,
            Cell(7, 7) to TileBuff.DAMAGE, Cell(4, 7) to TileBuff.DAMAGE,
            Cell(9, 4) to TileBuff.SPEED, Cell(5, 7) to TileBuff.SPEED
        ),
        waves = listOf(
            WaveDef(mob(EnemyKind.ORC, 14)),
            WaveDef(mob(EnemyKind.ORC, 12) + mob(EnemyKind.WARG, 8)),
            WaveDef(mob(EnemyKind.SHIELD, 8) + mob(EnemyKind.ORC, 12)),
            WaveDef(mob(EnemyKind.ORC, 18) + mob(EnemyKind.WARG, 8)),
            WaveDef(mob(EnemyKind.SHIELD, 10) + mob(EnemyKind.WARG, 10)),
            WaveDef(mob(EnemyKind.ORC, 18) + mob(EnemyKind.SHIELD, 8) + mob(EnemyKind.BRUTE, 1)),
            WaveDef(mob(EnemyKind.WARG, 14) + mob(EnemyKind.SHIELD, 10)),
            WaveDef(mob(EnemyKind.BRUTE, 2) + mob(EnemyKind.SHIELD, 10) + mob(EnemyKind.ORC, 14))
        )
    ),
    LevelDef(
        name = "第 4 关 · 雷鸣王座",
        tagline = "最终决战，解锁雷塔：连锁闪电专克重甲。全部兵种齐出，守住王座！",
        theme = LevelTheme.STORM,
        start = Cell(0, 1), end = Cell(15, 8),
        walls = wallsOf(
            intArrayOf(0, 2, 0, 8), intArrayOf(1, 3, 11, 3), intArrayOf(3, 6, 15, 6),
            intArrayOf(13, 0, 13, 4), intArrayOf(13, 9, 13, 11), intArrayOf(0, 9, 1, 9),
            intArrayOf(4, 8, 12, 8)
        ),
        towers = listOf(TowerKind.ARROW, TowerKind.ICE, TowerKind.FIRE, TowerKind.LIGHTNING, TowerKind.BARRICADE),
        startGold = 340, baseHp = 20,
        buffs = mapOf(
            Cell(6, 1) to TileBuff.RANGE, Cell(6, 4) to TileBuff.RANGE,
            Cell(8, 4) to TileBuff.DAMAGE, Cell(1, 7) to TileBuff.DAMAGE,
            Cell(14, 7) to TileBuff.SPEED, Cell(3, 4) to TileBuff.SPEED
        ),
        waves = listOf(
            WaveDef(mob(EnemyKind.ORC, 14) + mob(EnemyKind.WARG, 8)),
            WaveDef(mob(EnemyKind.SHIELD, 8) + mob(EnemyKind.ORC, 14)),
            WaveDef(mob(EnemyKind.WARG, 16) + mob(EnemyKind.SHIELD, 8)),
            WaveDef(mob(EnemyKind.ORC, 18) + mob(EnemyKind.SHIELD, 8) + mob(EnemyKind.WARG, 8)),
            WaveDef(mob(EnemyKind.BRUTE, 1) + mob(EnemyKind.SHIELD, 10) + mob(EnemyKind.ORC, 12)),
            WaveDef(mob(EnemyKind.SHIELD, 12) + mob(EnemyKind.WARG, 12)),
            WaveDef(mob(EnemyKind.ORC, 20) + mob(EnemyKind.SHIELD, 10)),
            WaveDef(mob(EnemyKind.BRUTE, 2) + mob(EnemyKind.SHIELD, 12) + mob(EnemyKind.WARG, 10)),
            WaveDef(mob(EnemyKind.SHIELD, 14) + mob(EnemyKind.ORC, 16) + mob(EnemyKind.WARG, 10)),
            WaveDef(mob(EnemyKind.BRUTE, 3) + mob(EnemyKind.SHIELD, 12) + mob(EnemyKind.WARG, 12) + mob(EnemyKind.ORC, 12))
        )
    )
)

/**
 * 纯逻辑游戏引擎，无 SDK 依赖。
 * 负责：关卡管理、网格寻路、立体地形高度、增益地块、建造合法性、塔攻击（箭/冰/火/雷）、
 * 兽人推进（减速/灼烧/漏怪掉血）、波次表、资源。
 */
class GameEngine {
    companion object {
        const val COLS = 16
        const val ROWS = 12
    }

    private val grid = Array(ROWS) { IntArray(COLS) }
    private val buffGrid = Array(ROWS) { Array(COLS) { TileBuff.NONE } }
    private val heights = Array(ROWS) { FloatArray(COLS) }

    var levelIndex = 0
        private set
    var level: LevelDef = LEVELS[0]
        private set
    /** 每次切关/重开递增，渲染层据此重建场景实体。 */
    var sceneVersion = 0
        private set

    var path: List<Cell> = emptyList()
        private set
    private var pathSet: Set<Cell> = emptySet()
    val towers = mutableListOf<TowerState>()
    val enemies = mutableListOf<EnemyState>()
    var resources = 200
        private set
    var wave = 0
        private set
    var hp = 20
        private set
    var kills = 0
        private set
    var running = false
        private set
    var gameOver = false
        private set
    var victory = false
        private set
    var skillReady = false
        private set
    var message: String = ""
        private set

    val maxWaves: Int get() = level.waves.size
    val hasNextLevel: Boolean get() = levelIndex < LEVELS.size - 1

    private var spawnQueue = mutableListOf<EnemyKind>()
    private var spawnTimer = 0f
    private var nextId = 1
    private val dirs = arrayOf(1 to 0, -1 to 0, 0 to 1, 0 to -1)

    init {
        loadLevel(0)
    }

    fun loadLevel(index: Int) {
        levelIndex = index.coerceIn(0, LEVELS.size - 1)
        level = LEVELS[levelIndex]
        towers.clear(); enemies.clear(); spawnQueue.clear()
        for (y in 0 until ROWS) {
            for (x in 0 until COLS) {
                grid[y][x] = if (level.walls.contains(Cell(x, y))) 1 else 0
                buffGrid[y][x] = TileBuff.NONE
            }
        }
        level.buffs.forEach { (c, b) -> buffGrid[c.y][c.x] = b }
        resources = level.startGold
        wave = 0
        hp = level.baseHp
        kills = 0
        running = false
        gameOver = false
        victory = false
        skillReady = false
        message = level.tagline
        recomputePath()
        sceneVersion++
    }

    /** 通关后进入下一关。 */
    fun advanceLevel(): Boolean {
        if (!victory || !hasNextLevel) return false
        loadLevel(levelIndex + 1)
        return true
    }

    /** 重玩当前关卡。 */
    fun restartLevel() {
        loadLevel(levelIndex)
    }

    fun isWall(c: Cell): Boolean = level.walls.contains(c)

    fun cellAt(x: Float, z: Float, cellSize: Float): Cell? {
        val cx = ((x + COLS * cellSize / 2f) / cellSize).toInt()
        val cy = ((z + ROWS * cellSize / 2f) / cellSize).toInt()
        return if (cx in 0 until COLS && cy in 0 until ROWS) Cell(cx, cy) else null
    }

    fun cellCenterX(c: Cell, cellSize: Float) = -COLS * cellSize / 2f + (c.x + 0.5f) * cellSize
    fun cellCenterZ(c: Cell, cellSize: Float) = -ROWS * cellSize / 2f + (c.y + 0.5f) * cellSize

    fun buffAt(c: Cell): TileBuff =
        if (c.x !in 0 until COLS || c.y !in 0 until ROWS) TileBuff.NONE
        else if (pathSet.contains(c) || isWall(c)) TileBuff.NONE
        else buffGrid[c.y][c.x]

    /** 每格归一化高度 [0,1]：墙是最高岩台，路径是两端高、中段低的山谷，其余错落高台。 */
    fun elevationOf(c: Cell): Float = heights[c.y][c.x]

    private fun updateHeights() {
        for (y in 0 until ROWS) {
            for (x in 0 until COLS) {
                val nx = x / (COLS - 1f)
                val ny = y / (ROWS - 1f)
                val h = 0.52f + 0.28f * kotlin.math.sin(nx * 6.4f + 0.8f) * kotlin.math.cos(ny * 4.6f + 0.4f) +
                    0.12f * kotlin.math.sin((nx + ny) * 7.2f + 1.1f)
                heights[y][x] = h.coerceIn(0.38f, 0.95f)
            }
        }
        val n = path.size
        if (n > 1) {
            for (i in path.indices) {
                val t = i / (n - 1f)
                val c = path[i]
                heights[c.y][c.x] =
                    (0.22f + 0.50f * (0.5f + 0.5f * kotlin.math.cos(2f * 3.1415927f * t))).coerceIn(0.18f, 0.80f)
            }
        }
        for (w in level.walls) {
            heights[w.y][w.x] = 0.95f
        }
    }

    private fun recomputePath(): Boolean {
        val start = level.start
        val end = level.end
        val q = ArrayDeque<Cell>()
        val seen = HashSet<Cell>()
        val prev = HashMap<Cell, Cell>()
        q.add(end); seen.add(end)
        while (q.isNotEmpty()) {
            val cur = q.removeFirst()
            if (cur == start) {
                val p = mutableListOf<Cell>()
                var c: Cell? = cur
                while (c != null) { p.add(c); c = prev[c] }
                path = p.asReversed()
                pathSet = path.toSet()
                updateHeights()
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
        if (gameOver || victory) return false
        if (kind !in level.towers) { message = "本关未解锁 ${kind.label}"; return false }
        if (resources < kind.cost) { message = "金币不足"; return false }
        if (!canBuild(cell)) { message = "不能封死兽人的路"; return false }
        val buff = buffAt(cell)
        grid[cell.y][cell.x] = 1
        recomputePath()
        towers.add(TowerState(kind, cell, buff, spent = kind.cost, id = nextId++))
        resources -= kind.cost
        message = if (buff != TileBuff.NONE) "在${buff.label}符文格部署 ${kind.label}" else "部署 ${kind.label}"
        return true
    }

    fun upgrade(tower: TowerState): Boolean {
        val cost = (tower.kind.cost * 0.8f * tower.level).toInt()
        if (resources < cost) { message = "升级金币不足"; return false }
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
        if (running || gameOver || victory) return
        if (wave >= level.waves.size) return
        wave++
        resources += 40 + wave * 12
        skillReady = true
        spawnQueue.clear()
        spawnQueue.addAll(level.waves[wave - 1].enemies)
        running = true
        spawnTimer = 0f
        message = "第 $wave 波兽人来袭！"
    }

    /** 下一波出怪预览（准备阶段显示 wave 对应的下一波，进行中显示再下一波）。 */
    fun nextWavePreview(): String {
        val w = level.waves.getOrNull(wave) ?: return "已是最后一波"
        val counts = LinkedHashMap<EnemyKind, Int>()
        for (e in w.enemies) counts[e] = (counts[e] ?: 0) + 1
        return counts.entries.joinToString("  ") { "${it.key.label}×${it.value}" }
    }

    /** 战术技能：箭雨齐射，全场兽人受到伤害。 */
    fun useSkill() {
        if (!skillReady || !running) return
        skillReady = false
        enemies.forEach { it.hp -= 70f }
        val nowDead = enemies.filter { it.hp <= 0f }
        nowDead.forEach { resources += it.kind.reward; kills++ }
        enemies.removeAll { it.hp <= 0f }
        message = "箭雨齐射！"
    }

    fun damageMultiplier(tower: TowerKind, armor: Armor): Float = when (tower) {
        TowerKind.ARROW -> if (armor == Armor.HEAVY) 0.6f else 1.0f
        TowerKind.FIRE -> if (armor == Armor.LIGHT) 1.25f else 1.0f
        TowerKind.LIGHTNING -> if (armor == Armor.HEAVY) 1.25f else 1.0f
        TowerKind.ICE -> 1.0f
        TowerKind.BARRICADE -> 0f
    }

    private fun damage(enemy: EnemyState, raw: Float, tower: TowerKind) {
        enemy.hp -= raw * damageMultiplier(tower, enemy.kind.armor)
        if (enemy.hp <= 0f) {
            resources += enemy.kind.reward
            kills++
        }
    }

    private fun dist2(ax: Float, az: Float, bx: Float, bz: Float): Float {
        val dx = ax - bx; val dz = az - bz
        return dx * dx + dz * dz
    }

    /** 每帧推进。dt 单位秒。 */
    fun update(dt: Float, cellSize: Float): Boolean {
        if (gameOver || victory) return false
        val step = dt.coerceAtMost(0.05f)
        var changed = false

        if (running) {
            spawnTimer -= step
            if (spawnQueue.isNotEmpty() && spawnTimer <= 0f) {
                val kind = spawnQueue.removeAt(0)
                val startPos = cellCenter(level.start, cellSize)
                enemies.add(EnemyState(kind, kind.hp, kind.hp,
                    x = startPos.first, z = startPos.second, id = nextId++))
                spawnTimer = maxOf(0.30f, 0.75f - wave * 0.02f)
            }
            if (spawnQueue.isEmpty() && enemies.isEmpty()) {
                running = false
                if (wave >= level.waves.size) {
                    victory = true
                    message = if (hasNextLevel) "${level.name} 通关！点击「进入下一关」继续"
                    else "全部 ${LEVELS.size} 关通关，兽人军团被彻底击退！"
                } else {
                    message = "第 $wave 波防守成功"
                }
            }
        }

        // 兽人沿路径推进：减速、灼烧、漏怪掉血
        val deadByLeak = mutableListOf<EnemyState>()
        for (e in enemies) {
            if (e.slowTimer > 0f) e.slowTimer -= step
            if (e.burnTimer > 0f) {
                e.burnTimer -= step
                e.hp -= e.burnDps * step
                if (e.hp <= 0f) { resources += e.kind.reward; kills++; continue }
            }
            if (e.pathIndex >= path.size - 1) {
                hp -= e.kind.leakDamage
                e.hp = -1f
                deadByLeak.add(e)
                continue
            }
            val speed = e.kind.speed * (if (e.slowTimer > 0f) 0.45f else 1f)
            e.seg += speed * step
            var guard = 0
            while (e.seg >= 1f && e.pathIndex < path.size - 1 && guard++ < 8) {
                e.seg -= 1f
                e.pathIndex++
            }
            if (e.pathIndex < path.size - 1) {
                val c1 = path[e.pathIndex]
                val c2 = path[e.pathIndex + 1]
                val w1 = cellCenter(c1, cellSize)
                val w2 = cellCenter(c2, cellSize)
                val t = e.seg.coerceIn(0f, 1f)
                e.x = w1.first + (w2.first - w1.first) * t
                e.z = w1.second + (w2.second - w1.second) * t
            } else {
                val w = cellCenter(level.end, cellSize)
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
            val rangeMul = (if (t.buff == TileBuff.RANGE) 1.3f else 1f) * 1.08f.pow(t.level - 1)
            val rangeWorld = t.kind.range * cellSize * rangeMul
            val targets = enemies.filter { e ->
                e.hp > 0f && dist2(e.x, e.z, tc.first, tc.second) <= rangeWorld * rangeWorld
            }.sortedByDescending { it.pathIndex }
            if (targets.isEmpty()) continue
            val speedMul = if (t.buff == TileBuff.SPEED) 1.3f else 1f
            t.cooldown = t.kind.cooldown / speedMul
            val dmg = t.kind.damage * 1.45f.pow(t.level - 1) * (if (t.buff == TileBuff.DAMAGE) 1.35f else 1f)
            when (t.kind) {
                TowerKind.ARROW -> damage(targets[0], dmg, t.kind)
                TowerKind.ICE -> {
                    val first = targets[0]
                    val r2 = (1.0f * cellSize) * (1.0f * cellSize)
                    enemies.filter { it.hp > 0f && dist2(it.x, it.z, first.x, first.z) <= r2 }.forEach {
                        damage(it, dmg, t.kind)
                        it.slowTimer = 1.8f
                    }
                }
                TowerKind.FIRE -> {
                    val first = targets[0]
                    val r2 = (1.3f * cellSize) * (1.3f * cellSize)
                    enemies.filter { it.hp > 0f && dist2(it.x, it.z, first.x, first.z) <= r2 }.forEach {
                        damage(it, dmg, t.kind)
                        it.burnTimer = 2.5f
                        it.burnDps = 4f
                    }
                }
                TowerKind.LIGHTNING -> {
                    var cur = targets[0]
                    damage(cur, dmg, t.kind)
                    val hit = mutableSetOf(cur.id)
                    var jump = 2
                    while (jump-- > 0) {
                        val next = enemies.filter {
                            it.hp > 0f && it.id !in hit &&
                                dist2(it.x, it.z, cur.x, cur.z) <= (2.4f * cellSize) * (2.4f * cellSize)
                        }.minByOrNull { dist2(it.x, it.z, cur.x, cur.z) } ?: break
                        damage(next, dmg * 0.7f, t.kind)
                        hit.add(next.id)
                        cur = next
                    }
                }
                TowerKind.BARRICADE -> {}
            }
            enemies.removeAll { it.hp <= 0f }
            changed = true
        }

        if (hp <= 0) { hp = 0; gameOver = true; running = false; message = "基地被兽人攻破…点击「重新挑战」再战" }
        return changed
    }

    private fun cellCenter(c: Cell, cellSize: Float): Pair<Float, Float> =
        cellCenterX(c, cellSize) to cellCenterZ(c, cellSize)

    fun hudText() =
        "金币 $resources    波次 $wave/$maxWaves    基地 $hp/${level.baseHp}    击杀 $kills"
}
