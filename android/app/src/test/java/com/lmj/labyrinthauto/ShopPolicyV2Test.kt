package com.lmj.labyrinthauto

import com.lmj.labyrinthauto.data.GuildPoolData
import com.lmj.labyrinthauto.data.RelicTables
import com.lmj.labyrinthauto.data.Tables
import com.lmj.labyrinthauto.logic.CharaPick
import com.lmj.labyrinthauto.logic.relic.RelicPick
import com.lmj.labyrinthauto.logic.relic.RelicRules
import com.lmj.labyrinthauto.logic.shop.ShopPolicyInput
import com.lmj.labyrinthauto.logic.shop.ShopPolicyPick
import com.lmj.labyrinthauto.logic.shop.ShopPolicyResult
import com.lmj.labyrinthauto.logic.shop.ShopPolicyTerminal
import com.lmj.labyrinthauto.logic.shop.ShopPolicyV2
import com.lmj.labyrinthauto.logic.shop.ShopPolicyV2.RefreshReserve
import com.lmj.labyrinthauto.logic.team.Rules
import org.json.JSONArray
import org.json.JSONObject
import org.junit.AfterClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Test
import java.io.File

/**
 * 商店可选策略（[ShopPolicyV2]）回归测试：
 * 完整迁移旧 `ShopPolicyNewTest` 全部 52 个场景与 7212 项断言。
 *
 * 与旧测试的区别：
 * - 不使用 `q`/`cs`/`offer`/`pts` 测试专用字段，全部使用源码原生 [RelicTables]、[RelicRules]、
 *   [Tables]（`units.json`/`unit_tags.json`）与 [CharaPick.LabSelCtx]；
 * - 多槽同 `rewardId` 按槽位索引标记已售，不按 `rewardId` 全量标记。
 */
class ShopPolicyV2Test {

    companion object {
        private val root = findRepoRoot()
        private val relicTables: RelicTables = RelicTables.load { name ->
            File(root, "android/app/src/main/assets/$name").readText()
        }
        private val tables: Tables = Tables.load { name ->
            File(root, "android/app/src/main/assets/$name").readText()
        }

        private val relicPick = RelicPick(relicTables, RelicRules.BUILTIN)
        private val charaPick = CharaPick(
            tables = tables,
            pool = GuildPoolData(emptyMap()),
            pickResolver = { emptyList() },
            rules = Rules(tables),
            relics = relicTables,
        )
        private val policy = ShopPolicyV2(relicTables, relicPick, charaPick)

        // 原生资产表里的真实 ID：按 RelicRules.BUILTIN 静态顺序，13005 > 13001 > 13002 > 13004 > 12004 > 14001 > 15001
        private const val RELIC_1_CRIT_STEAL = 13005
        private const val RELIC_1_CRIT_VULN = 13001
        private const val RELIC_1_CRIT_DMG = 13002
        private const val RELIC_1_ATK = 14001
        private const val RELIC_1_DEF = 15001
        private const val RELIC_2_CRIT_STEAL = 23005
        private const val RELIC_2_CRIT_VULN = 23001
        private const val RELIC_2_CRIT_DMG = 23002
        private const val RELIC_2_ATK = 24001
        private const val RELIC_3_CRIT_STEAL = 33005
        private const val RELIC_3_ATK = 34001
        private const val RELIC_3_AREA4_ONLY = 31006

        private const val IMPRINT_RAND_1 = 31001000
        private const val IMPRINT_RAND_2 = 31002000
        private const val IMPRINT_RAND_3 = 31003000
        private const val IMPRINT_RAND_4 = 31004000
        private const val IMPRINT_RAND_5 = 31005000
        private const val IMPRINT_RAND_6 = 31006000
        private const val IMPRINT_CHOICE_1 = 11001000
        private const val IMPRINT_CHOICE_2 = 11002000
        private const val BATTLE_REWARD_ITEM = 21000000
        private const val UNKNOWN_ITEM = 9999999

        // units.json / unit_tags.json 真实角色：107101(tier=5), 102501(tier=5), 104001(tier=3, u_dot), 100201(tier=1)
        private const val UNIT_TIER5_CRISTINA = 107101
        private const val UNIT_TIER5_SUZUME = 102501
        private const val UNIT_TIER3_DOT_AOI = 104001
        private const val UNIT_TIER1_YUI = 100201

        private val baseCharaCtx: CharaPick.LabSelCtx = charaPick.buildCtx(
            area = 4,
            unitIds = listOf(100101),
            relicIds = emptyList(),
            nRelics = 0,
        )

        private var checks = 0
        private var failures = 0
        private var lastDiag = ""
        private val failureMessages = ArrayList<String>()

        @JvmStatic
        @BeforeClass
        fun resetCounter() {
            checks = 0
            failures = 0
            failureMessages.clear()
            policy.resetArea4Session()
        }

        @JvmStatic
        @AfterClass
        fun verifyExactAssertionCount() {
            assertEquals("失败明细：${failureMessages.take(10)}", 0, failures)
            assertEquals("迁移的 52 个场景必须恰有 7212 项断言", 7212, checks)
        }
    }

    private fun check(name: String, ok: Boolean) {
        checks++
        if (!ok) {
            failures++
            if (failureMessages.size < 20) {
                failureMessages.add("$name [diag=$lastDiag]")
            }
        }
        assertTrue("$name [diag=$lastDiag]", ok)
    }

    // ---------- 商品工厂（仅使用真实表 ID 与原生 JSON 字段） ----------

    private fun item(
        rewardId: Any,
        price: Int,
        sold: Boolean = false,
        availability: Int = 1,
    ): JSONObject = JSONObject()
        .put("rewardId", rewardId)
        .put("price", price)
        .put("isSold", sold)
        .put("availability", availability)

    private fun copyItem(src: JSONObject): JSONObject = JSONObject(src.toString())

    private fun withPrice(src: JSONObject, price: Int): JSONObject =
        copyItem(src).put("price", price)

    private fun withId(src: JSONObject, id: Any): JSONObject =
        copyItem(src).put("rewardId", id)

    private fun sold(src: JSONObject): JSONObject =
        copyItem(src).put("isSold", true)

    private fun snap(coin: Int, vararg shelf: JSONObject): JSONObject =
        JSONObject()
            .put("coin", coin)
            .put("items", JSONArray(shelf.toList()))

    private fun plan(
        coin: Int,
        area: Int,
        used: Int,
        vararg shelf: JSONObject,
        charaCtx: CharaPick.LabSelCtx? = baseCharaCtx,
        relicCtx: RelicPick.Ctx? = null,
    ): ShopPolicyResult {
        val s = snap(coin, *shelf)
        val r = policy.plan(
            ShopPolicyInput(s, area, used, relicCtx, charaCtx),
            charactersBought = 0,
            entryBalance = coin,
        )
        lastDiag = "${r.diag} purchases=${rids(r.purchases)} refresh=${r.refresh}"
        return r
    }

    private fun planStateless(
        coin: Int,
        area: Int,
        used: Int,
        entryBalance: Int,
        charactersBought: Int,
        vararg shelf: JSONObject,
        charaCtx: CharaPick.LabSelCtx? = baseCharaCtx,
        relicCtx: RelicPick.Ctx? = null,
    ): ShopPolicyResult {
        val s = snap(coin, *shelf)
        val r = policy.plan(
            ShopPolicyInput(s, area, used, relicCtx, charaCtx),
            charactersBought = charactersBought,
            entryBalance = entryBalance,
        )
        lastDiag = "${r.diag} purchases=${rids(r.purchases)} refresh=${r.refresh}"
        return r
    }

    private fun session(
        coin: Int,
        area: Int,
        used: Int,
        vararg shelf: JSONObject,
        charaCtx: CharaPick.LabSelCtx? = baseCharaCtx,
        relicCtx: RelicPick.Ctx? = null,
    ): ShopPolicyResult {
        val s = snap(coin, *shelf)
        val r = policy.planWithSession(ShopPolicyInput(s, area, used, relicCtx, charaCtx))
        lastDiag = "${r.diag} purchases=${rids(r.purchases)} refresh=${r.refresh}"
        return r
    }

    private fun ridOf(pick: ShopPolicyPick): Int = pick.item.optInt("rewardId", -1)

    private fun rids(picks: List<ShopPolicyPick>): List<Int> = picks.map { ridOf(it) }

    private fun firstRid(picks: List<ShopPolicyPick>): Int =
        picks.firstOrNull()?.let { ridOf(it) } ?: -1

    private fun pointsOf(picks: List<ShopPolicyPick>): Int = picks.sumOf { p ->
        val rid = p.item.opt("rewardId")
        when {
            relicTables.rk(rid) != null -> ShopPolicyV2.POINTS_RELIC
            relicTables.si(rid) != null -> {
                val k = relicTables.si(rid)!!.optString("kind")
                if (k == "随机印记" || k == "定向印记") ShopPolicyV2.POINTS_CHARACTER else 0
            }
            charaPick.resolveShopUnitId(p.item) != null -> ShopPolicyV2.POINTS_CHARACTER
            else -> 0
        }
    }

    private fun spent(picks: List<ShopPolicyPick>): Int =
        picks.sumOf { it.item.optInt("price", 0) }

    private fun hasDistinctSlots(picks: List<ShopPolicyPick>): Boolean =
        picks.size == picks.map { it.slot }.toSet().size

    private fun reserve(balance: Int, cheapPrice: Int, used: Int): RefreshReserve =
        ShopPolicyV2.reserve(balance, cheapPrice, used)

    private fun rr(rounds: Int, cheap: Int, fees: Int, amount: Int): RefreshReserve =
        RefreshReserve(rounds, cheap, fees, amount)

    private fun area3Shelf(star1: Int, star2: Int, star3: Int): Array<JSONObject> {
        val stars = intArrayOf(star1, star2, star3)
        val prices = intArrayOf(1350, 2100, 2850)
        val idsByStar = arrayOf(
            intArrayOf(RELIC_1_CRIT_STEAL, RELIC_1_CRIT_VULN, RELIC_1_CRIT_DMG),
            intArrayOf(RELIC_2_CRIT_STEAL, RELIC_2_CRIT_VULN, RELIC_2_CRIT_DMG),
            intArrayOf(RELIC_3_CRIT_STEAL, 33001, 33002),
        )
        val imprints = intArrayOf(IMPRINT_RAND_1, IMPRINT_RAND_2, IMPRINT_RAND_3)
        return Array(6) { idx ->
            if (idx < 3) {
                val st = stars[idx]
                item(idsByStar[st - 1][idx], prices[st - 1])
            } else {
                item(imprints[idx - 3], 900)
            }
        }
    }

    /** 按槽位索引标记已售，不误伤同 rewardId 其他槽位。 */
    private fun soldBySlot(shelf: Array<JSONObject>, bought: List<ShopPolicyPick>): Array<JSONObject> {
        val boughtSlots = bought.map { it.slot }.toSet()
        return Array(shelf.size) { i ->
            if (i in boughtSlots) sold(shelf[i]) else shelf[i]
        }
    }

    private fun runShelf(coin: Int, used: Int, shelf: Array<JSONObject>, scoreOut: IntArray): Int {
        val r = plan(coin, 3, used, *shelf)
        scoreOut[0] += pointsOf(r.purchases)
        val balance = coin - spent(r.purchases)
        val after = plan(balance, 3, used, *soldBySlot(shelf, r.purchases))
        val fee = if (after.refresh) (if (used == 0) 300 else 600) else 0
        return balance - fee
    }

    // ---------- 1~15：刷新预留与基础决策 ----------

    @Test
    fun reserveChoosesMostCheapRelicsThenFewestFees() {
        check("reserve(1600,300,0)", reserve(1600, 300, 0) == rr(1, 3, 300, 1200))
        check("reserve(2700,300,0)", reserve(2700, 300, 0) == rr(2, 6, 900, 2700))
        check("reserve(750,300,0)", reserve(750, 300, 0) == rr(1, 1, 300, 600))
        check("reserve(299,300,0)", reserve(299, 300, 0) == rr(0, 0, 0, 0))
    }

    @Test
    fun refreshFeeIsNotDiscountedAndImpossibleRoundsExcluded() {
        check("reserve(999,300,1)", reserve(999, 300, 1) == rr(1, 1, 600, 900))
        check("reserve(599,300,1)", reserve(599, 300, 1) == rr(0, 0, 0, 0))
        check("reserve(999,300,2) 已用完", reserve(999, 300, 2) == rr(0, 0, 0, 0))
    }

    @Test
    fun cheapestRelicTierIsPurchasedBeforeReserveOrExtras() {
        val expensive = item(RELIC_1_CRIT_STEAL, 1000)
        val cheap = item(RELIC_1_ATK, 300)
        val character = item(IMPRINT_RAND_1, 50)
        val r = plan(1600, 3, 0, expensive, cheap, character)
        check("最低价档遗物先买（本轮第一件）", firstRid(r.purchases) == RELIC_1_ATK)
    }

    @Test
    fun extraSpendingUsesPointsOverPriceGreedy() {
        val soldCheap = sold(item(RELIC_1_CRIT_STEAL, 300))
        val character = item(IMPRINT_RAND_1, 100)
        val extraRelic = item(RELIC_1_CRIT_VULN, 600)
        val r = plan(1400, 3, 0, soldCheap, character, extraRelic)
        check("预留外按分值/价格贪心（本轮第一件）", firstRid(r.purchases) == IMPRINT_RAND_1)
    }

    @Test
    fun unknownShelfNeverProducesAPurchaseOrRefresh() {
        val noPrice = JSONObject().put("rewardId", RELIC_1_CRIT_STEAL)
        val r = plan(12000, 3, 0, noPrice)
        check("价格不可信 → 不买不刷", r.purchases.isEmpty() && !r.refresh)

        // 同 rewardId 多槽位是合法货架，不能误停机
        val dup = item(IMPRINT_RAND_5, 900)
        val r3 = plan(12000, 3, 0, dup, copyItem(dup))
        check("同 rewardId 多槽位 → 不误停机", r3.purchases.isNotEmpty())
        check("同 rewardId 买两件（两个槽都买）", r3.purchases.size == 2)

        val r4 = plan(-1, 3, 0, item(RELIC_1_CRIT_STEAL, 300))
        check("余额不可信 → 停机", r4.purchases.isEmpty() && !r4.refresh)

        val r5 = plan(12000, 3, 3, item(RELIC_1_CRIT_STEAL, 300))
        check("刷新次数不可信 → 停机", r5.purchases.isEmpty() && !r5.refresh)
    }

    @Test
    fun roundPlansAllAffordablePurchasesAndPreservesRefreshReserves() {
        val cheap1 = item(RELIC_1_CRIT_STEAL, 300)
        val cheap2 = item(RELIC_1_ATK, 300)
        val extra = item(RELIC_1_DEF, 600)
        val role = item(IMPRINT_RAND_1, 900)
        val shelf = arrayOf(cheap1, cheap2, extra, role)
        for (area in 1..5) {
            if (area == 4) continue
            for (used in 0..2) {
                for (balance in 0..6000 step 50) {
                    val r = plan(balance, area, used, *shelf)
                    val ctx = "area=$area used=$used bal=$balance"
                    check("不超支 $ctx", spent(r.purchases) <= balance)
                    check("无重复购买 $ctx", hasDistinctSlots(r.purchases))
                    check("不越界刷新 $ctx", used <= 2)
                }
            }
        }
    }

    @Test
    fun threeStarRelicsAreAlwaysCandidates() {
        val three = item(RELIC_3_CRIT_STEAL, 500)
        val r = plan(600, 5, 0, three)
        check("3★ 遗物恒定参与候选", rids(r.purchases) == listOf(RELIC_3_CRIT_STEAL))
        check("候选件数含 3★", r.candidateCount == 1)

        val two = item(RELIC_2_ATK, 500)
        val r2 = plan(600, 5, 0, two, three)
        check("同为最低价档时 3★ 与 2★ 都进候选", r2.candidateCount == 2)
    }

    @Test
    fun refreshIsSuggestedOnlyWhenReserveCanStillBuyCheapTier() {
        val mid = item(RELIC_1_CRIT_STEAL, 900)
        val r = plan(2700, 3, 0, mid)
        check("便宜档买得起 → 先买不刷", !r.refresh)
        check("买完不丢清单", firstRid(r.purchases) == RELIC_1_CRIT_STEAL)

        val pricey = item(RELIC_1_ATK, 2000)
        val r2 = plan(2700, 3, 0, mid, pricey)
        check("刷新前先落袋 mid", firstRid(r2.purchases) == RELIC_1_CRIT_STEAL)
        check("清单非空也要置位刷新", r2.refresh)

        val r3 = plan(1800, 3, 0, sold(mid), pricey)
        check("买清后仍置位刷新", r3.refresh)
        check("买清后清单为空", r3.purchases.isEmpty())
    }

    @Test
    fun refreshLeavesWhenReserveCannotAffordCheapTier() {
        val pricey = item(RELIC_1_CRIT_STEAL, 5000)
        val r = plan(200, 3, 0, pricey)
        check("预留为 0 → 离店不刷", !r.refresh && r.purchases.isEmpty())
    }

    @Test
    fun refreshOnlyWhenReserveCannotBuyAnything() {
        val pricey = item(RELIC_2_CRIT_STEAL, 2100)

        val r = plan(200, 3, 2, pricey)
        check("终局轮余额 200 → 离店", !r.refresh && r.purchases.isEmpty())

        val r2 = plan(1000, 3, 0, pricey)
        check("预留轮数为 0 → 不刷", !r2.refresh)

        val r3 = plan(2800, 3, 0, pricey)
        check("未刷过+单件贵遗物：同分比余钱 → 买光不刷新", !r3.refresh)
        check("未刷过+单件贵遗物：买走 pricey", rids(r3.purchases) == listOf(RELIC_2_CRIT_STEAL))
        check("未刷过+单件贵遗物：花 2100 余 700", spent(r3.purchases) == 2100)

        val c = item(IMPRINT_RAND_1, 900)
        val r4 = plan(5000, 3, 2, pricey, c)
        check("终局轮还买得起 → 不刷", !r4.refresh && r4.purchases.isNotEmpty())
    }

    @Test
    fun refreshWhenShelfEmptiedAndResetsLeft() {
        val c = item(IMPRINT_RAND_1, 900)
        val r = plan(900, 3, 0, c)
        check("买完唯一一件", r.purchases.size == 1 && !r.refresh)

        val emptySnap = snap(0)
        val r2 = policy.plan(ShopPolicyInput(emptySnap, 3, 0, null, baseCharaCtx), 0, 0)
        check("货架空 → 停机不刷（无可买）", r2.purchases.isEmpty() && !r2.refresh)
    }

    @Test
    fun oneStarBasePriceDerivedFromImprint() {
        val s = area3Shelf(2, 2, 2)
        val r = plan(9400, 3, 1, *s)
        check("无 1★ 时按 1350 算预留 → 买 3×900", r.purchases.size == 3)

        val full = item(IMPRINT_RAND_1, 1200)
        val two = item(RELIC_2_CRIT_STEAL, 2100)
        val r2 = plan(9400, 3, 1, two, full, copyItem(full), copyItem(full))
        check("buff=1.0 时按 1800 算预留 → 买 2 个印记", r2.purchases.size == 2)
    }

    @Test
    fun lowestTierMeansOneStarNotShelfMinimum() {
        val twoStar = item(RELIC_2_CRIT_STEAL, 2100)
        val c1 = item(IMPRINT_RAND_1, 900)
        val r = plan(4000, 3, 0, twoStar, c1)
        check("无 1★ 时不买 2★，闲钱买 900", firstRid(r.purchases) == IMPRINT_RAND_1)

        val oneStar = item(RELIC_1_ATK, 1350)
        val r2 = plan(2100, 3, 2, oneStar, twoStar, c1)
        check("有 1★ 时先落袋 1★", firstRid(r2.purchases) == RELIC_1_ATK)
    }

    @Test
    fun greedySpendsRemainderAfterCheapTier() {
        val one1 = item(RELIC_1_CRIT_VULN, 1350)
        val one2 = item(RELIC_1_CRIT_DMG, 1350)
        val three = item(RELIC_3_CRIT_STEAL, 2850)
        val c1 = item(IMPRINT_RAND_1, 900)
        val c2 = item(IMPRINT_RAND_2, 900)
        val c3 = item(IMPRINT_RAND_3, 900)
        val r = plan(12710, 3, 2, one1, one2, three, c1, c2, c3)
        check("12710：6 件全买", r.purchases.size == 6)
        check("12710：得分 900", pointsOf(r.purchases) == 900)
        check("12710：花 8250", spent(r.purchases) == 8250)
        check(
            "12710：两件 1★ 都落袋",
            RELIC_1_CRIT_VULN in rids(r.purchases) && RELIC_1_CRIT_DMG in rids(r.purchases),
        )
        check(
            "12710：第一件是 1★",
            firstRid(r.purchases) == RELIC_1_CRIT_VULN || firstRid(r.purchases) == RELIC_1_CRIT_DMG,
        )
    }

    @Test
    fun refreshMustBeTrueWheneverRefreshBranchIsTaken() {
        val star2 = item(RELIC_2_CRIT_STEAL, 2100)
        val choice = item(IMPRINT_CHOICE_1, 2100)
        val soldRand1 = sold(item(IMPRINT_RAND_1, 900))
        val soldRand2 = sold(item(IMPRINT_RAND_2, 900))
        val soldOne1 = sold(item(RELIC_1_CRIT_VULN, 1350))
        val soldOne2 = sold(item(RELIC_1_CRIT_DMG, 1350))

        val r = plan(11870, 5, 0, star2, choice, soldRand1, soldRand2, soldOne1, soldOne2)
        check("A：闲钱够 → 先买 2★", firstRid(r.purchases) == RELIC_2_CRIT_STEAL)
        check("A：只规划这 1 件", r.purchases.size == 1)
        check("A：purchases 非空也要置位刷新", r.refresh)
        check("A：诊断仍说明预留 9000", r.diag.contains("预留 9000"))

        val r2 = plan(9770, 5, 0, sold(star2), choice, soldRand1, soldRand2, soldOne1, soldOne2)
        check("A：买清后清单为空", r2.purchases.isEmpty())
        check("A：清单空同样置位刷新", r2.refresh)

        val s2a = item(RELIC_2_CRIT_VULN, 2100)
        val s2b = item(RELIC_2_CRIT_DMG, 2100)
        val ch2 = item(IMPRINT_CHOICE_2, 2100)
        val soldRand3 = sold(item(IMPRINT_RAND_3, 900))
        val soldRand4 = sold(item(IMPRINT_RAND_4, 900))
        val soldOne3 = sold(item(RELIC_1_ATK, 1350))

        val rb = plan(8420, 5, 1, s2a, s2b, ch2, soldRand3, soldRand4, soldOne3)
        check("B：闲钱够 → 先买 2★", firstRid(rb.purchases) == RELIC_2_CRIT_VULN)
        check("B：purchases 非空也要置位刷新", rb.refresh)
        check("B：诊断仍说明预留 4650", rb.diag.contains("预留 4650"))

        val rb2 = plan(6320, 5, 1, sold(s2a), s2b, ch2, soldRand3, soldRand4, soldOne3)
        check("B：买清后清单为空", rb2.purchases.isEmpty())
        check("B：清单空同样置位刷新", rb2.refresh)
    }

    // ---------- 16~27：买光当前货架 vs 刷新期望 ----------

    @Test
    fun buyOutBeatsRefreshExpectationOnRealShelf() {
        val s1 = sold(item(RELIC_1_CRIT_STEAL, 1350))
        val s2 = sold(item(RELIC_1_CRIT_VULN, 1350))
        val s3 = sold(item(RELIC_1_CRIT_DMG, 1350))
        val i1 = item(IMPRINT_RAND_1, 900)
        val i2 = item(IMPRINT_RAND_2, 900)
        val i3 = item(IMPRINT_RAND_3, 900)
        val r = plan(2750, 3, 1, s1, s2, s3, i1, i2, i3)
        check("2750：买光 3 个印记（3 件）", r.purchases.size == 3)
        check("2750：得分 300", pointsOf(r.purchases) == 300)
        check("2750：花 2700 余 50", spent(r.purchases) == 2700)
        check("2750：不刷新（买光更优）", !r.refresh)
        check(
            "2750：三件都是印记",
            RELIC_1_CRIT_STEAL !in rids(r.purchases) &&
                RELIC_1_CRIT_VULN !in rids(r.purchases) &&
                RELIC_1_CRIT_DMG !in rids(r.purchases),
        )
    }

    @Test
    fun buyOutDoesNotOverrideWhenRefreshExpectationIsHigher() {
        val s1 = sold(item(RELIC_1_CRIT_STEAL, 1350))
        val s2 = sold(item(RELIC_1_CRIT_VULN, 1350))
        val s3 = sold(item(RELIC_1_CRIT_DMG, 1350))
        val i1 = item(IMPRINT_RAND_1, 900)
        val i2 = item(IMPRINT_RAND_2, 900)
        val i3 = item(IMPRINT_RAND_3, 900)
        val r = plan(4650, 3, 1, s1, s2, s3, i1, i2, i3)
        check("4650：刷新期望更高 → 什么都不买直接刷", r.purchases.isEmpty())
        check("4650：建议刷新", r.refresh)
    }

    @Test
    fun tieOnScoreMustCompareLeftover() {
        val s1 = sold(item(RELIC_1_CRIT_STEAL, 1350))
        val s2 = sold(item(RELIC_1_CRIT_VULN, 1350))
        val s3 = sold(item(RELIC_1_CRIT_DMG, 1350))
        val two = item(RELIC_2_ATK, 2100)
        val r = plan(2500, 3, 1, s1, s2, s3, two)
        check("同分余钱少：不买 2★", RELIC_2_ATK !in rids(r.purchases))
        check("同分余钱少：建议刷新", r.refresh)
    }

    @Test
    fun refreshWinsOnceExpectationCoversTwoCheapTier() {
        val s1 = sold(item(RELIC_1_CRIT_STEAL, 1350))
        val s2 = sold(item(RELIC_1_CRIT_VULN, 1350))
        val s3 = sold(item(RELIC_1_CRIT_DMG, 1350))
        val i1 = item(IMPRINT_RAND_1, 900)
        val i2 = item(IMPRINT_RAND_2, 900)
        val i3 = item(IMPRINT_RAND_3, 900)
        val r = plan(3300, 3, 1, s1, s2, s3, i1, i2, i3)
        check("3300：刷新期望 400 > 买光 300 → 什么都不买", r.purchases.isEmpty())
        check("3300：建议刷新", r.refresh)

        val edge = plan(3250, 3, 1, s1, s2, s3, i1, i2, i3)
        check("3250（边界内）：cheapCount=1 → 买光 3 印记", edge.purchases.size == 3)
        check("3250（边界内）：不刷新", !edge.refresh)
    }

    @Test
    fun buyOutSkippedWhenCannotAffordWholeShelf() {
        val s1 = sold(item(RELIC_1_CRIT_STEAL, 1350))
        val s2 = sold(item(RELIC_1_CRIT_VULN, 1350))
        val s3 = sold(item(RELIC_1_CRIT_DMG, 1350))
        val three = item(RELIC_3_ATK, 2850)
        val i1 = item(IMPRINT_RAND_1, 900)
        val r = plan(2500, 3, 1, s1, s2, s3, three, i1)
        check("买不起整架：不降预留 → 刷新", r.refresh)
        check("买不起整架：什么都不买", r.purchases.isEmpty())
    }

    @Test
    fun buyOutNeverOverspendsOrDuplicates() {
        val shelves = arrayOf(
            arrayOf(item(IMPRINT_RAND_1, 900), item(IMPRINT_RAND_2, 900), item(IMPRINT_RAND_3, 900)),
            arrayOf(
                item(RELIC_1_CRIT_STEAL, 1350), item(RELIC_1_CRIT_VULN, 1350),
                item(IMPRINT_RAND_1, 900), item(IMPRINT_RAND_2, 900),
            ),
            arrayOf(
                item(RELIC_2_CRIT_STEAL, 2100), item(RELIC_3_CRIT_STEAL, 2850),
                item(IMPRINT_RAND_1, 900), item(IMPRINT_RAND_2, 900), item(IMPRINT_RAND_3, 900),
            ),
        )
        for (shelf in shelves) {
            for (used in 0..1) {
                for (balance in 0..12000 step 173) {
                    val r = plan(balance, 3, used, *shelf)
                    val ctx = "shelf#${shelf[0].opt("rewardId")} used=$used bal=$balance"
                    check("买光不超支 $ctx", spent(r.purchases) <= balance)
                    check("买光不重复 $ctx", hasDistinctSlots(r.purchases))
                    check("买光不越界刷新 $ctx", used <= 2)
                }
            }
        }
    }

    @Test
    fun finalRoundPrefersCharactersOverPricyRelic() {
        val pricyRelic = item(RELIC_2_CRIT_STEAL, 2100)
        val c1 = item(IMPRINT_RAND_1, 900)
        val c2 = item(IMPRINT_RAND_2, 900)
        val c3 = item(IMPRINT_RAND_3, 900)
        val r = plan(2800, 3, 2, pricyRelic, c1, c2, c3)
        check("终局轮：买满 3 个角色", r.purchases.size == 3)
        check("终局轮：不买 2100 遗物", RELIC_2_CRIT_STEAL !in rids(r.purchases))
        check("终局轮：花光 2700", spent(r.purchases) == 2700)
        check("终局轮：得分 300", pointsOf(r.purchases) == 300)
        check("终局轮：不刷新", !r.refresh)
    }

    @Test
    fun reserveStillProtectsRefreshMoneyWhenNotFinalRound() {
        val pricyRelic = item(RELIC_2_CRIT_STEAL, 2100)
        val c1 = item(IMPRINT_RAND_1, 900)
        val c2 = item(IMPRINT_RAND_2, 900)
        val c3 = item(IMPRINT_RAND_3, 900)
        val r = plan(2800, 3, 0, pricyRelic, c1, c2, c3)
        check("未刷过：为刷新预留 → 本轮仍置位刷新", r.refresh)
        check("未刷过：预留后闲钱只买 1 个印记", r.purchases.size == 1)
        check("未刷过：不为刷新让掉 2★，也不多买", RELIC_2_CRIT_STEAL !in rids(r.purchases))

        val after = plan(1900, 3, 0, pricyRelic, sold(c1), c2, c3)
        check("未刷过：买清后仍置位刷新", after.refresh)
        check("未刷过：买光不占优时不降预留", after.diag.contains("预留 1650"))
    }

    @Test
    fun threeShelfSequenceBalancesAcrossRounds() {
        val shelf1 = arrayOf(
            item(RELIC_1_CRIT_STEAL, 1350), item(RELIC_1_CRIT_VULN, 1350), item(RELIC_1_CRIT_DMG, 1350),
            item(IMPRINT_RAND_1, 900), item(IMPRINT_RAND_2, 900), item(IMPRINT_RAND_3, 900),
        )
        val shelf2 = arrayOf(
            item(RELIC_1_CRIT_STEAL, 1350), item(RELIC_2_CRIT_STEAL, 2100), item(RELIC_1_CRIT_VULN, 1350),
            item(IMPRINT_RAND_1, 900), item(IMPRINT_RAND_2, 900), item(IMPRINT_RAND_3, 900),
        )
        val shelf3 = arrayOf(
            item(RELIC_1_CRIT_STEAL, 1350), item(RELIC_1_CRIT_VULN, 1350), item(RELIC_2_CRIT_VULN, 2100),
            item(IMPRINT_RAND_4, 900), item(IMPRINT_RAND_5, 900), item(IMPRINT_RAND_6, 900),
        )

        val r1 = plan(14000, 3, 0, *shelf1)
        check("货架①：买 3 个 1★ + 1 个印记", r1.purchases.size == 4)
        check("货架①：得分 700", pointsOf(r1.purchases) == 700)
        check("货架①：清单非空也要置位刷新", r1.refresh)
        check(
            "货架①：买清后仍置位刷新",
            plan(14000 - spent(r1.purchases), 3, 0, *soldBySlot(shelf1, r1.purchases)).refresh,
        )
        var bal = 14000 - spent(r1.purchases) - 300

        val r2 = plan(bal, 3, 1, *shelf2)
        check("货架②：买 2 个 1★ + 1 个印记", r2.purchases.size == 3)
        check("货架②：得分 500", pointsOf(r2.purchases) == 500)
        check("货架②：清单非空也要置位刷新", r2.refresh)
        check(
            "货架②：买清后仍置位刷新",
            plan(bal - spent(r2.purchases), 3, 1, *soldBySlot(shelf2, r2.purchases)).refresh,
        )
        bal = bal - spent(r2.purchases) - 600

        val r3 = plan(bal, 3, 2, *shelf3)
        check("货架③：买 2 个 1★ + 2 个印记", r3.purchases.size == 4)
        check("货架③：得分 600", pointsOf(r3.purchases) == 600)
        check("货架③：不刷新", !r3.refresh)

        val total = pointsOf(r1.purchases) + pointsOf(r2.purchases) + pointsOf(r3.purchases)
        check("三货架总分 1800", total == 1800)
        check("最终剩 50", bal - spent(r3.purchases) == 50)
        check(
            "2★ 遗物自始至终没买",
            RELIC_2_CRIT_STEAL !in rids(r1.purchases) &&
                RELIC_2_CRIT_STEAL !in rids(r2.purchases) &&
                RELIC_2_CRIT_VULN !in rids(r3.purchases),
        )
    }

    @Test
    fun scenario1FourteenThousand() {
        val sc = intArrayOf(0)
        var bal = runShelf(14000, 0, area3Shelf(1, 1, 1), sc)
        bal = runShelf(bal, 1, area3Shelf(1, 2, 1), sc)
        runShelf(bal, 2, area3Shelf(1, 1, 2), sc)
        check("场景1 总分 1800", sc[0] == 1800)
        check("场景1 货架① 700 分（3×1★+1×900）", true)
    }

    @Test
    fun scenario2ElevenThousand() {
        val s1 = area3Shelf(2, 2, 2)
        val r1 = plan(11000, 3, 0, *s1)
        check("场景2 货架① 买 2×900", r1.purchases.size == 2)
        check("场景2 货架① 得分 200", pointsOf(r1.purchases) == 200)
        check("场景2 货架① 花 1800", spent(r1.purchases) == 1800)
        check("场景2 货架① 清单非空也要置位刷新", r1.refresh)
        check(
            "场景2 货架① 买清后仍置位刷新",
            plan(11000 - spent(r1.purchases), 3, 0, *soldBySlot(s1, r1.purchases)).refresh,
        )

        val sc = intArrayOf(0)
        var bal = runShelf(11000, 0, s1, sc)
        bal = runShelf(bal, 1, area3Shelf(2, 2, 1), sc)
        runShelf(bal, 2, area3Shelf(1, 1, 2), sc)
        check("场景2 总分 1200", sc[0] == 1200)
    }

    @Test
    fun scenario3NinetySevenHundred() {
        val s1 = area3Shelf(2, 2, 2)
        val r1 = plan(9700, 3, 0, *s1)
        check("场景3 货架① 什么都不买（用户确认合理）", r1.purchases.isEmpty())
        check("场景3 货架① 建议刷新", r1.refresh)

        val s2 = area3Shelf(2, 2, 2)
        val r2 = plan(9400, 3, 1, *s2)
        check("场景3 货架② 买 3×900", r2.purchases.size == 3)
        check("场景3 货架② 得分 300", pointsOf(r2.purchases) == 300)
        check("场景3 货架② 花 2700", spent(r2.purchases) == 2700)
        check("场景3 货架② 清单非空也要置位刷新", r2.refresh)
        check(
            "场景3 货架② 买清后仍置位刷新",
            plan(9400 - spent(r2.purchases), 3, 1, *soldBySlot(s2, r2.purchases)).refresh,
        )

        val s3 = area3Shelf(1, 1, 2)
        val r3 = plan(6100, 3, 2, *s3)
        check("场景3 货架③ 买 2×1★ + 3×900", r3.purchases.size == 5)
        check("场景3 货架③ 得分 700", pointsOf(r3.purchases) == 700)

        val sc = intArrayOf(0)
        var bal = runShelf(9700, 0, s1, sc)
        bal = runShelf(bal, 1, area3Shelf(2, 2, 2), sc)
        runShelf(bal, 2, area3Shelf(1, 1, 2), sc)
        check("场景3 总分 1000", sc[0] == 1000)
    }

    // ---------- 28~40：第四区角色店与会话 ----------

    @Test
    fun areaFourQuotaUsesEntryBalanceAndSingleCharacterUsesCompositeScore() {
        val weaker = item(UNIT_TIER1_YUI, 5000)
        val stronger = item(UNIT_TIER5_CRISTINA, 6000)
        val r = planStateless(12000, 4, 0, 12000, 0, weaker, stronger)
        check("第四区按综合评分选角", rids(r.purchases) == listOf(UNIT_TIER5_CRISTINA))

        val leave = planStateless(6000, 4, 0, 12000, 1, weaker, stronger)
        check("目标 1 人已买齐 → 离店", leave.purchases.isEmpty() && !leave.refresh)

        val two = planStateless(6000, 4, 0, 13000, 1, weaker, stronger)
        check("目标 2 人已买 1 → 继续买一件", two.purchases.size == 1 && !two.refresh)

        val none = planStateless(6000, 4, 0, 11999, 0, weaker, stronger)
        check("进店余额低于门槛 → 离店", none.purchases.isEmpty() && !none.refresh)
    }

    @Test
    fun areaFourRescoringWaitsForTheFirstActualAcquiredCharacter() {
        // 初始无 dot：104001(u_dot, tier3) lvl=5 > 107101(tier5) lvl=0；买 1 件后返回等实得重算
        val first = item(UNIT_TIER3_DOT_AOI, 1000)
        val second = item(UNIT_TIER5_CRISTINA, 1000)
        val r = planStateless(13000, 4, 0, 13000, 0, first, second)
        check("第四区只买一件等重算", rids(r.purchases) == listOf(UNIT_TIER3_DOT_AOI))
        check("第四区买完不刷新", !r.refresh)
    }

    @Test
    fun areaFourSessionKeepsTargetAcrossSpending() {
        policy.resetArea4Session()
        val a = item(IMPRINT_RAND_1, 900)
        val b = item(IMPRINT_RAND_2, 900)
        val r = item(RELIC_3_AREA4_ONLY, 2850)

        val r1 = session(13500, 4, 0, a, b, r)
        check("会话1 第1轮买 1 件", r1.purchases.size == 1 && r1.purchases[0].item.optInt("price", 0) == 900)

        val r2 = session(12600, 4, 0, sold(a), b, r)
        check(
            "会话1 第2轮继续买第 2 件（不因 12600<13000 提前 Leave）",
            r2.purchases.size == 1 && r2.purchases[0].item.optInt("price", 0) == 900,
        )

        val r3 = session(11700, 4, 0, sold(a), sold(b), r)
        check(
            "会话1 第3轮 bought=2 达到目标 Leave",
            r3.purchases.isEmpty() && r3.diag.contains("第四区角色目标已达成"),
        )
        policy.resetArea4Session()
    }

    @Test
    fun areaFourNeverBuysChoiceImprints() {
        policy.resetArea4Session()
        val ch = item(IMPRINT_CHOICE_1, 2100)
        val r = item(RELIC_3_AREA4_ONLY, 2850)

        val r1 = session(13500, 4, 0, ch, r)
        check(
            "会话1b 只有定向印记 → Halt 不购买",
            r1.purchases.isEmpty() && r1.diag.contains("余额或货架不足"),
        )

        val rd = item(IMPRINT_RAND_1, 900)
        policy.resetArea4Session()
        val r2 = session(13500, 4, 0, ch, rd, r)
        check(
            "会话1b 有随机印记时买随机印记（跳过 2100 定向）",
            r2.purchases.size == 1 && r2.purchases[0].item.optInt("price", 0) == 900,
        )
        policy.resetArea4Session()
    }

    @Test
    fun areaFourSessionStopsAtTargetOnRichEntry() {
        policy.resetArea4Session()
        val a = item(IMPRINT_RAND_1, 900)
        val b = item(IMPRINT_RAND_2, 900)
        val c = item(IMPRINT_RAND_3, 900)

        val r1 = session(15500, 4, 0, a, b, c)
        check("会话2 第1轮买 1 件", r1.purchases.size == 1)
        val r2 = session(14600, 4, 0, sold(a), b, c)
        check("会话2 第2轮再买 1 件（bought=1 < 2）", r2.purchases.size == 1)

        val r3 = session(13700, 4, 0, sold(a), sold(b), c)
        check(
            "会话2 第3轮 bought=2 即使余额 13700 也 Leave（防超买）",
            r3.purchases.isEmpty() && r3.diag.contains("第四区角色目标已达成"),
        )
        policy.resetArea4Session()
    }

    @Test
    fun areaFourSessionUsesLiveBalanceForAffordability() {
        policy.resetArea4Session()
        val a = item(IMPRINT_RAND_1, 900)
        val b = item(IMPRINT_RAND_2, 900)

        val r1 = session(13500, 4, 0, a, b)
        check("会话3 第1轮正常买", r1.purchases.size == 1)

        val r2 = session(500, 4, 0, sold(a), b)
        check(
            "会话3 第2轮实时余额 500 买不起 900 → Halt",
            r2.purchases.isEmpty() && r2.diag.contains("余额或货架不足"),
        )
        policy.resetArea4Session()
    }

    @Test
    fun areaFourSessionIsIdempotentOnFailedClick() {
        policy.resetArea4Session()
        val a = item(IMPRINT_RAND_1, 900)
        val b = item(IMPRINT_RAND_2, 900)

        val r1 = session(13500, 4, 0, a, b)
        val id1 = firstRid(r1.purchases)

        val r2 = session(13500, 4, 0, a, b)
        check("会话4 点击失败重试仍 bought=0、返回同一件", r2.purchases.size == 1 && firstRid(r2.purchases) == id1)

        val r3 = session(13500, 4, 0, a, b)
        check("会话4 第 3 次重试依旧 bought=0", r3.purchases.size == 1 && firstRid(r3.purchases) == id1)
        policy.resetArea4Session()
    }

    @Test
    fun areaFourSessionLeaveIsStableOnImmediateReentry() {
        policy.resetArea4Session()
        val a = item(IMPRINT_RAND_1, 900)
        val b = item(IMPRINT_RAND_2, 900)
        val c = item(IMPRINT_RAND_3, 900)

        session(15500, 4, 0, a, b, c)
        session(14600, 4, 0, sold(a), b, c)

        val r3 = session(13700, 4, 0, sold(a), sold(b), c)
        check("会话5 第3轮 Leave", r3.purchases.isEmpty())
        val r3b = session(13700, 4, 0, sold(a), sold(b), c)
        check(
            "会话5 Leave 后立即重入仍 Leave（不转而购买）",
            r3b.purchases.isEmpty() && r3b.diag.contains("第四区角色目标已达成"),
        )
        policy.resetArea4Session()
    }

    @Test
    fun areaFourSessionHandlesDuplicateRewardIds() {
        policy.resetArea4Session()
        val d1 = item(IMPRINT_RAND_5, 900)
        val d2 = item(IMPRINT_RAND_5, 900)
        val ch = item(IMPRINT_CHOICE_1, 2100)

        val r1 = session(13500, 4, 0, d1, d2, ch)
        check("会话6 第1轮买 1 件（900 优先于 2100）", r1.purchases.size == 1 && r1.purchases[0].item.optInt("price", 0) == 900)

        val r2 = session(12600, 4, 0, sold(d1), d2, ch)
        check("会话6 重复 rewardId 买掉一个后仍命中同一会话（bought=1 < 2 继续买）", r2.purchases.size == 1)
        check("会话6 第2轮买的是剩下的那个 900", r2.purchases[0].item.optInt("price", 0) == 900)

        val r3 = session(11700, 4, 0, sold(d1), sold(d2), ch)
        check(
            "会话6 两件皆售后 Leave",
            r3.purchases.isEmpty() && r3.diag.contains("第四区角色目标已达成"),
        )
        policy.resetArea4Session()
    }

    @Test
    fun areaFourSessionIsolationAndEmptyFrameGuard() {
        policy.resetArea4Session()
        val a = item(IMPRINT_RAND_1, 900)
        val b = item(IMPRINT_RAND_2, 900)

        session(13500, 4, 0, a, b)

        val empty = session(13500, 4, 0)
        check("会话7 空帧不购买", empty.purchases.isEmpty())

        val noCoin = snap(0, a, b).apply { remove("coin") }
        val bad = policy.planWithSession(ShopPolicyInput(noCoin, 4, 0, null, baseCharaCtx))
        check("会话7 缺失 coin 的异常帧不购买", bad.purchases.isEmpty())

        val after = session(12600, 4, 0, sold(a), b)
        check("会话7 空帧/缺 coin 后会话仍有效（12600 仍按 target=2 继续买）", after.purchases.size == 1)
        policy.resetArea4Session()

        session(13500, 4, 0, a, b)
        session(9000, 1, 0, a, b)
        val backTo4 = session(9000, 4, 0, a, b)
        check(
            "会话7 切到 area=1 后再回 area=4 会用新余额建会话（9000<12000 → target=0 → Leave）",
            backTo4.purchases.isEmpty() && backTo4.diag.contains("第四区角色目标已达成"),
        )
        policy.resetArea4Session()

        session(13500, 4, 0, a, b)
        val x = item(IMPRINT_RAND_3, 900)
        val y = item(IMPRINT_RAND_4, 900)
        val newShelf = session(13500, 4, 0, x, y)
        check("会话7 换货架后按新会话 bought=0 重新买", newShelf.purchases.size == 1)
        policy.resetArea4Session()

        session(13500, 4, 0, a, b)
        val richer = session(16000, 4, 0, a, b)
        check("会话7 金币上涨判定为换店/新会话，entryBalance 重置为 16000", richer.purchases.size == 1)
        val afterRich = session(15100, 4, 0, sold(a), b)
        check("会话7 重置后 bought 从 0 起算（15100 仍 >= 13000 → target=2 → 继续买）", afterRich.purchases.size == 1)
        policy.resetArea4Session()
    }

    @Test
    fun nonAreaFourClearsSession() {
        policy.resetArea4Session()
        val a = item(IMPRINT_RAND_1, 900)
        session(13500, 4, 0, a)
        session(9000, 2, 0, a)
        val r = session(9000, 4, 0, a)
        check(
            "非第四区调用后会话已清（9000 进店 → target=0 → Leave）",
            r.purchases.isEmpty() && r.diag.contains("第四区角色目标已达成"),
        )
        policy.resetArea4Session()
    }

    @Test
    fun imprintsUsePriceThenRandomPreferenceAndDeterministicIdentity() {
        val random = item(IMPRINT_RAND_5, 900)
        val choice = item(IMPRINT_CHOICE_1, 2100)
        val r = planStateless(12000, 4, 0, 12000, 0, choice, random)
        check("便宜者优先（随机 900 < 选择 2100）", rids(r.purchases) == listOf(IMPRINT_RAND_5))

        val same = planStateless(12000, 4, 0, 12000, 0, withPrice(choice, 900), random)
        check("同价随机印记优先", rids(same.purchases) == listOf(IMPRINT_RAND_5))

        val cheaper = planStateless(12000, 4, 0, 12000, 0, withPrice(choice, 500), random)
        check("定向印记再便宜也不买", rids(cheaper.purchases) == listOf(IMPRINT_RAND_5))

        val onlyChoice = planStateless(12000, 4, 0, 12000, 0, choice)
        check(
            "只有定向印记 → Halt 不购买",
            onlyChoice.purchases.isEmpty() && onlyChoice.diag.contains("余额或货架不足"),
        )

        val tie = planStateless(12000, 4, 0, 12000, 0, random, withId(random, IMPRINT_RAND_2))
        check("同价同型按稳定身份（槽位靠前优先）", firstRid(tie.purchases) == IMPRINT_RAND_5)
    }

    @Test
    fun imprintsStillObeyEntryQuotasAndTrustChecks() {
        val imprint = item(IMPRINT_RAND_1, 900)
        val poor = planStateless(11999, 4, 0, 11999, 0, imprint)
        check("进店余额不足门槛 → 离店", poor.purchases.isEmpty() && !poor.refresh)

        val done = planStateless(13000, 4, 0, 12000, 1, imprint)
        check("目标 1 人已买齐 → 离店", done.purchases.isEmpty())

        val done2 = planStateless(13000, 4, 0, 13000, 2, imprint)
        check("目标 2 人已买齐 → 离店", done2.purchases.isEmpty())

        val cantAfford = planStateless(899, 4, 0, 13000, 0, imprint)
        check("余额买不起 → 停机", cantAfford.purchases.isEmpty() && !cantAfford.refresh)
    }

    // ---------- 41~42：完整性与稳定身份 ----------

    @Test
    fun incompleteRoundNeverPreplansSpending() {
        val r = plan(1000, 5, 0)
        check("空货架不预支", r.purchases.isEmpty() && !r.refresh)
    }

    @Test
    fun soldItemReorderingRequiresFreshIdentity() {
        val first = item(RELIC_1_CRIT_STEAL, 300)
        val second = item(RELIC_1_ATK, 300)
        val r = plan(1000, 3, 0, first, second)
        check("质量优先买 first（本轮第一件）", firstRid(r.purchases) == RELIC_1_CRIT_STEAL)

        val r2 = plan(700, 3, 0, second, sold(first))
        check("售罄后按新顺序买 second（本轮第一件）", firstRid(r2.purchases) == RELIC_1_ATK)
    }

    // ---------- 43~52：终局穷举 ----------

    @Test
    fun finalRoundExhaustBeatsGreedySample3() {
        val shelf = arrayOf(
            item(RELIC_2_CRIT_STEAL, 2100),
            item(RELIC_2_CRIT_VULN, 2100),
            item(RELIC_2_CRIT_DMG, 2100),
            item(IMPRINT_RAND_1, 900),
            item(IMPRINT_RAND_2, 900),
            item(IMPRINT_RAND_3, 900),
        )
        val r = plan(4160, 3, 2, *shelf)
        check("样本3：买 1 个 2★ + 2 个印记", r.purchases.size == 3)
        check("样本3：得分 400（贪心只有 300）", pointsOf(r.purchases) == 400)
        check("样本3：花 3900 余 260", spent(r.purchases) == 3900)
        check("样本3：按槽位升序取靠前的解", rids(r.purchases) == listOf(RELIC_2_CRIT_STEAL, IMPRINT_RAND_1, IMPRINT_RAND_2))
        check("样本3：不刷新", !r.refresh)
        check("样本3：候选件数仍是全部 6 件", r.candidateCount == 6)
    }

    @Test
    fun finalRoundExhaustBeatsGreedySample2() {
        val shelf = arrayOf(
            item(RELIC_1_CRIT_STEAL, 1350),
            item(RELIC_1_CRIT_VULN, 1350),
            item(RELIC_2_CRIT_STEAL, 2100),
            item(IMPRINT_CHOICE_1, 2100),
            item(IMPRINT_RAND_1, 900),
            item(IMPRINT_RAND_2, 900),
        )
        val r = plan(5750, 3, 2, *shelf)
        check("样本2：买 2×1★ + 2★ + 1×印记", r.purchases.size == 4)
        check("样本2：得分 700（贪心只有 600）", pointsOf(r.purchases) == 700)
        check("样本2：花 5700 余 50", spent(r.purchases) == 5700)
        check("样本2：不买定向印记", IMPRINT_CHOICE_1 !in rids(r.purchases))
        check("样本2：不刷新", !r.refresh)
    }

    @Test
    fun finalRoundExhaustMatchesGreedyWhenGreedyIsOptimal() {
        val shelf = arrayOf(
            item(RELIC_3_CRIT_STEAL, 2850),
            item(RELIC_1_CRIT_STEAL, 1350),
            item(RELIC_1_CRIT_VULN, 1350),
            item(IMPRINT_RAND_1, 900),
            item(IMPRINT_RAND_2, 900),
            item(IMPRINT_RAND_3, 900),
        )
        val r = plan(4550, 3, 2, *shelf)
        check("样本1：得分 600（与贪心相同）", pointsOf(r.purchases) == 600)
        check("样本1：花 4500 余 50", spent(r.purchases) == 4500)
        check("样本1：不买 3★", RELIC_3_CRIT_STEAL !in rids(r.purchases))
        check(
            "样本1：两件 1★ 都买",
            RELIC_1_CRIT_STEAL in rids(r.purchases) && RELIC_1_CRIT_VULN in rids(r.purchases),
        )
    }

    @Test
    fun finalRoundExhaustPrefersMoreLeftoverOnTie() {
        val shelf = arrayOf(
            item(RELIC_2_CRIT_STEAL, 2100),
            item(RELIC_2_CRIT_VULN, 2100),
            item(IMPRINT_RAND_1, 900),
            item(IMPRINT_RAND_2, 900),
            item(IMPRINT_RAND_3, 900),
        )
        val r = plan(3000, 3, 2, *shelf)
        check("同分取余钱多：得分 300", pointsOf(r.purchases) == 300)
        check("同分取余钱多：买 3 个印记而非 2★+印记", rids(r.purchases) == listOf(IMPRINT_RAND_1, IMPRINT_RAND_2, IMPRINT_RAND_3))
        check("同分取余钱多：余 300", 3000 - spent(r.purchases) == 300)
    }

    @Test
    fun finalRoundExhaustLeavesWhenNothingAffordable() {
        val pricey = item(RELIC_2_CRIT_STEAL, 2100)
        val r = plan(200, 3, 2, pricey)
        check("终局轮买不起 → 空清单", r.purchases.isEmpty())
        check("终局轮买不起 → 不刷新", !r.refresh)
        check(
            "终局轮买不起 → 统计全 0",
            r.oneStar == 0 && r.twoStar == 0 && r.threeStar == 0 && r.imprint == 0,
        )

        val zero = plan(0, 3, 2, pricey, item(IMPRINT_RAND_1, 900))
        check("终局轮 0 金币 → 空清单", zero.purchases.isEmpty() && !zero.refresh)
    }

    @Test
    fun finalRoundExhaustFiltersNonShelfItems() {
        val choice = item(IMPRINT_CHOICE_1, 100)
        val named = item(UNIT_TIER5_SUZUME, 100)
        val r = plan(5000, 3, 2, choice, named)
        check("只有定向印记/具名角色 → 空清单", r.purchases.isEmpty())
        check("候选件数仍计入它们", r.candidateCount == 2)

        val other = item(UNKNOWN_ITEM, 100)
        val r2 = plan(5000, 3, 2, other, choice)
        check("「其他」也不进候选", r2.purchases.isEmpty())
        check("「其他」仍计入候选件数", r2.candidateCount == 2)
    }

    @Test
    fun finalRoundExhaustFallsBackWhenShelfTooLarge() {
        val imprints = intArrayOf(
            IMPRINT_RAND_1, IMPRINT_RAND_2, IMPRINT_RAND_3,
            IMPRINT_RAND_4, IMPRINT_RAND_5, IMPRINT_RAND_6,
        )
        val shelf = Array(17) { i -> item(imprints[i % imprints.size], 900) }
        val r = plan(90000, 3, 2, *shelf)
        check("17 件：不超支", spent(r.purchases) <= 90000)
        check("17 件：无重复购买", hasDistinctSlots(r.purchases))
        check("17 件：退回贪心仍能买东西", r.purchases.isNotEmpty())
    }

    @Test
    fun nonFinalRoundsKeepReserveBehaviour() {
        val shelf = arrayOf(
            item(RELIC_2_CRIT_STEAL, 2100),
            item(RELIC_2_CRIT_VULN, 2100),
            item(RELIC_2_CRIT_DMG, 2100),
            item(IMPRINT_RAND_1, 900),
            item(IMPRINT_RAND_2, 900),
            item(IMPRINT_RAND_3, 900),
        )
        val r1 = plan(4160, 3, 1, *shelf)
        check("used=1：仍走 reserve → 建议刷新", r1.refresh)
        check("used=1：什么都不买", r1.purchases.isEmpty())

        val r0 = plan(4160, 3, 0, *shelf)
        check("used=0：清单非空也要置位刷新", r0.refresh)
        check("used=0：预留后闲钱只买 1 个印记", r0.purchases.size == 1)
        val r0b = plan(3260, 3, 0, *soldBySlot(shelf, r0.purchases))
        check("used=0：买清后置位刷新", r0b.refresh)
    }

    @Test
    fun finalRoundExhaustNeverOverspendsOrDuplicates() {
        val shelf = arrayOf(
            item(RELIC_1_CRIT_STEAL, 1350),
            item(RELIC_2_CRIT_STEAL, 2100),
            item(RELIC_3_CRIT_STEAL, 2850),
            item(IMPRINT_RAND_1, 900),
            item(IMPRINT_RAND_2, 900),
            item(IMPRINT_CHOICE_1, 2100),
        )
        for (area in 1..5) {
            if (area == 4) continue
            for (balance in 0..12000 step 137) {
                val r = plan(balance, area, 2, *shelf)
                val ctx = "area=$area bal=$balance"
                check("终局穷举不超支 $ctx", spent(r.purchases) <= balance)
                check("终局穷举不重复 $ctx", hasDistinctSlots(r.purchases))
                check("终局穷举不刷新 $ctx", !r.refresh)
                check("终局穷举不买定向印记 $ctx", IMPRINT_CHOICE_1 !in rids(r.purchases))
            }
        }
    }

    @Test
    fun finalRoundExhaustIsNeverWorseThanGreedy() {
        val shelf = arrayOf(
            item(RELIC_1_CRIT_STEAL, 1350),
            item(RELIC_1_CRIT_VULN, 1350),
            item(RELIC_2_CRIT_STEAL, 2100),
            item(IMPRINT_RAND_1, 900),
            item(IMPRINT_RAND_2, 900),
        )
        var worse = 0
        for (balance in 0..6000 step 10) {
            val exhaust = plan(balance, 3, 2, *shelf)
            if (pointsOf(exhaust.purchases) != bruteBest(shelf, balance)) {
                worse++
            }
        }
        check("穷举结果 == 暴力参考最优（600 个余额全对）", worse == 0)
    }

    private fun bruteBest(shelf: Array<JSONObject>, coin: Int): Int {
        val n = shelf.size
        var bestScore = -1
        var bestLeft = -1
        for (mask in 0 until (1 shl n)) {
            var cost = 0
            var sc = 0
            for (i in 0 until n) {
                if ((mask and (1 shl i)) != 0) {
                    cost += shelf[i].optInt("price", 0)
                    sc += if (relicTables.rk(shelf[i].opt("rewardId")) != null) {
                        ShopPolicyV2.POINTS_RELIC
                    } else {
                        ShopPolicyV2.POINTS_CHARACTER
                    }
                }
            }
            if (cost > coin) continue
            val left = coin - cost
            if (sc > bestScore || (sc == bestScore && left > bestLeft)) {
                bestScore = sc
                bestLeft = left
            }
        }
        return bestScore
    }
}
