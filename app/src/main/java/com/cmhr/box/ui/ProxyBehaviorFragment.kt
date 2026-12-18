package com.cmhr.box.ui

import android.content.Context
import android.view.View
import android.widget.LinearLayout
import com.cmhr.box.AppGraph
import com.cmhr.box.R
import com.cmhr.box.engine.api.GeoState
import com.cmhr.box.engine.api.PerAppMode
import com.cmhr.box.engine.api.RoutingMode
import kotlinx.coroutines.launch
import org.telegram.ui.ActionBar.BottomSheet
import org.telegram.ui.ActionBar.Theme
import org.telegram.ui.Components.LayoutHelper
import org.telegram.tgui.R as TR
import java.text.DateFormat
import java.util.Date

class ProxyBehaviorFragment : ListFragment() {
    private val engine get() = AppGraph.engine
    private var routing: RoutingMode? = null
    private var perApp: PerAppMode? = null

    override fun title(context: Context) = context.getString(R.string.cmhr_proxy_behavior)

    override fun onResume() {
        super.onResume()
        scope?.launch {
            routing = engine.routingMode()
            perApp = engine.perAppProxy().mode
            updateRows()
        }
    }

    override fun fillRows(rows: MutableList<Row>) {
        val c = parentActivity ?: return
        rows += Row.Shadow
        rows += Row.Text(ROUTING, c.getString(R.string.cmhr_routing), routing?.let { c.getString(it.title()) },
            TR.drawable.msg_language, clickable = routing != null)
        rows += Row.Text(APPS, c.getString(R.string.cmhr_per_app), perApp?.let { c.getString(it.title()) }, TR.drawable.msg_folders)
        rows += Row.Text(GEO, c.getString(R.string.cmhr_geo_update), icon = TR.drawable.msg_retry)
        rows += Row.Shadow
    }

    override fun onRowClick(row: Row, view: View) {
        when (row.id) {
            ROUTING -> showRoutingSheet(routing ?: return) { mode ->
                routing = mode
                updateRows()
                AppGraph.applicationScope.launch { engine.setRoutingMode(mode) }
            }
            APPS -> presentFragment(PerAppFragment())
            GEO -> presentFragment(GeoFilesFragment())
        }
    }

    private companion object {
        const val ROUTING = 1
        const val APPS = 2
        const val GEO = 3
    }
}

class GeoFilesFragment : ListFragment() {
    private val geo get() = AppGraph.geo
    private var state: GeoState? = null

    override fun title(context: Context) = context.getString(R.string.cmhr_geo_update)

    override fun onFragmentCreate(): Boolean {
        val created = super.onFragmentCreate()
        scope?.launch {
            geo.state.collect {
                state = it
                updateRows()
            }
        }
        return created
    }

    override fun fillRows(rows: MutableList<Row>) {
        val c = parentActivity ?: return
        val current = state ?: return
        val ready = current.files.isNotEmpty() && current.downloading == null
        rows += Row.Shadow
        rows += Row.Text(SOURCE, c.getString(R.string.cmhr_geo_source), current.source.substringBefore('/'), clickable = ready)
        rows += Row.Info(c.getString(R.string.cmhr_geo_hint))
        val date = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)
        current.files.forEach { file ->
            val details = if (file.bytes > 0) formatBytes(file.bytes) + " · " + date.format(Date(file.modifiedAt))
                else c.getString(R.string.cmhr_geo_missing)
            rows += Row.Detail(file.name, details)
        }
        rows += Row.Shadow
        rows += Row.Text(UPDATE, c.getString(R.string.cmhr_geo_download), icon = TR.drawable.msg_retry,
            textKey = if (ready) Theme.key_windowBackgroundWhiteBlueText4 else Theme.key_windowBackgroundWhiteGrayText2,
            clickable = ready)
        val failures = current.failures
        val status = when {
            current.downloading != null -> c.getString(R.string.cmhr_geo_downloading, current.downloading)
            current.unavailable -> c.getString(R.string.cmhr_operation_failed)
            failures != null -> c.getString(R.string.cmhr_geo_result, current.files.size - failures.size, current.files.size) +
                if (failures.isEmpty()) "" else "\n" + c.getString(R.string.cmhr_geo_fail, failures.joinToString(", "))
            else -> null
        }
        rows += if (status == null) Row.Shadow else Row.Info(status)
    }

    override fun onRowClick(row: Row, view: View) {
        when (row.id) {
            UPDATE -> geo.updateAll()
            SOURCE -> {
                val c = parentActivity ?: return
                val sheet = BottomSheet(c, false)
                val root = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }
                geo.sources.forEachIndexed { index, source ->
                    val cell = NodeCell(c)
                    cell.bind(source.substringBefore('/'), source.substringAfter('/'), "",
                        Theme.key_windowBackgroundWhiteGrayText2, source == state?.source, index < geo.sources.lastIndex)
                    cell.background = Theme.getSelectorDrawable(false)
                    cell.setOnClickListener {
                        geo.selectSource(source)
                        sheet.dismiss()
                    }
                    root.addView(cell, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 62))
                }
                sheet.setCustomView(root)
                showDialog(sheet)
            }
        }
    }

    private companion object {
        const val SOURCE = 1
        const val UPDATE = 2
    }
}
