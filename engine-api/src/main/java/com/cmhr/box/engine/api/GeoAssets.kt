package com.cmhr.box.engine.api

import kotlinx.coroutines.flow.StateFlow

data class GeoFile(val name: String, val bytes: Long, val modifiedAt: Long)

data class GeoState(
    val source: String,
    val files: List<GeoFile> = emptyList(),
    val downloading: String? = null,
    val failures: List<String>? = null,
    val unavailable: Boolean = false,
)

/** Only the built-in routing assets are exposed. */
interface GeoAssets {
    val sources: List<String>
    val state: StateFlow<GeoState>
    fun selectSource(source: String)
    fun updateAll()
}
