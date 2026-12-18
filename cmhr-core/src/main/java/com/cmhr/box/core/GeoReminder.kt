package com.cmhr.box.core

object GeoReminder {
    private const val DAY = 24L * 60 * 60 * 1000

    fun due(now: Long, freshnessAt: Long, lastShown: Long): Boolean =
        freshnessAt > 0L && now - freshnessAt >= 3 * DAY &&
            (lastShown <= 0L || lastShown > now || now - lastShown >= DAY)
}
