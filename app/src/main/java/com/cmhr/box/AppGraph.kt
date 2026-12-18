package com.cmhr.box

import android.app.Application
import android.os.Build
import com.cmhr.box.core.CmhrApi
import com.cmhr.box.core.CmhrConfig
import com.cmhr.box.core.CmhrService
import com.cmhr.box.core.Installation
import com.cmhr.box.core.SharedPreferencesCmhrStore
import com.cmhr.box.engine.api.GeoAssets
import com.cmhr.box.engine.api.ProxyEngine
import com.cmhr.box.engine.v2rayng.V2rayNgEngine
import java.io.File
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/** Manual DI. The only place in :app that references engine-v2rayng. */
object AppGraph {
    private lateinit var app: Application

    fun init(app: Application) {
        this.app = app
    }

    /** For short work that must finish after the screen that started it is gone. */
    val applicationScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    /** Main process only: the engine listens for daemon broadcasts there. */
    private val adapter by lazy { V2rayNgEngine(app, BuildConfig.CMHR_GEO_MIRROR) }
    val engine: ProxyEngine get() = adapter
    val geo: GeoAssets get() = adapter.geo

    private val notices by lazy { app.getSharedPreferences("device_notice", 0) }
    var deviceNoticeShown: Boolean
        get() = notices.getBoolean("shown", false)
        set(value) { notices.edit().putBoolean("shown", value).apply() }

    // Evaluated on the API's IO dispatcher. No hardware identifiers or backup/restore.
    private val installation by lazy {
        runCatching {
            val file = File(app.noBackupFilesDir, "installation-id")
            val id = if (file.exists()) UUID.fromString(file.readText()) else UUID.randomUUID().also {
                file.writeText(it.toString())
            }
            Installation(id.toString(), Build.MODEL, Build.VERSION.RELEASE, BuildConfig.VERSION_NAME)
        }.getOrNull()
    }

    val cmhr: CmhrService by lazy {
        CmhrService(
            CmhrConfig(
                subscriptionEndpoint = BuildConfig.CMHR_SUBSCRIPTION_ENDPOINT,
                announcementEndpoint = BuildConfig.CMHR_ANNOUNCEMENT_ENDPOINT,
                appControlEndpoint = BuildConfig.CMHR_APP_CONTROL_ENDPOINT,
                versionCode = BuildConfig.VERSION_CODE,
                defaultUpdateUrl = BuildConfig.CMHR_DEFAULT_UPDATE_URL,
            ),
            CmhrApi(BuildConfig.VERSION_CODE) { if (deviceNoticeShown) installation else null },
            SharedPreferencesCmhrStore(app),
            engine,
        )
    }
}
