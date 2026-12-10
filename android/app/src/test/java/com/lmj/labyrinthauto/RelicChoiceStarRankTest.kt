package com.lmj.labyrinthauto

import com.lmj.labyrinthauto.data.RelicTables
import com.lmj.labyrinthauto.logic.relic.RelicPick
import com.lmj.labyrinthauto.logic.relic.RelicRules
import com.lmj.labyrinthauto.logic.relic.RelicRules.Atom
import com.lmj.labyrinthauto.logic.relic.RelicRules.Cond
import com.lmj.labyrinthauto.logic.relic.RelicRules.Op
import com.lmj.labyrinthauto.logic.relic.RelicRules.Rule
import com.lmj.labyrinthauto.logic.relic.RelicRules.Slot
import com.lmj.labyrinthauto.logic.relic.RelicRules.Target
import com.lmj.labyrinthauto.logic.relic.RelicStarRank
import com.lmj.labyrinthauto.logic.shop.ShopPlan
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

class RelicChoiceStarRankTest {

    private val root = findRepoRoot()
    private val tables = RelicTables.load { name ->
        File(root, "android/app/src/main/assets/$name").readText()
    }
    private val ctx = RelicPick.Ctx.legacy(0)

    @Test
    fun starRankMapping() {
        assertEquals(0, RelicStarRank.rank(2))
        assertEquals(1, RelicStarRank.rank(3))
        assertEquals(2, RelicStarRank.rank(1))
        assertEquals(3, RelicStarRank.rank(0))
        assertEquals(3, RelicStarRank.rank(4))
    }

    @Test
    fun choiceStarRankPrefersTwoThenThreeThenOne() {
        val pick = RelicPick(tables, RelicRules.BUILTIN, RelicStarRank::rank)
        val cards = listOf(card(11001, 1), card(31001, 2), card(21001, 3))

        assertEquals(listOf(21001, 31001, 11001), pick.sortChoices(cards, ctx).choiceIds())
        assertEquals(2, pick.pickCard(cards, ctx))
    }

    @Test
    fun legacyChoicePathUsesTheSameStarPolicy() {
        val pick = RelicPick(tables, null, RelicStarRank::rank)
        val cards = listOf(card(11001), card(31001), card(21001))

        assertEquals(listOf(21001, 31001, 11001), pick.sortChoices(cards, ctx).choiceIds())
    }

    @Test
    fun sameStarKeepsOfficialOrder() {
        val plain = RelicPick(tables, RelicRules.BUILTIN)
        val ranked = RelicPick(tables, RelicRules.BUILTIN, RelicStarRank::rank)
        for (star in 1..3) {
            val cards = (1..5).flatMap { color -> (1..5).map { family -> star * 10000 + color * 1000 + family } }
                .reversed().map { card(it) }
            assertEquals(plain.sortChoices(cards, ctx).choiceIds(), ranked.sortChoices(cards, ctx).choiceIds())
        }
    }

    @Test
    fun defaultNullKeepsOfficialCrossStarBehavior() {
        val rules = RelicRules(
            condPierce = listOf(Rule(Cond(Atom.Count(2, 2, Op.EQ, 0)), Target(1, 5))),
            star = listOf(Slot(3, 5)),
        )
        val plain = RelicPick(tables, rules)
        val cards = listOf(card(11005), card(33005))

        assertEquals(0, plain.pickCard(cards, ctx))
    }

    @Test
    fun strictStarRankOverridesOfficialCrossStarBands() {
        val pierceRules = RelicRules(
            condPierce = listOf(Rule(Cond(Atom.Count(2, 2, Op.EQ, 0)), Target(1, 5))),
            star = listOf(Slot(3, 5)),
        )
        val lowRules = RelicRules(
            star = listOf(Slot(1, 5)),
            low = listOf(Slot(3, 5)),
        )
        val cards = listOf(card(11005), card(33005))

        assertEquals(
            1,
            RelicPick(tables, pierceRules, RelicStarRank::rank).pickCard(cards, ctx),
        )
        assertEquals(
            1,
            RelicPick(tables, lowRules, RelicStarRank::rank).pickCard(cards, ctx),
        )
    }

    @Test
    fun specialAndUnknownRelicsStayLast() {
        val pick = RelicPick(tables, RelicRules.BUILTIN, RelicStarRank::rank)
        val cards = listOf(card(40001), card(11001), card(21001), card(99999))

        assertEquals(listOf(21001, 11001, 40001, 99999), pick.sortChoices(cards, ctx).choiceIds())
    }

    @Test
    fun shopSameStarOrderIsUnchanged() {
        val rules = RelicRules.BUILTIN
        val plain = RelicPick(tables, rules)
        val ranked = RelicPick(tables, rules, RelicStarRank::rank)
        val shop = ShopPlan(tables, relicRules = rules)
        for (star in 1..3) {
            val bucket = (1..5).flatMap { color -> (1..5).map { family -> star * 10000 + color * 1000 + family } }
                .reversed().map { card(it) }
            val expected = plain.sortSameStar(bucket, ctx).relicIds()
            assertEquals(expected, ranked.sortSameStar(bucket, ctx).relicIds())
            assertEquals(expected, shop.sortShopBucket(bucket, ctx).relicIds())
        }
    }

    private fun card(id: Int, choiceNum: Int? = null): JSONObject =
        JSONObject().put("rewardId", id).apply {
            if (choiceNum != null) put("choiceNum", choiceNum)
        }

    private fun List<Pair<Int, JSONObject>>.choiceIds(): List<Int> = map { it.second.optInt("rewardId") }
    private fun List<JSONObject>.relicIds(): List<Int> = map { it.optInt("rewardId") }
}
