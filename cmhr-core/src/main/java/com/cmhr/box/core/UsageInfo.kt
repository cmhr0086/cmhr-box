package com.cmhr.box.core

/** Parsed `subscription-userinfo` header (`upload=; download=; total=; expire=`), seconds for expire. */
data class UsageInfo(
    val upload: Long = 0L,
    val download: Long = 0L,
    val total: Long = 0L,
    val expire: Long = 0L,
    val expiryKnown: Boolean = false,
    val usedKnown: Boolean = upload > 0 || download > 0,
) {
    val used: Long get() = if (upload > Long.MAX_VALUE - download) Long.MAX_VALUE else upload + download
    val displayedUsed: Long? get() = used.takeIf { usedKnown }
    val displayedTotal: Long? get() = total.takeIf { it > 0L }
    val usageFraction: Double? get() = if (usedKnown && total > 0L) (used.toDouble() / total).coerceIn(0.0, 1.0) else null
    val warn: Boolean get() = (usageFraction ?: 0.0) >= 0.9
    val remaining: Long get() = total - used

    fun isExpired(nowSeconds: Long = System.currentTimeMillis() / 1000): Boolean =
        expire > 0L && expire <= nowSeconds

    val isExhausted: Boolean
        get() = total > 0L && used >= total

    companion object {
        /** Ported from 1.x PrivateSubscriptionManager.parseUsageInfo, including expiryKnown. */
        fun parse(subscriptionUserinfo: String?): UsageInfo {
            if (subscriptionUserinfo.isNullOrBlank()) return UsageInfo()

            val expiryField = "(?:^|;)\\s*expire\\s*=\\s*([^;]*)".toRegex()
                .find(subscriptionUserinfo)
            val expiry = expiryField?.groupValues?.get(1)?.trim()?.toLongOrNull()
            val knownStats = "(?:^|;)\\s*(?:upload|download|total)=[0-9]+".toRegex()
                .containsMatchIn(subscriptionUserinfo)

            fun get(key: String): Long? {
                return "(?:^|;)\\s*$key\\s*=\\s*([0-9]+)\\s*(?=;|$)".toRegex().find(subscriptionUserinfo)
                    ?.groupValues
                    ?.getOrNull(1)
                    ?.toLongOrNull()
            }

            val up = get("upload")
            val down = get("download")
            return UsageInfo(
                upload = up ?: 0L,
                download = down ?: 0L,
                total = get("total") ?: 0L,
                usedKnown = up != null || down != null,
                expire = expiry ?: 0L,
                expiryKnown = if (expiryField != null) expiry != null && expiry >= -1L else knownStats,
            )
        }
    }
}
