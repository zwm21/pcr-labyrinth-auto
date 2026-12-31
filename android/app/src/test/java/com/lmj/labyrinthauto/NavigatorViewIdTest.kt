package com.lmj.labyrinthauto

import com.lmj.labyrinthauto.logic.Navigator
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [Navigator.applyViewIdMap] 单元测试：确保 12.6.1 默认枚举与运行时动态同步都能正确工作。
 */
class NavigatorViewIdTest {

    @After
    fun restoreDefaults1261() {
        Navigator.applyViewIdMap(
            JSONObject()
                .put("NONE", 0)
                .put("SPLASH", 1)
                .put("TITLE", 2)
                .put("HOME", 5)
                .put("QUEST_TOP", 20)
                .put("BATTLE", 29)
                .put("STORY_TOP", 47)
                .put("MENU", 77)
                .put("NEW_CHARACTER_INTRODUCTION", 104)
                .put("SEVEN_LIMITED_MISSION", 254)
                .put("LISTORY", 259)
                .put("LABYRINTH_TOP", 260)
                .put("LABYRINTH_REWARD_LIST", 261)
                .put("LABYRINTH_REINFORCEMENT", 262)
                .put("LABYRINTH_PICTURE_BOOK", 263)
                .put("LABYRINTH_GUILD_SETTING", 264)
                .put("LABYRINTH_MAP", 265)
                .put("LABYRINTH_COIN_SHOP", 266)
                .put("LIMITED_MISSION", 267),
        )
    }

    @Test
    fun defaultsMatch1261() {
        restoreDefaults1261()
        assertEquals(260, Navigator.TARGET_VIEW)
        assertEquals(264, Navigator.LAB_GUILD_SETTING)
        assertEquals(265, Navigator.DONE_VIEW)
        assertEquals("LABYRINTH_TOP(260)", Navigator.viewLabel(260))
        assertEquals("LABYRINTH_MAP(265)", Navigator.viewLabel(265))
        assertFalse(Navigator.isLabyrinthView(260))
        assertTrue(Navigator.isLabyrinthView(261))
        assertTrue(Navigator.isLabyrinthView(264))
        assertTrue(Navigator.isLabyrinthView(265))
        assertTrue(Navigator.isLabyrinthView(266))
        assertFalse(Navigator.isLabyrinthView(267))
    }

    @Test
    fun applyViewIdMapHandlesLegacyAndFutureShifts() {
        // 模拟旧版本（259..265）
        Navigator.applyViewIdMap(
            JSONObject()
                .put("LABYRINTH_TOP", 259)
                .put("LABYRINTH_REWARD_LIST", 260)
                .put("LABYRINTH_REINFORCEMENT", 261)
                .put("LABYRINTH_PICTURE_BOOK", 262)
                .put("LABYRINTH_GUILD_SETTING", 263)
                .put("LABYRINTH_MAP", 264)
                .put("LABYRINTH_COIN_SHOP", 265),
        )
        assertEquals(259, Navigator.TARGET_VIEW)
        assertEquals(263, Navigator.LAB_GUILD_SETTING)
        assertEquals(264, Navigator.DONE_VIEW)
        assertFalse(Navigator.isLabyrinthView(259))
        assertTrue(Navigator.isLabyrinthView(264))
        assertEquals("LABYRINTH_TOP(259)", Navigator.viewLabel(259))

        // 模拟未来再 +1（261..267）
        Navigator.applyViewIdMap(
            JSONObject()
                .put("LABYRINTH_TOP", 261)
                .put("LABYRINTH_REWARD_LIST", 262)
                .put("LABYRINTH_REINFORCEMENT", 263)
                .put("LABYRINTH_PICTURE_BOOK", 264)
                .put("LABYRINTH_GUILD_SETTING", 265)
                .put("LABYRINTH_MAP", 266)
                .put("LABYRINTH_COIN_SHOP", 267),
        )
        assertEquals(261, Navigator.TARGET_VIEW)
        assertEquals(265, Navigator.LAB_GUILD_SETTING)
        assertEquals(266, Navigator.DONE_VIEW)
        assertFalse(Navigator.isLabyrinthView(261))
        assertTrue(Navigator.isLabyrinthView(262))
        assertTrue(Navigator.isLabyrinthView(266))
        assertTrue(Navigator.isLabyrinthView(267))
    }

    @Test
    fun emptyMapKeepsCurrentValues() {
        restoreDefaults1261()
        val msg = Navigator.applyViewIdMap(JSONObject())
        assertTrue(msg.contains("保留默认"))
        assertEquals(260, Navigator.TARGET_VIEW)
        assertEquals(265, Navigator.DONE_VIEW)
    }
}
