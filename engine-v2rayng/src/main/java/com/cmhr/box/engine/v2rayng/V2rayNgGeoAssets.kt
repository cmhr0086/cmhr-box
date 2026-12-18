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
) : GeoAssets {
    override val sources = AppConfig.GEO_FILES_SOURCES.toList()
    private val names = listOf(AppConfig.GEOSITE_DAT, AppConfig.GEOIP_DAT, AppConfig.GEOIP_ONLY_CN_PRIVATE_DAT)
    private val directory by lazy { File(Utils.userAssetPath(context).also { check(it.isNotBlank()) }) }
    private val current = MutableStateFlow(GeoState(
        MmkvManager.decodeSettingsString(AppConfig.PREF_GEO_FILES_SOURCES)?.takeIf { it in sources } ?: sources.first()
    ))
    override val state = current.asStateFlow()

    init {
        scope.launch {
            try {
                ready.await()
                current.value = current.value.copy(files = metadata())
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
        if (!current.compareAndSet(previous, previous.copy(downloading = names.first(), failures = null))) return
        scope.launch {
            val failures = mutableListOf<String>()
            try {
                for (name in names) {
                    current.value = current.value.copy(downloading = name)
                    if (!download(name, previous.source)) failures += name
                    current.value = current.value.copy(files = metadata())
                }
                current.value = current.value.copy(downloading = null, failures = failures.toList())
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                current.value = current.value.copy(downloading = null, unavailable = true)
            }
        }
    }

    private fun download(name: String, source: String): Boolean {
        val url = if (name == AppConfig.GEOIP_ONLY_CN_PRIVATE_DAT) AppConfig.GEOIP_ONLY_CN_PRIVATE_URL
            else String.format(AppConfig.GITHUB_DOWNLOAD_URL, source) + "/" + name
        return listOf(SettingsManager.getHttpPort(), 0).distinct().any { port ->
            installGeoFile(File(directory, name)) { temp ->
                HttpUtil.downloadToFile(UrlContentRequest(
                    url = url, timeout = 15000, httpPort = port,
                    proxyUsername = SettingsManager.getSocksUsername(),
                    proxyPassword = SettingsManager.getSocksPassword(),
                ), temp)
            }
        }
    }
}
