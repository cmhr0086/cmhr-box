package com.cmhr.box.ui

import android.Manifest
import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.cmhr.box.AppGraph
import com.cmhr.box.R
import com.cmhr.box.core.Announcement
import com.cmhr.box.core.AnnouncementResult
import com.cmhr.box.core.CmhrException
import com.cmhr.box.core.GeoReminder
import com.cmhr.box.core.NodeDisplay
import com.cmhr.box.core.SubscriptionStatus
import com.cmhr.box.core.UsageInfo
import com.cmhr.box.engine.api.EngineState
import com.cmhr.box.engine.api.Node
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import org.telegram.messenger.AndroidUtilities
import org.telegram.tgui.R as TR
import org.telegram.ui.ActionBar.ActionBar
import org.telegram.ui.ActionBar.AlertDialog
import org.telegram.ui.ActionBar.BaseFragment
import org.telegram.ui.ActionBar.DrawerLayoutContainer
import org.telegram.ui.ActionBar.MenuDrawable
import org.telegram.ui.ActionBar.Theme
import org.telegram.ui.ActionBar.ThemeDescription
import org.telegram.ui.Components.LayoutHelper
import org.telegram.ui.Components.RadialProgressView

/** Home keeps traffic, connection state, current node and announcements visible. */
class HomeFragment : BaseFragment() {

    private val engine get() = AppGraph.engine
    private val cmhr get() = AppGraph.cmhr

    private var scope: CoroutineScope? = null
    private var engineState: EngineState = EngineState.Stopped
    private var nodes: List<Node> = emptyList()
    private var selectedId: String? = null
    // The cached copy shows at once; the card keeps its place while the fresh one loads.
    private var announcement: Announcement? = AppGraph.cmhr.cachedAnnouncement()
    /** Outcome of the last fetch this session; null while the first one is in flight. */
    private var announcementResult: AnnouncementResult? = null
    private var announcementShown = false
    private var connecting = false
    private var accessJob: Job? = null
    private var announcementJob: Job? = null
    private var reminderJob: Job? = null
    private var connectJob: Job? = null
    private var timeoutJob: Job? = null
    private var stopWhenUp = false
    private var drawer: CmhrDrawer? = null

    // Views (createView may run again; state above survives it).
    private var button: ConnectButton? = null
    private var ring: RadialProgressView? = null
    private var title: TextView? = null
    private var subtitle: TextView? = null
    private var traffic: SummaryCard? = null
    private var nodeCard: SummaryCard? = null
    private var announcementCard: SummaryCard? = null
    override fun onFragmentCreate(): Boolean {
        // Reaching this screen is what ends the first-run flow, however it ended.
        cmhr.completeOnboarding()
        val newScope = MainScope()
        scope = newScope
        newScope.launch {
            engine.state.collect {
                engineState = it
                if (it !is EngineState.Starting) connecting = false
                if (it is EngineState.Running || it is EngineState.Error) timeoutJob?.cancel()
                // A stop sent while the daemon was still starting can be lost; repeat it once it is up.
                if (it is EngineState.Running && stopWhenUp) engine.stop()
                if (it is EngineState.Stopped || it is EngineState.Error) stopWhenUp = false
                render()
            }
        }
        newScope.launch {
            reload()
            if (cmhr.isActivated) refreshQuietly()
        }
        loadAnnouncement()
        return super.onFragmentCreate()
    }

    override fun onFragmentDestroy() {
        scope?.cancel()
        scope = null
        super.onFragmentDestroy()
    }

    override fun createView(context: Context): View {
        actionBar.setBackButtonDrawable(MenuDrawable())
        actionBar.setBackButtonContentDescription(context.getString(R.string.cmhr_menu))
        actionBar.setAllowOverlayTitle(true)
        actionBar.setTitle(context.getString(R.string.cmhr_app_name))
        actionBar.setActionBarMenuOnItemClick(object : ActionBar.ActionBarMenuOnItemClick() {
            override fun onItemClick(id: Int) {
                if (id == -1) drawerContainer()?.openDrawer(false)
            }
        })

        val root = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }

        // Upper part: the button, as large as the screen width allows, with status under it.
        val top = FrameLayout(context)
        val column = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
        }
        // As large as the width allows, but small enough that status and the card still fit below.
        val screenDp = AndroidUtilities.displaySize.y / AndroidUtilities.density
        val spareDp = screenDp - ActionBar.getCurrentActionBarHeight() / AndroidUtilities.density - 2 * (68 + 12) - (76 + 12) - 24 - 110
        val size = minOf(minOf(AndroidUtilities.displaySize.x, AndroidUtilities.displaySize.y) * 0.58f / AndroidUtilities.density, spareDp)
            .toInt().coerceIn(140, 280)
        val ringFrame = FrameLayout(context)
        ring = RadialProgressView(context).apply {
            setSize(AndroidUtilities.dp(size + 14f))
            setStrokeWidth(3f)
        }
        ringFrame.addView(ring, LayoutHelper.createFrame(size + 24, size + 24, Gravity.CENTER))
        button = ConnectButton(context).apply {
            setOnClickListener { onConnectClick() }
            background = Theme.createSelectorDrawable(Theme.getColor(Theme.key_listSelector), Theme.RIPPLE_MASK_CIRCLE_TO_BOUND_EDGE)
        }
        ringFrame.addView(button, LayoutHelper.createFrame(size, size, Gravity.CENTER))
        column.addView(ringFrame, LayoutHelper.createLinear(size + 24, size + 24))
        title = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 24f)
            typeface = AndroidUtilities.bold()
            gravity = Gravity.CENTER
        }
        column.addView(title, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, 0f, 18f, 0f, 0f))
        subtitle = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15f)
            gravity = Gravity.CENTER
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        }
        column.addView(subtitle, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 32f, 4f, 32f, 0f))
        top.addView(column, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT.toFloat(), Gravity.CENTER, 0f, 0f, 0f, 0f))
        top.minimumHeight = AndroidUtilities.dp(size + 120f)
        root.addView(top, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 1f))

        nodeCard = SummaryCard(context).apply {
            setOnClickListener { scope?.let { s -> showNodesSheet(s) { s.launch { reload() } } } }
        }
        root.addView(nodeCard, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 68, 16f, 0f, 16f, 0f))

        traffic = SummaryCard(context, showProgress = true).apply {
            setOnClickListener { presentFragment(SubscriptionFragment()) }
        }
        root.addView(traffic, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 76, 16f, 12f, 16f, 0f))

        // Announcement in its own card at the bottom; tap reads it in full.
        announcementCard = SummaryCard(context).apply {
            setOnClickListener {
                // Without a copy to show, a tap retries the fetch.
                announcement?.let { openAnnouncement(it) } ?: loadAnnouncement()
            }
        }
        root.addView(announcementCard, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 68, 16f, 12f, 16f, 0f))
        root.setPadding(0, 0, 0, AndroidUtilities.dp(24f))

        val scroll = ScrollView(context).apply {
            isFillViewport = true
            isVerticalScrollBarEnabled = false
            addView(root, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT.toFloat()))
        }
        fragmentView = scroll
        setUpDrawer(context)
        render()
        return scroll
    }

    override fun onResume() {
        super.onResume()
        drawerContainer()?.setAllowOpenDrawer(true, false)
        scope?.launch {
            reload()
            if (cmhr.refreshDue()) refreshQuietly()
        }
        loadAnnouncement()
        checkAccess()
        // Existing installations bypass the invite screen. Until acknowledgement the API
        // uses the legacy request without any installation data.
        val activity = parentActivity ?: return
        if (cmhr.isActivated && cmhr.subscriptionEnabled && !AppGraph.deviceNoticeShown && visibleDialog == null) {
            showDialog(AlertDialog.Builder(activity)
                .setTitle(activity.getString(R.string.cmhr_section_subscription))
                .setMessage(activity.getString(R.string.cmhr_device_notice))
                .setPositiveButton(activity.getString(R.string.cmhr_ok)) { _, _ -> AppGraph.deviceNoticeShown = true }
                .create())
        }
        scheduleGeoReminder()
    }

    // Allow the access check and unread announcement to take precedence.
    private fun scheduleGeoReminder() {
        reminderJob?.cancel()
        reminderJob = scope?.launch {
            delay(450)
            accessJob?.join()
            announcementJob?.join()
            AppGraph.geo.state.first { it.files.isNotEmpty() || it.unavailable }
            val activity = parentActivity ?: return@launch
            if (isPaused || parentLayout?.lastFragment !== this@HomeFragment ||
                (drawerContainer()?.drawerPosition ?: 0f) > 0f || visibleDialog != null) return@launch
            openUnreadAnnouncement()
            val geo = AppGraph.geo.state.value
            if (visibleDialog != null || geo.downloading != null || geo.unavailable) return@launch
            val prefs = activity.getSharedPreferences("geo_updates", Context.MODE_PRIVATE)
            val now = System.currentTimeMillis()
            if (!GeoReminder.due(now, geo.freshnessAt, prefs.getLong("shown", 0L))) return@launch
            val dialog = AlertDialog.Builder(activity)
                .setTopAnimation(TR.raw.chats_archive, 72, false, Theme.getColor(Theme.key_dialogTopBackground))
                .setTitle(activity.getString(R.string.cmhr_geo_reminder_title))
                .setMessage(activity.getString(R.string.cmhr_geo_reminder_message))
                .setPositiveButton(activity.getString(R.string.cmhr_geo_now)) { _, _ ->
                    presentFragment(GeoFilesFragment())
                    AppGraph.geo.updateAll()
                }
                .setNegativeButton(activity.getString(R.string.cmhr_geo_later), null)
                .create()
            if (showDialog(dialog) != null) prefs.edit().putLong("shown", now).apply()
        }
    }

    override fun onTransitionAnimationEnd(isOpen: Boolean, backward: Boolean) {
        super.onTransitionAnimationEnd(isOpen, backward)
        if (isOpen) {
            openUnreadAnnouncement()
            scheduleGeoReminder()
        }
    }

    override fun onDialogDismiss(dialog: Dialog?) {
        super.onDialogDismiss(dialog)
        // BaseFragment clears visibleDialog after this callback returns.
        fragmentView?.post {
            openUnreadAnnouncement()
            scheduleGeoReminder()
        }
    }

    override fun onPause() {
        reminderJob?.cancel()
        super.onPause()
        drawerContainer()?.apply {
            setAllowOpenDrawer(false, false)
            setAllowOpenDrawerBySwipe(true)
        }
    }

    // The root screen has nothing to go back to: an edge swipe opens the menu instead.
    override fun isSwipeBackEnabled(event: MotionEvent?): Boolean = false

    private fun drawerContainer(): DrawerLayoutContainer? = parentLayout?.drawerLayoutContainer

    private fun setUpDrawer(context: Context) {
        val container = drawerContainer() ?: return
        val menu = container.drawerLayout as? CmhrDrawer ?: CmhrDrawer(context).also { it.attachTo(container) }
        menu.onItemClick = { id ->
            container.closeDrawer(false)
            when (id) {
                DRAWER_BEHAVIOR -> presentFragment(ProxyBehaviorFragment())
                DRAWER_SUBSCRIPTION -> presentFragment(SubscriptionFragment())
                DRAWER_ABOUT -> presentFragment(AboutFragment())
            }
        }
        drawer = menu
        updateDrawer()
    }

    private fun updateDrawer() {
        val context = parentActivity ?: return
        val status = when {
            !cmhr.subscriptionEnabled -> context.getString(R.string.cmhr_state_not_configured)
            !cmhr.isActivated -> context.getString(R.string.cmhr_state_not_activated)
            else -> context.getString(R.string.cmhr_invite_status_active)
        }
        val items = buildList {
            add(CmhrDrawer.Item(DRAWER_CONNECT, R.drawable.cmhr_ic_plane, context.getString(R.string.cmhr_drawer_connect)))
            add(CmhrDrawer.Item(DRAWER_BEHAVIOR, TR.drawable.msg_settings, context.getString(R.string.cmhr_proxy_behavior)))
            if (cmhr.subscriptionEnabled) {
                add(CmhrDrawer.Item(DRAWER_SUBSCRIPTION, TR.drawable.msg_calendar2, context.getString(R.string.cmhr_section_subscription)))
            }
            add(CmhrDrawer.Item(DRAWER_ABOUT, TR.drawable.msg_info, context.getString(R.string.cmhr_section_about)))
        }
        drawer?.setContent(
            context.getString(R.string.cmhr_app_name), status,
            PlaneDrawable(context, Theme.getColor(Theme.key_chats_menuName), fill = 0.62f), items,
        )
    }

    private suspend fun reload() {
        nodes = engine.nodes()
        selectedId = engine.selectedNodeId()
        render()
    }

    /** A new or edited announcement opens once; the announcement card reopens it. */
    private fun loadAnnouncement() {
        if (announcementJob?.isActive == true) return
        announcementJob = scope?.launch {
            val result = cmhr.announcement()
            announcementResult = result
            // Failed only when there is no cached copy either; then keep whatever is on screen.
            val item = (result as? AnnouncementResult.Shown)?.item
            if (result !is AnnouncementResult.Failed) announcement = item
            render()
            openUnreadAnnouncement()
        }
    }

    /** Waits until this screen is on top with nothing else open; only one thing pops up at a time. */
    private fun openUnreadAnnouncement() {
        val item = announcement ?: return
        if (announcementShown || announcementResult == null || !cmhr.isUnread(item)) return
        if (isPaused || visibleDialog != null) return
        announcementShown = openAnnouncement(item, lock = true)
    }

    private fun openAnnouncement(item: Announcement, lock: Boolean = false): Boolean =
        showAnnouncementSheet(item, lock) {
            cmhr.markRead(item)
            render()
        }

    private fun checkAccess() {
        if (accessJob?.isActive == true) return
        accessJob = scope?.launch {
            val issue = cmhr.checkAppAccess() ?: return@launch
            if (engine.state.value is EngineState.Running) engine.stop()
            showAccessDialog(issue)
        }
    }

    private suspend fun refreshQuietly() {
        runCatching { cmhr.refresh() }
            .onSuccess { if (it is SubscriptionStatus.Removed) showRemovedDialog(it.reason) }
            .onFailure { if (it is CmhrException.AccessDenied) showAccessDialog(it.issue) }
        reload()
    }

    private fun onConnectClick() {
        when {
            !cmhr.subscriptionEnabled && nodes.isEmpty() -> Unit
            !cmhr.isActivated && cmhr.subscriptionEnabled -> presentFragment(InviteFragment.create(replace = false))
            connecting || engineState is EngineState.Starting -> cancelConnect()
            engineState is EngineState.Running -> scope?.launch { engine.stop() }
            else -> connect()
        }
    }

    private fun connect() {
        val activity = parentActivity ?: return
        if (connecting) return
        connecting = true
        stopWhenUp = false
        render()
        startTimeout()
        connectJob = scope?.launch {
            val ready = if (cmhr.isActivated) {
                runCatching { cmhr.ensureReadyForConnection() }
                    .onFailure { error ->
                        if (error is CmhrException.AccessDenied) showAccessDialog(error.issue)
                        else activity.toast(activity.describeError(error))
                    }
                    .getOrNull()
            } else {
                SubscriptionStatus.Ready(nodes.size, needsSelection = selectedId == null)
            }
            when {
                ready == null -> Unit
                ready is SubscriptionStatus.Removed -> showRemovedDialog(ready.reason)
                ready is SubscriptionStatus.Ready && ready.needsSelection -> scope?.let { s -> showNodesSheet(s) { s.launch { reload() } } }
                else -> {
                    requestNotifications(activity)
                    val prepare = engine.prepareIntent(activity)
                    if (prepare != null) {
                        // The system VPN prompt waits on the user; the timeout restarts after it.
                        timeoutJob?.cancel()
                        startActivityForResult(prepare, REQUEST_VPN)
                    } else {
                        engine.start()
                    }
                    return@launch
                }
            }
            timeoutJob?.cancel()
            connecting = false
            reload()
        }
    }

    /** Gives up when the tunnel is not up [CONNECT_TIMEOUT_MS] after the tap. */
    private fun startTimeout() {
        timeoutJob?.cancel()
        timeoutJob = scope?.launch {
            delay(CONNECT_TIMEOUT_MS)
            if (engineState is EngineState.Running) return@launch
            cancelConnect()
            parentActivity?.let { it.toast(it.getString(R.string.cmhr_connect_timeout)) }
        }
    }

    /** A tap while connecting, or the timeout: drop the pending work and stop the engine. */
    private fun cancelConnect() {
        timeoutJob?.cancel()
        connectJob?.cancel()
        connecting = false
        stopWhenUp = true
        render()
        scope?.launch { engine.stop() }
    }

    override fun onActivityResultFragment(requestCode: Int, resultCode: Int, data: Intent?) {
        if (requestCode != REQUEST_VPN) return
        if (resultCode == Activity.RESULT_OK) {
            startTimeout()
            scope?.launch { engine.start() }
        } else {
            connecting = false
            render()
            parentActivity?.let { it.toast(it.getString(R.string.cmhr_vpn_denied)) }
        }
    }

    private fun requestNotifications(activity: Activity) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            activity.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            activity.requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQUEST_NOTIFICATIONS)
        }
    }

    private fun heroState(context: Context): HeroState {
        val nodeName = nodes.firstOrNull { it.id == selectedId }?.let { NodeDisplay.name(it.name, it.name, nodes.map { n -> n.name }) }.orEmpty()
        return when {
            !cmhr.subscriptionEnabled && nodes.isEmpty() -> HeroState(
                context.getString(R.string.cmhr_state_not_configured),
                context.getString(R.string.cmhr_not_configured_hint),
                Theme.key_windowBackgroundWhiteGrayIcon, busy = false, filled = false, enabled = false,
            )
            !cmhr.isActivated && cmhr.subscriptionEnabled -> HeroState(
                context.getString(R.string.cmhr_state_not_activated),
                context.getString(R.string.cmhr_tap_to_activate),
                Theme.key_featuredStickers_addButton, busy = false, filled = false,
            )
            engineState is EngineState.Running -> HeroState(
                context.getString(R.string.cmhr_state_running),
                nodeName.ifEmpty { context.getString(R.string.cmhr_tap_to_disconnect) },
                Theme.key_windowBackgroundWhiteGreenText2, busy = false, filled = true,
            )
            engineState is EngineState.Starting || connecting -> HeroState(
                context.getString(R.string.cmhr_state_starting), context.getString(R.string.cmhr_tap_to_cancel),
                Theme.key_featuredStickers_addButton, busy = true, filled = true,
            )
            engineState is EngineState.Error -> HeroState(
                context.getString(R.string.cmhr_state_error),
                (engineState as EngineState.Error).message,
                Theme.key_text_RedBold, busy = false, filled = false,
            )
            else -> HeroState(
                context.getString(R.string.cmhr_state_stopped),
                context.getString(R.string.cmhr_tap_to_connect),
                Theme.key_featuredStickers_addButton, busy = false, filled = false,
            )
        }
    }

    /** Pushes state into the views; safe before createView and after it reran. */
    private fun render() {
        val context = parentActivity ?: return
        updateDrawer()
        val state = heroState(context)
        val accent = Theme.getColor(state.accentKey)
        fragmentView?.setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundWhite))
        button?.apply {
            this.accent = accent
            filled = state.filled
            isEnabled = state.enabled
            contentDescription = "${state.title}, ${state.subtitle}"
            invalidate()
        }
        ring?.apply {
            setProgressColor(accent)
            visibility = if (state.busy) View.VISIBLE else View.INVISIBLE
        }
        title?.apply {
            text = state.title
            setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText))
        }
        subtitle?.apply {
            text = state.subtitle
            setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteGrayText2))
        }

        val item = announcement
        announcementCard?.apply {
            // Always laid out when the service is configured, so loading never shifts the page.
            visibility = if (cmhr.announcementEnabled) View.VISIBLE else View.GONE
            isEnabled = item != null || announcementResult == AnnouncementResult.Failed
            bind(
                context.getString(R.string.cmhr_section_announcement),
                when {
                    item != null -> item.title.ifBlank { item.content.trim().lineSequence().firstOrNull { it.isNotBlank() }.orEmpty() }
                    announcementResult == AnnouncementResult.None -> context.getString(R.string.cmhr_no_announcement)
                    announcementResult == AnnouncementResult.Failed -> context.getString(R.string.cmhr_announcement_failed)
                    else -> context.getString(R.string.cmhr_loading)
                },
                if (item != null && cmhr.isUnread(item)) context.getString(R.string.cmhr_unread) else "",
                Theme.key_windowBackgroundWhiteBlueText4,
            )
        }

        val hasNodes = cmhr.isActivated || nodes.isNotEmpty()
        traffic?.apply {
            val usage = if (cmhr.isActivated) cmhr.usage() else UsageInfo()
            val value = usage.trafficText(context)
            contentDescription = context.getString(R.string.cmhr_section_subscription) + " · " + value
            bindTraffic(context.getString(R.string.cmhr_traffic_summary), value, usage.usageFraction?.toFloat() ?: 0f, usage.warn)
        }
        val selected = nodes.firstOrNull { it.id == selectedId }
        nodeCard?.apply {
            visibility = if (hasNodes) View.VISIBLE else View.GONE
            bind(
                context.getString(R.string.cmhr_current_node),
                selected?.let { NodeDisplay.name(it.name, it.name, nodes.map { n -> n.name }) }
                    ?: context.getString(R.string.cmhr_node_unselected),
                context.delayText(selected?.delayMs), delayColorKey(selected?.delayMs),
            )
        }
    }

    override fun getThemeDescriptions(): ArrayList<ThemeDescription> {
        val recolor = object : ThemeDescription.ThemeDescriptionDelegate {
            override fun didSetColor() {
                render()
                drawer?.applyColors()
            }
        }
        return arrayListOf(
            ThemeDescription(actionBar, ThemeDescription.FLAG_BACKGROUND, null, null, null, null, Theme.key_actionBarDefault),
            ThemeDescription(actionBar, ThemeDescription.FLAG_AB_ITEMSCOLOR, null, null, null, null, Theme.key_actionBarDefaultIcon),
            ThemeDescription(actionBar, ThemeDescription.FLAG_AB_TITLECOLOR, null, null, null, null, Theme.key_actionBarDefaultTitle),
            ThemeDescription(actionBar, ThemeDescription.FLAG_AB_SELECTORCOLOR, null, null, null, null, Theme.key_actionBarDefaultSelector),
            ThemeDescription(null, 0, null, null, null, recolor, Theme.key_windowBackgroundWhite),
            ThemeDescription(null, 0, null, null, null, recolor, Theme.key_chats_menuBackground),
        )
    }

    private companion object {
        const val DRAWER_BEHAVIOR = 4
        const val DRAWER_CONNECT = 1
        const val DRAWER_SUBSCRIPTION = 2
        const val DRAWER_ABOUT = 3
        const val REQUEST_VPN = 1001
        const val REQUEST_NOTIFICATIONS = 1002
        const val CONNECT_TIMEOUT_MS = 10_000L
    }
}
