package com.lmj.labyrinthauto.logic.relic

/** 遗物三选一的星级优先级：数值越小越优先。 */
object RelicStarRank {
    fun rank(star: Int): Int = when (star) {
        2 -> 0
        3 -> 1
        1 -> 2
        else -> 3
    }
}
