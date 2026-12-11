package com.lmj.labyrinthauto

import com.lmj.labyrinthauto.data.GuildPoolData
import com.lmj.labyrinthauto.data.RelicTables
import com.lmj.labyrinthauto.data.Tables
import com.lmj.labyrinthauto.logic.CharaPick
import com.lmj.labyrinthauto.logic.relic.RelicPick
import com.lmj.labyrinthauto.logic.relic.RelicRules
import com.lmj.labyrinthauto.logic.shop.ShopPolicyInput
import com.lmj.labyrinthauto.logic.shop.ShopPolicyTerminal
import com.lmj.labyrinthauto.logic.shop.ShopPolicyV2
import com.lmj.labyrinthauto.logic.team.Rules
import com.lmj.labyrinthauto.reroll.RerollSettings.ShopStrategy
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 与旧 Java 规格对拍 fixture 的逐项验证，以及源码原生规则与边界加固测试：
 * - [RelicRules] + [RelicPick.Ctx] 动态同星遗物排序；
 * - [CharaPick] 具名角色规则评分、`useModel = false`、`LabSelCtx` 重算与缺评级停机；
 * - 非第四区与终局回退对定向印记/具名角色/战斗奖励/其他的全局排除；
 * - 第四区会话 `lastSoldChars` 回退重置与全可信度检查先于会话修改。
 */
class ShopPolicyV2DifferentialTest {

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
    private val baseCharaCtx = charaPick.buildCtx(4, listOf(100101), emptyList(), 0)

    @Test
    fun differentialFixtureMatchesJavaOracle() {
        val fx = JSONObject(File(root, "tests/fixtures/shop_policy_v2_differential.json").readText())
        val cases = fx.getJSONArray("cases")
        assertTrue("对拍用例集不能为空", cases.length() >= 7)

        val policy = ShopPolicyV2(relicTables, relicPick, charaPick)
        for (i in 0 until cases.length()) {
            val c = cases.getJSONObject(i)
            val name = c.getString("name")
            policy.resetArea4Session()
            val steps = c.getJSONArray("steps")
            for (sIdx in 0 until steps.length()) {
                val st = steps.getJSONObject(sIdx)
                val inp = st.getJSONObject("input")
                val exp = st.getJSONObject("expect")
                val snapBefore = inp.getJSONObject("snapshot").toString()
                val res = policy.planWithSession(
                    ShopPolicyInput(
                        snapshot = inp.getJSONObject("snapshot"),
                        area = inp.getInt("area"),
                        refreshesUsed = inp.getInt("refreshesUsed"),
                        relicCtx = null,
                        charaCtx = baseCharaCtx,
                    ),
                )
                // 不篡改输入快照（绝不注入 __slot）
                assertEquals("$name step#$sIdx 不应修改输入快照", snapBefore, inp.getJSONObject("snapshot").toString())

                val expSlotsArr = exp.getJSONArray("slots")
                val expSlots = (0 until expSlotsArr.length()).map { expSlotsArr.getInt(it) }
                assertEquals("$name step#$sIdx slots", expSlots, res.purchases.map { it.slot })
                assertEquals("$name step#$sIdx refresh", exp.getBoolean("refresh"), res.refresh)
                assertEquals("$name step#$sIdx oneStar", exp.getInt("oneStar"), res.oneStar)
                assertEquals("$name step#$sIdx twoStar", exp.getInt("twoStar"), res.twoStar)
                assertEquals("$name step#$sIdx threeStar", exp.getInt("threeStar"), res.threeStar)
                assertEquals("$name step#$sIdx imprint", exp.getInt("imprint"), res.imprint)
                assertEquals("$name step#$sIdx candidateCount", exp.getInt("candidateCount"), res.candidateCount)
            }
        }
    }

    @Test
    fun oneStarRelicsUseOfficialRelicRulesAndCtx() {
        val policy = ShopPolicyV2(relicTables, relicPick, charaPick)
        val snap = snap(
            coin = 1400,
            item(13005, 1350), // 暴击·吸血
            item(12002, 1350), // 削弱·诅咒 (BUILTIN condStar#1: 诅咒0件置顶)
        )

        // 本局尚未持有诅咒 (ownDot=0, familyCount[22]=0) → 12002 优先于 13005
        val noCurseCtx = relicPick.relicCtx(own = null, area = 3, boss3UnitId = null)
        val r1 = policy.planWithSession(ShopPolicyInput(snap, 3, 0, noCurseCtx, baseCharaCtx))
        assertEquals(listOf(1), r1.purchases.map { it.slot })

        // 已持有诅咒 12002 且已持有吸血 ≥ 2 件 → 13005 不触发但按 star 表排在 12002 之前
        val owned = JSONObject().put(
            "relics",
            JSONArray()
                .put(JSONObject().put("relicId", 12002))
                .put(JSONObject().put("relicId", 33005)),
        )
        val hasCurseCtx = relicPick.relicCtx(own = owned, area = 3, boss3UnitId = null)
        val r2 = policy.planWithSession(ShopPolicyInput(snap, 3, 0, hasCurseCtx, baseCharaCtx))
        assertEquals(listOf(0), r2.purchases.map { it.slot })
    }

    @Test
    fun areaFourUsesCharaPickRuleScoringAndHaltsWhenUnratedOrMissingCtx() {
        val policy = ShopPolicyV2(relicTables, relicPick, charaPick)

        // ① 第 1 轮无 dot：104001(u_dot, tier3) lvl=5 > 107101(tier5) lvl=0；实得 104001 后重算选 107101
        val snap1 = snap(13500, item(107101, 1000), item(104001, 1000), item(31006, 2850))
        val r1 = policy.planWithSession(ShopPolicyInput(snap1, 4, 0, null, baseCharaCtx))
        assertEquals(ShopPolicyTerminal.REPLAN, r1.terminal)
        assertEquals(listOf(1), r1.purchases.map { it.slot })

        val afterDotCtx = charaPick.buildCtx(4, listOf(100101, 104001), emptyList(), 0)
        val snap2 = snap(12500, item(107101, 1000), sold(item(104001, 1000)), item(31006, 2850))
        val r2 = policy.planWithSession(ShopPolicyInput(snap2, 4, 0, null, afterDotCtx))
        assertEquals(ShopPolicyTerminal.REPLAN, r2.terminal)
        assertEquals(listOf(0), r2.purchases.map { it.slot })

        // ② 角色名称同样能解析并评分（"克莉丝提娜" == 107101）
        policy.resetArea4Session()
        val namedByText = snap(12500, item("克莉丝提娜", 1000), item(100201, 1000))
        val rName = policy.planWithSession(ShopPolicyInput(namedByText, 4, 0, null, baseCharaCtx))
        assertEquals(listOf(0), rName.purchases.map { it.slot })

        // ③ 无评级角色（136501 静流（新年）不在 unit_tags.json）或缺失 charaCtx → HALT
        policy.resetArea4Session()
        val unrated = snap(12500, item(136501, 1000), item(31001000, 900))
        val rHalt1 = policy.planWithSession(ShopPolicyInput(unrated, 4, 0, null, baseCharaCtx))
        assertEquals(ShopPolicyTerminal.HALT, rHalt1.terminal)
        assertTrue(rHalt1.purchases.isEmpty())

        policy.resetArea4Session()
        val noCtx = policy.planWithSession(ShopPolicyInput(snap1, 4, 0, null, null))
        assertEquals(ShopPolicyTerminal.HALT, noCtx.terminal)
        assertTrue(noCtx.purchases.isEmpty())
    }

    @Test
    fun choiceImprintsNamedCharsAndCombatRewardsAreExcludedOutsideAreaFour() {
        val policy = ShopPolicyV2(relicTables, relicPick, charaPick)
        // 非终局高余额：也不得购买定向印记(11001000)、具名角色(107101)、战斗奖励(21000000)、其他(9999999)
        // 同时定向印记价格 2100 * 1.5 = 3150 仍可推导 1★ 基准价（这里有 900 随机印记所以取 900*1.5=1350）
        val s1 = snap(
            coin = 15000,
            item(11001000, 2100),
            item(107101, 900),
            item(21000000, 100),
            item(9999999, 100),
            item(31001000, 900),
        )
        val r1 = policy.planWithSession(ShopPolicyInput(s1, 5, 0, null, baseCharaCtx))
        assertEquals(5, r1.candidateCount)
        assertEquals(listOf(4), r1.purchases.map { it.slot })
        assertTrue(r1.refresh)

        // 只有定向印记时仍用其推导 1★ 基准价 1200 * 1.5 = 1800，且不购买定向印记
        val sOnlyChoice = snap(coin = 5000, item(11001000, 1200))
        val rChoice = policy.planWithSession(ShopPolicyInput(sOnlyChoice, 5, 0, null, baseCharaCtx))
        assertTrue(rChoice.purchases.isEmpty())
        assertTrue(rChoice.refresh)
        assertTrue(rChoice.diag.contains("1800") || rChoice.diag.contains("预留"))

        // 终局 >16 件回退贪心也禁止买定向印记/具名角色/战斗奖励/其他
        val items = ArrayList<JSONObject>()
        items.add(item(11001000, 100))
        items.add(item(107101, 100))
        items.add(item(21000000, 100))
        items.add(item(9999999, 100))
        val rands = intArrayOf(31001000, 31002000, 31003000, 31004000, 31005000, 31006000)
        for (i in 0 until 14) items.add(item(rands[i % rands.size], 900))
        val bigSnap = JSONObject().put("coin", 90000).put("items", JSONArray(items))
        val rBig = policy.planWithSession(ShopPolicyInput(bigSnap, 3, 2, null, baseCharaCtx))
        assertEquals(18, rBig.candidateCount)
        assertEquals((4 until 18).toList(), rBig.purchases.map { it.slot })
        assertFalse(rBig.refresh)
    }

    @Test
    fun areaFourSessionGuardsAgainstUntrustedFramesAndSoldCountRollback() {
        val policy = ShopPolicyV2(relicTables, relicPick, charaPick)
        val a = item(31001000, 900)
        val b = item(31002000, 900)
        val c = item(31003000, 900)
        val r = item(31006, 2850)

        // 进店 13500（target=2）→ 买第 1 件
        val r1 = policy.planWithSession(ShopPolicyInput(snap(13500, a, b, c, r), 4, 0, null, baseCharaCtx))
        assertEquals(ShopPolicyTerminal.REPLAN, r1.terminal)

        // 插入非法刷新次数帧 / 价格=0帧 / 全不可买帧：不得污染也不得清会话
        val badUsed = policy.planWithSession(ShopPolicyInput(snap(13500, a, b, c, r), 4, 99, null, baseCharaCtx))
        assertEquals(ShopPolicyTerminal.HALT, badUsed.terminal)
        val badPrice = policy.planWithSession(ShopPolicyInput(snap(13500, item(31001000, 0), b, c, r), 4, 0, null, baseCharaCtx))
        assertEquals(ShopPolicyTerminal.HALT, badPrice.terminal)
        val badAvail = policy.planWithSession(
            ShopPolicyInput(snap(13500, item(31001000, 900, availability = 0)), 4, 0, null, baseCharaCtx),
        )
        assertEquals(ShopPolicyTerminal.HALT, badAvail.terminal)

        // 正常推进到 soldChars=1，余额 12600（仍延续 entryBalance=13500 → target=2 → 继续买第 2 件）
        val r2 = policy.planWithSession(ShopPolicyInput(snap(12600, sold(a), b, c, r), 4, 0, null, baseCharaCtx))
        assertEquals(ShopPolicyTerminal.REPLAN, r2.terminal)
        assertEquals(listOf(1), r2.purchases.map { it.slot })

        // 快照回退：lastSoldChars 曾到 1，突然退回 soldChars=0（即使 0 >= initSoldChars=0）→ 必须重置会话
        // 用余额 11700 进店重新算 target=0 → 立即 Leave（若没重置则会沿用 entryBalance=13500 继续买）
        val rollback = policy.planWithSession(ShopPolicyInput(snap(11700, a, b, c, r), 4, 0, null, baseCharaCtx))
        assertEquals(ShopPolicyTerminal.LEAVE, rollback.terminal)
        assertTrue(rollback.purchases.isEmpty())
    }

    @Test
    fun shopStrategyDefaultsToExactDp() {
        assertEquals(ShopStrategy.EXACT_DP, ShopStrategy.fromKey(null))
        assertEquals(ShopStrategy.EXACT_DP, ShopStrategy.fromKey("unknown"))
        assertEquals(ShopStrategy.RESERVE_EXHAUSTIVE, ShopStrategy.fromKey(ShopStrategy.RESERVE_EXHAUSTIVE.key))
    }

    private fun item(rid: Any, price: Int, sold: Boolean = false, availability: Int = 1): JSONObject =
        JSONObject()
            .put("rewardId", rid)
            .put("price", price)
            .put("isSold", sold)
            .put("availability", availability)

    private fun sold(src: JSONObject): JSONObject =
        JSONObject(src.toString()).put("isSold", true)

    private fun snap(coin: Int, vararg items: JSONObject): JSONObject =
        JSONObject().put("coin", coin).put("items", JSONArray(items.toList()))
}
