package com.lmj.labyrinthauto.logic.shop

import com.lmj.labyrinthauto.data.RelicTables
import com.lmj.labyrinthauto.logic.CharaPick
import com.lmj.labyrinthauto.logic.Py
import com.lmj.labyrinthauto.logic.relic.RelicPick
import org.json.JSONObject
import kotlin.math.roundToInt

/**
 * 商店可选决策策略（预留 + 终局穷举 + 第四区余额配额会话）。
 *
 * 纯决策层：不调用 AgentApi，不点击，不处理确认框；通过 [RelicTables]、[RelicPick.sortSameStar]
 * 和 [CharaPick.shopCharScore] 复用源码原生规则，不修改输入快照。
 */
class ShopPolicyV2(
    private val tables: RelicTables,
    private val relicPick: RelicPick,
    private val charaPick: CharaPick,
) {

    data class RefreshReserve(
        val rounds: Int,
        val cheapCount: Int,
        val fees: Int,
        val amount: Int,
    )

    private data class ShopSlot(
        val item: JSONObject,
        val slot: Int,
        val kind: String,
        val offer: Int,
        val points: Int,
        val price: Int,
        val isSold: Boolean,
        val availability: Int,
        val charScore: Double,
    ) {
        val isPurchasable: Boolean
            get() = !isSold && availability == 1
    }

    private sealed interface Decision {
        data class Buy(val slotItem: ShopSlot, val reserve: RefreshReserve) : Decision
        data class Refresh(val fee: Int, val reserve: RefreshReserve) : Decision
        data class Leave(val reason: String) : Decision
        data class Halt(val reason: String) : Decision
    }

    // 第四区同店会话（run-local 实例隔离；所有可信度检查通过后才更新）
    private var sessionSig: String? = null
    private var sessionEntryBalance: Int = 0
    private var sessionInitSoldChars: Int = 0
    private var sessionLastCoin: Int = 0
    private var sessionLastSoldChars: Int = 0

    /** 带第四区会话封装的决策入口；非第四区自动清理会话。 */
    @Synchronized
    fun planWithSession(input: ShopPolicyInput): ShopPolicyResult {
        if (input.area != 4) {
            resetArea4Session()
            val coin = coinOf(input.snapshot)
            return plan(input, charactersBought = 0, entryBalance = coin)
        }

        val coin = coinOf(input.snapshot)
        val slots = readSlots(input.snapshot, input.charaCtx)
        val available = slots.filter { it.isPurchasable }

        // ★所有可信度检查先于会话修改，确保异常帧既不污染也不清掉已有会话
        val untrusted = trustProblem(slots, available, coin, input.refreshesUsed)
        if (untrusted != null) {
            return haltResult(untrusted)
        }

        val sig = shelfFingerprint(slots)
        val soldChars = slots.count { it.isSold && isCharacterSlot(it) }
        val sameShop = sessionSig != null &&
            sessionSig == sig &&
            coin <= sessionLastCoin &&
            soldChars >= sessionLastSoldChars &&
            soldChars >= sessionInitSoldChars

        if (!sameShop) {
            sessionSig = sig
            sessionEntryBalance = coin
            sessionInitSoldChars = soldChars
        }
        sessionLastCoin = coin
        sessionLastSoldChars = soldChars

        val charactersBought = (soldChars - sessionInitSoldChars).coerceAtLeast(0)
        return plan(input, charactersBought = charactersBought, entryBalance = sessionEntryBalance)
    }

    /** 清空第四区会话状态（每局开始 / 换店 / 策略切换 / 测试隔离用）。 */
    @Synchronized
    fun resetArea4Session() {
        sessionSig = null
        sessionEntryBalance = 0
        sessionInitSoldChars = 0
        sessionLastCoin = 0
        sessionLastSoldChars = 0
    }

    /** 纯函数决策入口（不读写第四区会话；供 [planWithSession] 与无状态对拍测试调用）。 */
    fun plan(
        input: ShopPolicyInput,
        charactersBought: Int = 0,
        entryBalance: Int = coinOf(input.snapshot),
    ): ShopPolicyResult {
        val coin = coinOf(input.snapshot)
        val slots = readSlots(input.snapshot, input.charaCtx)
        val available = slots.filter { it.isPurchasable }

        val untrusted = trustProblem(slots, available, coin, input.refreshesUsed)
        if (untrusted != null) {
            return haltResult(untrusted)
        }
        val candidateCount = available.size

        // ---- 终局货架：已刷满（refreshesUsed >= 2），只允许遗物与随机印记，<=16 件穷举 ----
        if (input.area != 4 && input.refreshesUsed >= MAX_REFRESHES) {
            val best = exhaustive(available, coin)
            if (best != null) {
                return buildResult(
                    picks = best,
                    terminal = ShopPolicyTerminal.LEAVE,
                    refresh = false,
                    candidateCount = candidateCount,
                    diag = "终局穷举：${best.size} 件 / ${best.sumOf { it.points }} 分 / 余 ${coin - best.sumOf { it.price }}",
                )
            }
            // 超出 16 件上限时回退到下面的 next() 贪心（仍遵守非第四区过滤）
        }

        val soldSlots = HashSet<Int>()
        var balance = coin
        var bought = charactersBought.coerceAtLeast(0)
        val picks = ArrayList<ShopSlot>()

        for (guard in 0..available.size) {
            val remainingAvailable = available.filter { it.slot !in soldSlots }
            if (remainingAvailable.isEmpty()) {
                // 本轮把货架全部规划买完（entry 时货架空已由 trustProblem 拦截）
                return buildResult(
                    picks = picks,
                    terminal = ShopPolicyTerminal.LEAVE,
                    refresh = false,
                    candidateCount = candidateCount,
                    diag = if (picks.isEmpty()) "货架已售罄" else "货架已买光",
                )
            }

            when (
                val decision = nextStep(
                    allSlots = slots,
                    remainingAvailable = remainingAvailable,
                    balance = balance,
                    area = input.area,
                    refreshesUsed = input.refreshesUsed,
                    entryBalance = entryBalance,
                    charactersBought = bought,
                    relicCtx = input.relicCtx,
                )
            ) {
                is Decision.Buy -> {
                    val chosen = decision.slotItem
                    soldSlots.add(chosen.slot)
                    balance -= chosen.price
                    if (isCharacterSlot(chosen)) bought++
                    picks.add(chosen)
                    if (input.area == 4) {
                        return buildResult(
                            picks = picks,
                            terminal = ShopPolicyTerminal.REPLAN,
                            refresh = false,
                            candidateCount = candidateCount,
                            diag = "第四区角色购入完成",
                        )
                    }
                }
                is Decision.Refresh -> {
                    // 走到 Refresh 分支时即使 picks 非空也必须置 refresh = true
                    return buildResult(
                        picks = picks,
                        terminal = ShopPolicyTerminal.REFRESH,
                        refresh = true,
                        candidateCount = candidateCount,
                        diag = "建议刷新：${reserveText(decision.reserve)}",
                    )
                }
                is Decision.Leave -> {
                    return buildResult(
                        picks = picks,
                        terminal = ShopPolicyTerminal.LEAVE,
                        refresh = false,
                        candidateCount = candidateCount,
                        diag = decision.reason,
                    )
                }
                is Decision.Halt -> {
                    return buildResult(
                        picks = picks,
                        terminal = ShopPolicyTerminal.HALT,
                        refresh = false,
                        candidateCount = candidateCount,
                        diag = decision.reason,
                    )
                }
            }
        }

        return buildResult(
            picks = picks,
            terminal = ShopPolicyTerminal.HALT,
            refresh = false,
            candidateCount = candidateCount,
            diag = "本轮购物规划未收敛",
        )
    }

    private fun nextStep(
        allSlots: List<ShopSlot>,
        remainingAvailable: List<ShopSlot>,
        balance: Int,
        area: Int,
        refreshesUsed: Int,
        entryBalance: Int,
        charactersBought: Int,
        relicCtx: RelicPick.Ctx?,
    ): Decision {
        val none = RefreshReserve(0, 0, 0, 0)

        if (area == 4) {
            val target = when {
                entryBalance >= TWO_CHAR_BALANCE -> 2
                entryBalance >= ONE_CHAR_BALANCE -> 1
                else -> 0
            }
            if (charactersBought >= target) {
                return Decision.Leave("第四区角色目标已达成（进店 $entryBalance → 目标 $target 人）")
            }

            // 第四区禁买定向印记，只考虑随机印记与具名角色
            val characters = remainingAvailable.filter {
                it.offer == OFFER_RANDOM || it.offer == OFFER_NAMED
            }
            for (slot in characters) {
                if (slot.offer == OFFER_NAMED && !slot.charScore.isFinite()) {
                    return Decision.Halt("第四区角色评分不足")
                }
            }
            val anyImprint = characters.any { it.offer != OFFER_NAMED }
            val ordering = if (anyImprint) area4WithImprintOrder else area4NamedOnlyOrder
            val chosen = characters
                .filter { it.price <= balance }
                .minWithOrNull(ordering)
                ?: return Decision.Halt("第四区目标数量尚未买齐，但余额或货架不足")
            return Decision.Buy(chosen, none)
        }

        // ---- 非第四区：遗物店 ----
        val star1Price = cheapestOfKind(allSlots, "1★遗物")
        var reservePrice = if (star1Price > 0) star1Price else oneStarBasePrice(allSlots)
        if (reservePrice <= 0) {
            reservePrice = cheapestRelicPrice(allSlots)
        }

        // ① 1★ 最低档先落袋（同星内部接源码 RelicRules 排序，同序同价按槽位升序）
        if (star1Price > 0) {
            val cheapPool = remainingAvailable
                .filter { it.kind == "1★遗物" && it.price == star1Price && it.price <= balance }
                .sortedBy { it.slot }
            if (cheapPool.isNotEmpty()) {
                val ordered = relicPick.sortSameStar(cheapPool.map { it.item }, relicCtx) {
                    priceOf(it).toDouble()
                }
                val bestItem = ordered.first()
                val chosen = cheapPool.first { it.item === bestItem }
                return Decision.Buy(chosen, none)
            }
        }

        // ② 刷新预留
        var reserved = if (reservePrice > 0) {
            reserve(balance, reservePrice, refreshesUsed)
        } else {
            none
        }
        var extra = balance - reserved.amount

        // 非第四区全局过滤：只买遗物与随机印记（排除定向印记、具名角色、战斗奖励、其他）
        val buyablePool = remainingAvailable.filter { isNonArea4Buyable(it) }

        // ②' 买光当前货架 vs 刷新期望（先比分数，同分比剩余金币）
        if (reserved.rounds > 0 && reserved.cheapCount > 0 && buyablePool.isNotEmpty()) {
            val buyOutScore = buyablePool.sumOf { it.points }
            val buyOutCost = buyablePool.sumOf { it.price }
            val refreshScore = reserved.cheapCount * POINTS_RELIC
            if (buyOutCost <= balance &&
                (buyOutScore > refreshScore ||
                    (buyOutScore == refreshScore && balance - buyOutCost >= balance - reserved.amount))
            ) {
                reserved = none
                extra = balance
            }
        }

        // ③ 预留外按 分值/价格 贪心
        val best = buyablePool
            .filter { it.price <= extra }
            .minWithOrNull(extraOrder)
        if (best != null) {
            return Decision.Buy(best, reserved)
        }

        // ④ 预留足够则刷新，否则离店
        if (reserved.rounds > 0 && reserved.cheapCount > 0) {
            return Decision.Refresh(refreshFee(refreshesUsed), reserved)
        }
        return Decision.Leave(
            if (buyablePool.isEmpty()) "货架无可买商品且无刷新余地 → 离店"
            else "预留后仍买不起任何商品且无刷新余地 → 离店",
        )
    }

    private fun exhaustive(available: List<ShopSlot>, coin: Int): List<ShopSlot>? {
        if (available.size > EXHAUSTIVE_MAX_ITEMS) return null
        val cand = available.filter { isNonArea4Buyable(it) }
        val m = cand.size
        var bestMask = 0
        var bestScore = -1
        var bestCost = 0
        val totalMasks = 1 shl m
        for (mask in 0 until totalMasks) {
            var cost = 0
            var score = 0
            for (i in 0 until m) {
                if ((mask and (1 shl i)) != 0) {
                    cost += cand[i].price
                    score += cand[i].points
                }
            }
            if (cost > coin) continue
            // 严格大于更高分，或同分严格更省钱；同分同花保留最小 mask（槽位靠前）
            if (score > bestScore || (score == bestScore && cost < bestCost)) {
                bestScore = score
                bestCost = cost
                bestMask = mask
            }
        }
        val out = ArrayList<ShopSlot>(m)
        for (i in 0 until m) {
            if ((bestMask and (1 shl i)) != 0) out.add(cand[i])
        }
        return out
    }

    private fun readSlots(snap: JSONObject, charaCtx: CharaPick.LabSelCtx?): List<ShopSlot> {
        val arr = snap.optJSONArray("items") ?: return emptyList()
        val out = ArrayList<ShopSlot>(arr.length())
        for (i in 0 until arr.length()) {
            val item = arr.optJSONObject(i) ?: continue
            val rid = item.opt("rewardId")
            val price = priceOf(item)
            val isSold = Py.truthy(item.opt("isSold"))
            val availability = (item.opt("availability") as? Number)?.toInt() ?: -1
            val classified = classifyItem(item, rid, charaCtx)
            out.add(
                ShopSlot(
                    item = item,
                    slot = i,
                    kind = classified.kind,
                    offer = classified.offer,
                    points = classified.points,
                    price = price,
                    isSold = isSold,
                    availability = availability,
                    charScore = classified.charScore,
                ),
            )
        }
        return out
    }

    private data class ItemClassification(
        val kind: String,
        val offer: Int,
        val points: Int,
        val charScore: Double,
    )

    private fun classifyItem(
        item: JSONObject,
        rid: Any?,
        charaCtx: CharaPick.LabSelCtx?,
    ): ItemClassification {
        val relicInfo = tables.rk(rid)
        if (relicInfo != null) {
            val rarity = Py.num(relicInfo, "rarity")?.toInt() ?: 0
            return ItemClassification(
                kind = "${rarity}★遗物",
                offer = OFFER_NONE,
                points = POINTS_RELIC,
                charScore = Double.NaN,
            )
        }
        val shopInfo = tables.si(rid)
        if (shopInfo != null) {
            val rawKind = shopInfo.optString("kind").ifEmpty { KIND_OTHER }
            return when (rawKind) {
                KIND_RANDOM_IMPRINT -> ItemClassification(rawKind, OFFER_RANDOM, POINTS_CHARACTER, Double.NaN)
                KIND_CHOICE_IMPRINT, KIND_SELECT_IMPRINT ->
                    ItemClassification(rawKind, OFFER_CHOICE, POINTS_CHARACTER, Double.NaN)
                KIND_BATTLE_REWARD -> ItemClassification(rawKind, OFFER_NONE, 0, Double.NaN)
                else -> ItemClassification(KIND_OTHER, OFFER_NONE, 0, Double.NaN)
            }
        }
        val uid = charaPick.resolveShopUnitId(item)
        if (uid != null) {
            val name = charaPick.uname(uid).takeIf { it != "?" } ?: uid.toString()
            return ItemClassification(
                kind = name,
                offer = OFFER_NAMED,
                points = POINTS_CHARACTER,
                charScore = charaPick.shopCharScore(uid, charaCtx),
            )
        }
        val explicitUnitId = (item.opt("unitId") as? Number)?.toInt() ?: 0
        if (explicitUnitId != 0) {
            return ItemClassification(
                kind = explicitUnitId.toString(),
                offer = OFFER_NAMED,
                points = POINTS_CHARACTER,
                charScore = Double.NaN,
            )
        }
        return ItemClassification(KIND_OTHER, OFFER_NONE, 0, Double.NaN)
    }

    private fun trustProblem(
        allSlots: List<ShopSlot>,
        available: List<ShopSlot>,
        coin: Int,
        refreshesUsed: Int,
    ): String? {
        if (allSlots.isEmpty() || available.isEmpty()) return "货架为空或未完整识别 → 停机"
        if (coin < 0) return "余额不可信 → 停机"
        if (refreshesUsed !in 0..MAX_REFRESHES) return "已用刷新次数不可信 → 停机"
        if (available.any { it.price <= 0 }) return "商品价格不可信 → 停机"
        return null
    }

    private fun buildResult(
        picks: List<ShopSlot>,
        terminal: ShopPolicyTerminal,
        refresh: Boolean,
        candidateCount: Int,
        diag: String,
    ): ShopPolicyResult {
        var oneStar = 0
        var twoStar = 0
        var threeStar = 0
        var imprint = 0
        val outPicks = ArrayList<ShopPolicyPick>(picks.size)
        for (p in picks) {
            when {
                isCharacterSlot(p) -> imprint++
                p.kind == "1★遗物" -> oneStar++
                p.kind == "2★遗物" -> twoStar++
                p.kind == "3★遗物" -> threeStar++
            }
            outPicks.add(ShopPolicyPick(p.item, p.slot, p.kind))
        }
        return ShopPolicyResult(
            purchases = outPicks,
            terminal = terminal,
            refresh = refresh,
            oneStar = oneStar,
            twoStar = twoStar,
            threeStar = threeStar,
            imprint = imprint,
            candidateCount = candidateCount,
            diag = diag,
        )
    }

    private fun haltResult(diag: String): ShopPolicyResult = ShopPolicyResult(
        purchases = emptyList(),
        terminal = ShopPolicyTerminal.HALT,
        refresh = false,
        oneStar = 0,
        twoStar = 0,
        threeStar = 0,
        imprint = 0,
        candidateCount = 0,
        diag = diag,
    )

    private fun cheapestOfKind(slots: List<ShopSlot>, kind: String): Int {
        var cheapest = -1
        for (s in slots) {
            if (s.kind == kind && s.price > 0 && (cheapest < 0 || s.price < cheapest)) {
                cheapest = s.price
            }
        }
        return cheapest
    }

    private fun oneStarBasePrice(slots: List<ShopSlot>): Int {
        var cheapestImprint = -1
        for (s in slots) {
            if (s.kind.endsWith("印记") && s.price > 0 &&
                (cheapestImprint < 0 || s.price < cheapestImprint)
            ) {
                cheapestImprint = s.price
            }
        }
        if (cheapestImprint <= 0) return -1
        return (cheapestImprint * 1.5).roundToInt()
    }

    private fun cheapestRelicPrice(slots: List<ShopSlot>): Int {
        var cheapest = -1
        for (s in slots) {
            if (s.kind.endsWith("遗物") && s.price > 0 && (cheapest < 0 || s.price < cheapest)) {
                cheapest = s.price
            }
        }
        return cheapest
    }

    private fun isCharacterSlot(s: ShopSlot): Boolean =
        s.offer == OFFER_RANDOM || s.offer == OFFER_CHOICE || s.offer == OFFER_NAMED

    private fun isNonArea4Buyable(s: ShopSlot): Boolean =
        s.kind.endsWith("遗物") || s.kind == KIND_RANDOM_IMPRINT

    private fun shelfFingerprint(slots: List<ShopSlot>): String =
        slots.map { "${it.item.opt("rewardId")}:${it.price}" }
            .sorted()
            .joinToString("|")

    private fun coinOf(snap: JSONObject): Int = (snap.opt("coin") as? Number)?.toInt() ?: -1

    private fun priceOf(item: JSONObject): Int = (item.opt("price") as? Number)?.toInt() ?: 0

    private fun refreshFee(refreshesUsed: Int): Int =
        if (refreshesUsed in REFRESH_FEES.indices) REFRESH_FEES[refreshesUsed] else 0

    private fun reserveText(r: RefreshReserve): String =
        "预留 ${r.amount}（刷 ${r.rounds} 轮费 ${r.fees}、便宜档 ${r.cheapCount} 件）"

    companion object {
        const val ONE_CHAR_BALANCE = 12_000
        const val TWO_CHAR_BALANCE = 13_000
        const val MAX_REFRESHES = 2
        val REFRESH_FEES = intArrayOf(300, 600)
        private const val CHEAP_PER_ROUND = 3
        private const val EXHAUSTIVE_MAX_ITEMS = 16

        const val OFFER_RANDOM = 0
        const val OFFER_CHOICE = 1
        const val OFFER_NAMED = 2
        const val OFFER_NONE = 3

        const val POINTS_RELIC = 200
        const val POINTS_CHARACTER = 100

        private const val KIND_RANDOM_IMPRINT = "随机印记"
        private const val KIND_CHOICE_IMPRINT = "定向印记"
        private const val KIND_SELECT_IMPRINT = "选择印记"
        private const val KIND_BATTLE_REWARD = "战斗奖励"
        private const val KIND_OTHER = "其他"

        private val area4WithImprintOrder = Comparator<ShopSlot> { a, b ->
            var c = a.price.compareTo(b.price)
            if (c != 0) return@Comparator c
            c = a.offer.compareTo(b.offer)
            if (c != 0) return@Comparator c
            c = compareCharScoreDesc(a, b)
            if (c != 0) return@Comparator c
            a.slot.compareTo(b.slot)
        }

        private val area4NamedOnlyOrder = Comparator<ShopSlot> { a, b ->
            var c = compareCharScoreDesc(a, b)
            if (c != 0) return@Comparator c
            c = a.price.compareTo(b.price)
            if (c != 0) return@Comparator c
            a.slot.compareTo(b.slot)
        }

        private val extraOrder = Comparator<ShopSlot> { a, b ->
            val left = b.points.toLong() * a.price
            val right = a.points.toLong() * b.price
            var c = left.compareTo(right)
            if (c != 0) return@Comparator c
            c = b.points.compareTo(a.points)
            if (c != 0) return@Comparator c
            c = a.price.compareTo(b.price)
            if (c != 0) return@Comparator c
            c = a.offer.compareTo(b.offer)
            if (c != 0) return@Comparator c
            a.slot.compareTo(b.slot)
        }

        private fun compareCharScoreDesc(a: ShopSlot, b: ShopSlot): Int {
            val sa = if (a.charScore.isFinite()) a.charScore else 0.0
            val sb = if (b.charScore.isFinite()) b.charScore else 0.0
            return sb.compareTo(sa)
        }

        /** 归一化货架多重集指纹（忽略排列顺序、isSold、availability）。 */
        fun shelfFingerprint(snap: JSONObject): String {
            val arr = snap.optJSONArray("items") ?: return ""
            val parts = ArrayList<String>(arr.length())
            for (i in 0 until arr.length()) {
                val it = arr.optJSONObject(i) ?: continue
                val price = (it.opt("price") as? Number)?.toInt() ?: 0
                parts.add("${it.opt("rewardId")}:$price")
            }
            parts.sort()
            return parts.joinToString("|")
        }

        /**
         * 枚举「再刷几轮」方案：能买的最便宜遗物件数最多 → 刷新费最少 → 轮数最少。
         * 刷新费固定 300/600 不打折。
         */
        fun reserve(balance: Int, cheapPrice: Int, refreshesUsed: Int): RefreshReserve {
            if (cheapPrice <= 0) return RefreshReserve(0, 0, 0, 0)
            val remaining = (MAX_REFRESHES - refreshesUsed).coerceAtLeast(0)
            var best = RefreshReserve(0, 0, 0, 0)
            var fees = 0
            for (rounds in 1..remaining) {
                val idx = refreshesUsed + rounds - 1
                if (idx !in REFRESH_FEES.indices) break
                fees += REFRESH_FEES[idx]
                if (balance < fees) break
                val count = minOf(CHEAP_PER_ROUND * rounds, (balance - fees) / cheapPrice)
                val cand = RefreshReserve(rounds, count, fees, fees + count * cheapPrice)
                if (cand.cheapCount > best.cheapCount ||
                    (cand.cheapCount == best.cheapCount && cand.fees < best.fees) ||
                    (cand.cheapCount == best.cheapCount && cand.fees == best.fees && cand.rounds < best.rounds)
                ) {
                    best = cand
                }
            }
            return best
        }
    }
}

data class ShopPolicyInput(
    val snapshot: JSONObject,
    val area: Int,
    val refreshesUsed: Int,
    val relicCtx: RelicPick.Ctx?,
    val charaCtx: CharaPick.LabSelCtx?,
)

data class ShopPolicyPick(
    val item: JSONObject,
    val slot: Int,
    val kind: String,
)

enum class ShopPolicyTerminal {
    REFRESH,
    LEAVE,
    HALT,
    REPLAN,
}

data class ShopPolicyResult(
    val purchases: List<ShopPolicyPick>,
    val terminal: ShopPolicyTerminal,
    val refresh: Boolean,
    val oneStar: Int,
    val twoStar: Int,
    val threeStar: Int,
    val imprint: Int,
    val candidateCount: Int,
    val diag: String,
)
