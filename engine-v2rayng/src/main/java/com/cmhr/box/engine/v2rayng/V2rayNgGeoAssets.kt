package com.cmhr.box.engine.v2rayng

import android.content.Context
import com.cmhr.box.engine.api.GeoAssets
import com.cmhr.box.engine.api.GeoFile
import com.cmhr.box.engine.api.GeoState
import com.v2ray.ang.AppConfig
import com.v2ray.ang.dto.UrlContentRequest
import com.v2ray.ang.handler.MmkvManager
import com.v2ray.ang.handler.SettingsManager
import com.v2ray.ang.util.HttpUtil
import com.v2ray.ang.util.Utils
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.File

/** Uses the engine's IO scope so leaving the page never interrupts a file replacement. */
internal class V2rayNgGeoAssets(
    private val context: Context,
    private val ready: Deferred<Unit>,
    private val scope: CoroutineScope,
    private val mirror: String,
) : GeoAssets {
    override val sources = AppConfig.GEO_FILES_SOURCES.toList()
    private val names = listOf(AppConfig.GEOSITE_DAT, AppConfig.GEOIP_DAT, AppConfig.GEOIP_ONLY_CN_PRIVATE_DAT)
    private val directory by lazy { File(Utils.userAssetPath(context).also { check(it.isNotBlank()) }) }
    private val history by lazy { context.getSharedPreferences("geo_updates", Context.MODE_PRIVATE) }
    private val current = MutableStateFlow(GeoState(
        MmkvManager.decodeSettingsString(AppConfig.PREF_GEO_FILES_SOURCES)?.takeIf { it in sources } ?: sources.first()
    ))
    override val state = current.asStateFlow()

    init {
        scope.launch {
            try {
                ready.await()
                val files = metadata()
                // Freeze the initial baseline so a partial download cannot reset the reminder.
                val now = System.currentTimeMillis()
                val baseline = history.getLong("freshness", 0L).takeIf { it in 1..now } ?: run {
                    val oldest = files.map { it.modifiedAt }.filter { it in 1..now }.minOrNull() ?: now
                    history.edit().putLong("freshness", oldest).apply()
                    oldest
                }
                current.value = current.value.copy(files = files, freshnessAt = baseline)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                current.value = current.value.copy(unavailable = true)
            }
        }
    }

    private fun metadata() = names.map { name ->
        val file = File(directory, name)
        GeoFile(name, file.length(), file.lastModified())
    }

    override fun selectSource(source: String) {
        val previous = current.value
        if (source !in sources || previous.downloading != null || previous.files.isEmpty()) return
        MmkvManager.encodeSettings(AppConfig.PREF_GEO_FILES_SOURCES, source)
        current.value = previous.copy(source = source, failures = null)
    }

    override fun updateAll() {
        val previous = current.value
        if (previous.downloading != null || previous.files.isEmpty()) return
        if (!current.compareAndSet(previous, previous.copy(downloading = names.first(), failures = null, unavailable = false))) return
        scope.launch {
            val failures = mutableListOf<String>()
            try {
                for (name in names) {
                    current.value = current.value.copy(downloading = name)
                    if (!download(name, previous.source)) failures += name
                    current.value = current.value.copy(files = metadata())
                }
                val updated = if (failures.isEmpty()) {
                    System.currentTimeMillis().also { history.edit().putLong("freshness", it).apply() }
                } else previous.freshnessAt
                current.value = current.value.copy(downloading = null, failures = failures.toList(), freshnessAt = updated)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                current.value = current.value.copy(downloading = null, unavailable = true)
            }
        }
    }

    private fun download(name: String, source: String): Boolean {
        val target = File(directory, name)
        val common = name == AppConfig.GEOIP_ONLY_CN_PRIVATE_DAT
        val id = if (common) "common" else source.substringBefore('/').lowercase()
        if (mirror.isNotBlank() && installGeoFile(target) { temp ->
                downloadMirror("${mirror.trimEnd('/')}/geo/$id/$name", temp)
            }) {
            android.util.Log.i("CmhrGeo", "Verified mirror file: $name")
            return true
        }
        val repo = if (common) "Loyalsoldier/geoip" else source
        val urls = listOf(
            if (common) AppConfig.GEOIP_ONLY_CN_PRIVATE_URL
            else if (id == "runetfreedom") "https://raw.githubusercontent.com/$repo/release/$name"
            else String.format(AppConfig.GITHUB_DOWNLOAD_URL, source) + "/" + name,
            "https://cdn.jsdelivr.net/gh/$repo@release/$name"
        )
        val ports = listOf(SettingsManager.getHttpPort(), 0).distinct()
        return urls.any { url ->
            ports.any { port ->
                installGeoFile(target) { temp ->
                    HttpUtil.downloadToFile(UrlContentRequest(
                        url = url, timeout = 15000, httpPort = port,
                        proxyUsername = SettingsManager.getSocksUsername(),
                        proxyPassword = SettingsManager.getSocksPassword(),
                    ), temp)
                }
            }
        }
    }
}
