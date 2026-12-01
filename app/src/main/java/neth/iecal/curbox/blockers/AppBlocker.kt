package neth.iecal.curbox.blockers

import android.app.PendingIntent
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import android.view.inputmethod.InputMethodManager
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import com.google.gson.Gson
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import neth.iecal.curbox.Constants
import neth.iecal.curbox.R
import neth.iecal.curbox.data.models.AppBlockerWarningScreenConfig
import neth.iecal.curbox.data.models.AppGroupConfig
import neth.iecal.curbox.data.models.AppUsageConfig
import neth.iecal.curbox.data.models.upgradeLegacyAppGroupConfigs
import neth.iecal.curbox.guardian.enforcement.ActiveGrant
import neth.iecal.curbox.guardian.enforcement.GuardianActionReceiver
import neth.iecal.curbox.guardian.enforcement.GuardianEnforcementBridge
import neth.iecal.curbox.guardian.enforcement.GuardianShieldOverlay
import neth.iecal.curbox.guardian.enforcement.InterceptDecision
import neth.iecal.curbox.guardian.focus.ActiveFocusSession
import neth.iecal.curbox.guardian.focus.GuardianFocusManager
import neth.iecal.curbox.guardian.ui.GuardianFocusLockActivity
import neth.iecal.curbox.guardian.ui.GuardianGateActivity
import neth.iecal.curbox.services.BaseBlockingService
import neth.iecal.curbox.ui.activity.WarningActivity
import neth.iecal.curbox.utils.AppSuspendHelper
import neth.iecal.curbox.utils.FocusModeSoundPlayer
import neth.iecal.curbox.utils.ShizukuRunner
import neth.iecal.curbox.utils.TimerNotification
import neth.iecal.curbox.utils.UsageStatsHelper
import neth.iecal.curbox.utils.activeWindow
import neth.iecal.curbox.utils.getCurrentKeyboardPackageName
import neth.iecal.curbox.utils.getDefaultLauncherPackageName
import neth.iecal.curbox.utils.nextChangeAfter
import java.util.Calendar
import java.util.concurrent.ConcurrentHashMap

class AppBlocker : BaseBlocker() {

    companion object {
        private const val TIMER_NOTIFICATION_ID = 1001
        private const val FOCUS_TIMER_NOTIFICATION_ID = 1002
        /**
         * Refreshes information about warning screen, cheat hours and blocked app list
         */
        const val INTENT_ACTION_REFRESH_APP_BLOCKER = "neth.iecal.curbox.refresh.appblocker"

        /**
         * Add cooldown to an app group.
         * This broadcast should always be sent together with the following keys:
         * selected_time: Long -> Duration of cooldown in millis
         * result_id : String -> ID of the app group to be put into cooldown
         */
        const val INTENT_ACTION_REFRESH_APP_BLOCKER_COOLDOWN = "neth.iecal.curbox.refresh.appblocker.cooldown"
        const val INTENT_ACTION_WARNING_SCREEN_VISIBILITY =
            "neth.iecal.curbox.appblocker.warning_screen_visibility"
        const val EXTRA_WARNING_SCREEN_VISIBLE = "warning_screen_visible"
        private const val TARGET_EVENTS_MASK =
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED or
                AccessibilityEvent.TYPE_VIEW_CLICKED
    }

    private lateinit var prefs: SharedPreferences

    /**
     * Stores which blocked groups have been allowed by the user and until when.
     * group-id -> end-time-in-real-time-millis
     */
    private var cooldownGroupsList = ConcurrentHashMap<String, Long>()

    private data class AppGroupEntry(
        val groupId: String,
        val config: AppGroupConfig,
        val groupPackages: List<String>,
        val warningConfig: AppBlockerWarningScreenConfig
    )

    private val blockedAppsList = ConcurrentHashMap<String, MutableList<AppGroupEntry>>()
    // Holds the warning config last shown per group, used for the cooldown intent's default duration.
    private val appBlockerWarningScrnConfgs = ConcurrentHashMap<String, AppBlockerWarningScreenConfig>()

    private lateinit var usageStats : UsageStatsHelper
    private var lastPackage = ""
    private lateinit var service: BaseBlockingService
    private val ioScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private var settingsJob: Job? = null
    private var watchdogJob: Job? = null
    private var lastGuardianGatePackage = ""
    private var lastPreLaunchGatePackage = ""
    private var lastGuardianGateUptimeMs = 0L
    private var lastPreLaunchGateUptimeMs = 0L
    private var lastFocusLockUptimeMs = 0L
    private var lastPreLaunchFocusUptimeMs = 0L
    private var defaultLauncherPackage: String? = null
    @Volatile
    private var launcherLabelToPackages: Map<String, List<String>> = emptyMap()

    @Volatile
    var onObservedForegroundPackage: ((String) -> Unit)? = null


    // responsible to trigger a recheck for what app user is currently using even when no event is received. Used in putting the usage recheck logic into
    // cooldown for an app and later when the cooldown duration is over, trigger a recheck
    private val handler = Handler(Looper.getMainLooper())

    private val activeRunnables = ConcurrentHashMap<String, Runnable>()

    private lateinit var notificationManager: TimerNotification
    private lateinit var focusTimerNotification: TimerNotification
    private lateinit var focusSoundPlayer: FocusModeSoundPlayer
    private var usageStatsManager: UsageStatsManager? = null
    private var powerManager: PowerManager? = null

    private val ignoredApps = mutableSetOf("com.android.systemui")

    private fun startIoWatchdog() {
        watchdogJob?.cancel()
        watchdogJob = ioScope.launch {
            while (isActive) {
                delay(1200L)
                try {
                    val interactive = powerManager?.isInteractive != false
                    if (!interactive) continue

                    val now = System.currentTimeMillis()
                    val finishedFocus = GuardianFocusManager.completeFocusNaturally(service, focusSoundPlayer, now)
                    if (finishedFocus) {
                        withContext(Dispatchers.Main) {
                            if (this@AppBlocker::focusTimerNotification.isInitialized) {
                                focusTimerNotification.stopTimer()
                            }
                        }
                    }

                    if (GuardianGateActivity.isResumed || GuardianFocusLockActivity.isResumed) {
                        continue
                    }

                    val fgPkg = queryLatestUsageForegroundPackage() ?: continue
                    onObservedForegroundPackage?.invoke(fgPkg)
                    if (fgPkg == service.packageName ||
                        fgPkg == defaultLauncherPackage ||
                        ignoredApps.contains(fgPkg)
                    ) {
                        continue
                    }

                    if (isPotentiallyBlocked(fgPkg, now)) {
                        withContext(Dispatchers.Main) {
                            evaluateForegroundPackage(fgPkg, System.currentTimeMillis())
                        }
                    }
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.e("AppBlocker", "IO foreground watchdog error", e)
                }
            }
        }
    }

    fun doAppBlockerCheck(event: AccessibilityEvent?) {
        if (event == null || (event.eventType and TARGET_EVENTS_MASK) == 0) return

        val now = System.currentTimeMillis()
        val eventPkg = event.packageName?.toString()
        if (event.eventType == AccessibilityEvent.TYPE_VIEW_CLICKED) {
            if (!eventPkg.isNullOrBlank() && eventPkg == defaultLauncherPackage) {
                handleLauncherIconClick(event, now)
            }
            return
        }

        if (eventPkg.isNullOrBlank()) return
        if (eventPkg == defaultLauncherPackage) {
            lastPackage = ""
            return
        }
        if (eventPkg == service.packageName || ignoredApps.contains(eventPkg)) {
            return
        }

        // Fast O(1) interception directly on window state transitions (no service.windows Binder scan).
        evaluateForegroundPackage(eventPkg, now, fromPreLaunch = false)
    }

    private fun handleLauncherIconClick(event: AccessibilityEvent, now: Long) {
        val candidates = linkedSetOf<String>()
        event.contentDescription?.toString()?.let { candidates.add(it) }
        event.text.forEach { cs -> cs?.toString()?.let { candidates.add(it) } }
        if (candidates.isEmpty()) {
            val source = runCatching { event.source }.getOrNull()
            if (source != null) {
                try {
                    source.contentDescription?.toString()?.let { candidates.add(it) }
                    source.text?.toString()?.let { candidates.add(it) }
                } finally {
                    @Suppress("DEPRECATION")
                    source.recycle()
                }
            }
        }
        if (candidates.isEmpty()) return

        val matchedPackages = linkedSetOf<String>()
        val labelMap = launcherLabelToPackages
        for (raw in candidates) {
            val normalized = normalizeLauncherLabel(raw) ?: continue
            labelMap[normalized]?.let { matchedPackages.addAll(it) }
            val primaryToken = normalized.split('，', ',', '(', '（').firstOrNull()?.trim()
            if (!primaryToken.isNullOrEmpty() && primaryToken != normalized) {
                labelMap[primaryToken]?.let { matchedPackages.addAll(it) }
            }
        }
        if (matchedPackages.isEmpty()) return

        val targetPkg = matchedPackages.firstOrNull { isPotentiallyBlocked(it, now) } ?: return
        Log.d("AppBlocker", "Pre-launch launcher click interception for $targetPkg")
        evaluateForegroundPackage(targetPkg, now, fromPreLaunch = true)
    }

    private fun normalizeLauncherLabel(raw: String?): String? {
        val trimmed = raw?.trim()?.lowercase()
        return if (trimmed.isNullOrEmpty()) null else trimmed
    }

    private fun resolveRealForegroundPackage(allowUsageStatsFallback: Boolean): String? {
        val rootPkg = runCatching {
            val root = service.rootInActiveWindow
            try {
                root?.packageName?.toString()
            } finally {
                @Suppress("DEPRECATION")
                root?.recycle()
            }
        }.getOrNull()
        if (!rootPkg.isNullOrBlank()) return rootPkg

        if (allowUsageStatsFallback) {
            return queryLatestUsageForegroundPackage()
        }
        return null
    }

    private fun queryLatestUsageForegroundPackage(): String? {
        val usm = usageStatsManager ?: return null
        return runCatching {
            val now = System.currentTimeMillis()
            val events = usm.queryEvents(now - 60_000L, now) ?: return@runCatching null
            val ev = UsageEvents.Event()
            var latestPkg: String? = null
            val backgrounded = mutableSetOf<String>()
            val resumed = mutableListOf<String>()
            while (events.hasNextEvent()) {
                events.getNextEvent(ev)
                val pkg = ev.packageName ?: continue
                when (ev.eventType) {
                    UsageEvents.Event.ACTIVITY_RESUMED -> {
                        backgrounded.remove(pkg)
                        resumed.add(pkg)
                        latestPkg = pkg
                    }
                    UsageEvents.Event.ACTIVITY_PAUSED,
                    UsageEvents.Event.ACTIVITY_STOPPED -> {
                        backgrounded.add(pkg)
                    }
                }
            }
            resumed.lastOrNull { it !in backgrounded } ?: latestPkg
        }.getOrNull()
    }

    private fun isPotentiallyBlocked(packageName: String, nowMs: Long): Boolean {
        if (packageName == service.packageName ||
            packageName == defaultLauncherPackage ||
            ignoredApps.contains(packageName)
        ) {
            return false
        }
        if (GuardianFocusManager.shouldBlock(service, packageName, nowMs) != null) return true
        return when (GuardianEnforcementBridge.shouldIntercept(service, packageName, nowMs)) {
            is InterceptDecision.Block -> true
            is InterceptDecision.AllowWithGrant -> false
            InterceptDecision.Allow -> blockedAppsList.containsKey(packageName)
        }
    }

    private fun evaluateForegroundPackage(
        packageName: String,
        now: Long,
        fromPreLaunch: Boolean = false
    ) {
        if (packageName == service.packageName || packageName == defaultLauncherPackage) {
            lastPackage = ""
            return
        }
        if (ignoredApps.contains(packageName)) {
            return
        }

        clearFinishedOnEachOpenSessions(packageName)

        // Priority 1: Minimalist Guardian Focus Mode Lock.
        GuardianFocusManager.completeFocusNaturally(service, focusSoundPlayer, now)
        GuardianFocusManager.getActiveSession(service, now)?.let { focusSession ->
            scheduleGuardianFocusTimers(focusSession, now)
        }
        if (GuardianFocusManager.shouldBlock(service, packageName, now) != null) {
            blockWithGuardianFocusLock(packageName, fromPreLaunch = fromPreLaunch)
            return
        }

        // Priority 2: Digital Constitution app gate & active grant timer.
        when (val decision = GuardianEnforcementBridge.shouldIntercept(service, packageName, now)) {
            is InterceptDecision.Block -> {
                blockWithGuardianGate(
                    packageName = packageName,
                    appName = decision.rule.appName,
                    insideSleep = decision.insideSleep,
                    expired = false,
                    fromPreLaunch = fromPreLaunch
                )
                return
            }

            is InterceptDecision.AllowWithGrant -> {
                scheduleGuardianGrantTimers(decision.grant, now)
                lastPackage = packageName
                return
            }

            InterceptDecision.Allow -> Unit
        }

        if (lastPackage == packageName) {
            return
        }

        blockedAppsList[packageName]?.let { entries ->
            for (entry in entries) {
                if (!entry.warningConfig.isOnOpenConfig ||
                    isGroupInCooldown(entry.groupId, now)
                ) {
                    continue
                }
                val activeWindow = entry.config.schedule.activeWindow(now)
                if (activeWindow == null) {
                    entry.config.schedule.nextChangeAfter(now)?.let { nextChange ->
                        setUpForcedRefreshChecker(
                            "schedule:${entry.groupId}:$packageName",
                            nextChange
                        )
                    }
                    continue
                }

                notificationManager.stopTimer()
                showWarningScreen(packageName, entry.groupId, entry.warningConfig)
                return
            }

            var minRemaining = Long.MAX_VALUE
            for (entry in entries) {
                if (entry.warningConfig.isOnOpenConfig) continue
                if (isGroupInCooldown(entry.groupId, now)) continue
                val activeWindow = entry.config.schedule.activeWindow(now)
                if (activeWindow == null) {
                    entry.config.schedule.nextChangeAfter(now)?.let { nextChange ->
                        setUpForcedRefreshChecker(
                            "schedule:${entry.groupId}:$packageName",
                            nextChange
                        )
                    }
                    continue
                }

                val currentUsage = runBlocking {
                    usageStats.getForegroundUsageBetween(
                        entry.groupPackages.toSet(),
                        activeWindow.startMs,
                        minOf(now, activeWindow.endMs)
                    )
                }
                val usageLimitMillis = getUsageLimitForToday(entry.config.usage) * 60_000L
                val remainingUsage = usageLimitMillis - currentUsage

                if (remainingUsage <= 0) {
                    notificationManager.stopTimer()
                    showWarningScreen(packageName, entry.groupId, entry.warningConfig)
                    return
                }
                if (remainingUsage < minRemaining) minRemaining = remainingUsage
                setUpForcedRefreshChecker(
                    "schedule:${entry.groupId}:$packageName",
                    activeWindow.endMs
                )
            }

            if (minRemaining != Long.MAX_VALUE) {
                notificationManager.startTimer(
                    totalMillis = minRemaining,
                    timerId = packageName,
                    title = service.getString(R.string.notification_title_remaining_usage)
                )
                setUpForcedRefreshChecker("usage:$packageName", System.currentTimeMillis() + minRemaining)
            } else {
                showNextCooldownNotification()
            }
            lastPackage = packageName
            return
        }

        showNextCooldownNotification()

        lastPackage = packageName
    }

    /**
     * An on-each-open unlock lasts only while the user stays within that group's selected apps.
     */
    private fun clearFinishedOnEachOpenSessions(currentPackage: String) {
        blockedAppsList[lastPackage]
            .orEmpty()
            .asSequence()
            .filter { it.warningConfig.isOnOpenConfig }
            .filter { currentPackage !in it.groupPackages }
            .map(AppGroupEntry::groupId)
            .distinct()
            .filter(cooldownGroupsList::containsKey)
            .forEach(::removeCooldownFrom)
    }

    // All senders are in this app, including its other processes (the same UID).
    fun setupReceivers() {
        val filter = IntentFilter().apply {
            addAction(INTENT_ACTION_REFRESH_APP_BLOCKER)
            addAction(INTENT_ACTION_REFRESH_APP_BLOCKER_COOLDOWN)
            addAction(INTENT_ACTION_WARNING_SCREEN_VISIBILITY)
            addAction(GuardianEnforcementBridge.ACTION_GUARDIAN_REFRESH)
        }
        ContextCompat.registerReceiver(
            service,
            refreshReceiver,
            filter,
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
    }

    fun onDestroy() {
        service.unregisterReceiver(refreshReceiver)
        handler.removeCallbacksAndMessages(null)
        notificationManager.release()
        if (this::focusTimerNotification.isInitialized) {
            focusTimerNotification.release()
        }
        if (this::focusSoundPlayer.isInitialized) {
            focusSoundPlayer.release()
        }
        GuardianShieldOverlay.dismiss(service)
        activeRunnables.clear()
        watchdogJob?.cancel()
        settingsJob?.cancel()
    }

    fun setupAppBlocker(service: BaseBlockingService) {
        this.service = service
        if (!this::notificationManager.isInitialized) {
            notificationManager = TimerNotification(service, TIMER_NOTIFICATION_ID)
        }
        if (!this::focusTimerNotification.isInitialized) {
            focusTimerNotification = TimerNotification(service, FOCUS_TIMER_NOTIFICATION_ID)
        }
        if (!this::focusSoundPlayer.isInitialized) {
            focusSoundPlayer = FocusModeSoundPlayer(service)
        }
        usageStatsManager = service.getSystemService(Context.USAGE_STATS_SERVICE) as? UsageStatsManager
        powerManager = service.getSystemService(Context.POWER_SERVICE) as? PowerManager
        defaultLauncherPackage = getDefaultLauncherPackageName(service.packageManager)

        prefs = service.getSharedPreferences("app_blocker_prefs", Context.MODE_PRIVATE)
        usageStats = UsageStatsHelper(service)
        loadPersistedData()

        ignoredApps.add(getCurrentKeyboardPackageName(service) ?: "com.google.android.inputmethod.latin")
        (service.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager)
            ?.enabledInputMethodList
            ?.forEach { info ->
                info.packageName?.let { ignoredApps.add(it) }
            }
        ignoredApps.add("com.google.android.apps.wellbeing")

        refreshLauncherLabelMap()
        startIoWatchdog()
        GuardianFocusManager.getActiveSession(service)?.let {
            scheduleGuardianFocusTimers(it, System.currentTimeMillis())
        }

        settingsJob?.cancel()
        settingsJob = CoroutineScope(Dispatchers.IO).launch {
            service.dataStoreManager.settings.collectLatest { settings ->
                Log.d("AppBlocker", "Settings updated, groups count: ${settings.blockedAppGroups.size}")

                val newBlockedAppsList = ConcurrentHashMap<String, MutableList<AppGroupEntry>>()
                settings.blockedAppGroups.upgradeLegacyAppGroupConfigs().forEach { group ->
                    if (!group.isActive) return@forEach

                    try {
                        val config = group.config ?: return@forEach
                        val groupPackages = group.selectedPackages.map(String::trim)
                        val entry = AppGroupEntry(
                            group.id,
                            config,
                            groupPackages,
                            group.warningScreenConfig
                        )
                        groupPackages.forEach { pkg ->
                            newBlockedAppsList.getOrPut(pkg) { mutableListOf() }.add(entry)
                        }
                    } catch (e: Exception) {
                        Log.e("AppBlocker", "Error loading group ${group.name}", e)
                    }
                }

                // Atomic-like update of the maps
                blockedAppsList.clear()
                blockedAppsList.putAll(newBlockedAppsList)

                Log.d("AppBlocker", "Loaded ${blockedAppsList.size} scheduled usage apps")
                
                // Force a check for the currently open app after settings change
                handler.post {
                    try {
                        val currentPackage = resolveRealForegroundPackage(allowUsageStatsFallback = false)
                        if (currentPackage != null) {
                            Log.d("AppBlocker", "Forcing re-check for current package: $currentPackage")
                            lastPackage = ""
                            evaluateForegroundPackage(currentPackage, System.currentTimeMillis())
                        }
                    } catch (e: Exception) {
                        Log.e("AppBlocker", "Error in forced re-check", e)
                    }
                }
            }
        }
    }

    private fun handlePutCooldownIntentBroadcast(intent: Intent) {
        val groupId = intent.getStringExtra("result_id") ?: return

        val durationMillis = intent.getLongExtra(
            "selected_time",
            appBlockerWarningScrnConfgs[groupId]?.timeInterval ?: 10L
        )
        if (durationMillis <= 0) return
        Log.d("cooldown for ", durationMillis.toString())
        val currentTimeMillis = System.currentTimeMillis()
        val realTimeEndMillis = if (durationMillis > Long.MAX_VALUE - currentTimeMillis) {
            Long.MAX_VALUE
        } else {
            currentTimeMillis + durationMillis
        }

        putCooldownTo(groupId, realTimeEndMillis)
        showNextCooldownNotification()
        setUpForcedRefreshChecker("cooldown:$groupId", realTimeEndMillis, groupId)
    }

    private fun getUsageLimitForToday(config: AppUsageConfig): Long {
        return if (config.isDailyUniform) {
            config.uniformLimit
        } else {
            val calendar = Calendar.getInstance()
            val dayOfWeek = calendar.get(Calendar.DAY_OF_WEEK) - 1
            config.dailyLimits[dayOfWeek]
        }
    }

    private fun loadPersistedData() {
        val cooldownKeys = prefs.getStringSet("cooldown_keys", setOf()) ?: setOf()
        cooldownKeys.forEach { groupId ->
            val endTime = prefs.getLong("cooldown_$groupId", 0L)
            if (endTime > System.currentTimeMillis()) {
                cooldownGroupsList[groupId] = endTime
                setUpForcedRefreshChecker("cooldown:$groupId", endTime, groupId)
            }
        }
    }

    private fun persistCooldownData() {
        prefs.edit {
            putStringSet("cooldown_keys", cooldownGroupsList.keys.toSet())
            cooldownGroupsList.forEach { (groupId, endTime) ->
                putLong("cooldown_$groupId", endTime)
            }
        }
    }

    private fun putCooldownTo(groupId: String, realTimeEnd: Long) {
        cooldownGroupsList[groupId] = realTimeEnd
        persistCooldownData()
    }

    private fun removeCooldownFrom(groupId: String) {
        cooldownGroupsList.remove(groupId)
        prefs.edit {
            remove("cooldown_$groupId")
            putStringSet("cooldown_keys", cooldownGroupsList.keys.toSet())
        }
    }

    private fun isGroupInCooldown(groupId: String, now: Long = System.currentTimeMillis()): Boolean {
        val endTime = cooldownGroupsList[groupId] ?: return false
        if (endTime > now) return true
        removeCooldownFrom(groupId)
        return false
    }

    private fun showNextCooldownNotification() {
        val now = System.currentTimeMillis()
        val next = cooldownGroupsList.filterValues { it > now }.minByOrNull { it.value }
        if (next == null) {
            notificationManager.stopTimer()
            return
        }
        notificationManager.startTimer(
            totalMillis = next.value - now,
            timerId = "app_cooldown:${next.key}:${next.value}",
            title = service.getString(R.string.notification_remaining_usage_lockdown),
            onFinishCallback = { showNextCooldownNotification() }
        )
    }

    private fun setUpForcedRefreshChecker(
        checkId: String,
        realTimeEndMillis: Long,
        cooldownGroupId: String? = null
    ) {
        activeRunnables[checkId]?.let { handler.removeCallbacks(it) }

        val delayMillis = realTimeEndMillis - System.currentTimeMillis()
        if (delayMillis <= 0) return // Time is already up

        val runnable = Runnable {
            try {
                cooldownGroupId?.let(::removeCooldownFrom)
                val currentPackage = service.rootInActiveWindow?.packageName?.toString()
                if (currentPackage != null) {
                    lastPackage = ""
                    val event = AccessibilityEvent.obtain(AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED)
                    event.packageName = currentPackage
                    doAppBlockerCheck(event)
                    event.recycle()
                }
            } catch (e: Exception) {
                Log.e("AppBlocker", "Recheck error: $e")
                // Retry in 1 minute if UI check failed
                setUpForcedRefreshChecker(
                    checkId,
                    System.currentTimeMillis() + 60_000L,
                    cooldownGroupId
                )
            } finally {
                activeRunnables.remove(checkId)
            }
        }

        activeRunnables[checkId] = runnable
        handler.postDelayed(runnable, delayMillis)
    }

    private fun refreshLauncherLabelMap() {
        ioScope.launch {
            val map = mutableMapOf<String, MutableList<String>>()
            runCatching {
                val constitution = GuardianEnforcementBridge.getActiveConstitution(service)
                constitution.appRules.forEach { (pkg, rule) ->
                    normalizeLauncherLabel(rule.appName)?.let { key ->
                        map.getOrPut(key) { mutableListOf() }.add(pkg)
                    }
                }
                val pm = service.packageManager
                val mainIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
                val resolveInfos = pm.queryIntentActivities(mainIntent, PackageManager.MATCH_ALL)
                for (ri in resolveInfos) {
                    val pkg = ri.activityInfo?.packageName ?: continue
                    val actLabel = normalizeLauncherLabel(ri.loadLabel(pm).toString())
                    if (actLabel != null) {
                        val list = map.getOrPut(actLabel) { mutableListOf() }
                        if (pkg !in list) list.add(pkg)
                    }
                    val appInfo = ri.activityInfo?.applicationInfo
                    val appLabel = normalizeLauncherLabel(
                        appInfo?.let { pm.getApplicationLabel(it).toString() }
                    )
                    if (appLabel != null) {
                        val list = map.getOrPut(appLabel) { mutableListOf() }
                        if (pkg !in list) list.add(pkg)
                    }
                }
            }.onFailure {
                Log.w("AppBlocker", "Failed to build launcher label cache", it)
            }
            launcherLabelToPackages = map
        }
    }

    private fun resolveAppLabel(packageName: String): String {
        val ruleLabel = GuardianEnforcementBridge.getActiveConstitution(service).appRules[packageName]?.appName
        if (!ruleLabel.isNullOrBlank()) return ruleLabel
        return runCatching {
            val ai = service.packageManager.getApplicationInfo(packageName, 0)
            service.packageManager.getApplicationLabel(ai).toString()
        }.getOrDefault(packageName)
    }

    private fun blockWithGuardianFocusLock(packageName: String, fromPreLaunch: Boolean = false) {
        if (GuardianFocusLockActivity.isResumed) return
        val nowUptime = SystemClock.uptimeMillis()
        if (fromPreLaunch) {
            if (nowUptime - lastPreLaunchFocusUptimeMs < 350L) return
            lastPreLaunchFocusUptimeMs = nowUptime
        } else {
            if (nowUptime - lastFocusLockUptimeMs < 180L) return
            lastFocusLockUptimeMs = nowUptime
        }
        lastPackage = ""

        val appLabel = resolveAppLabel(packageName)
        GuardianShieldOverlay.show(service, appLabel, "🔒 专注锁屏守护中")

        val lockIntent = Intent(service, GuardianFocusLockActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_CLEAR_TOP or
                Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra(GuardianFocusLockActivity.EXTRA_PACKAGE_NAME, packageName)
            putExtra(GuardianFocusLockActivity.EXTRA_APP_NAME, appLabel)
        }
        service.startActivity(lockIntent)
    }

    private fun blockWithGuardianGate(
        packageName: String,
        appName: String,
        insideSleep: Boolean,
        expired: Boolean,
        fromPreLaunch: Boolean = false
    ) {
        if (GuardianGateActivity.isResumed && GuardianGateActivity.activePackage == packageName) {
            return
        }
        val nowUptime = SystemClock.uptimeMillis()
        if (fromPreLaunch) {
            if (lastPreLaunchGatePackage == packageName && nowUptime - lastPreLaunchGateUptimeMs < 350L) {
                return
            }
            lastPreLaunchGatePackage = packageName
            lastPreLaunchGateUptimeMs = nowUptime
        } else {
            if (lastGuardianGatePackage == packageName && nowUptime - lastGuardianGateUptimeMs < 180L) {
                return
            }
            lastGuardianGatePackage = packageName
            lastGuardianGateUptimeMs = nowUptime
        }

        Log.d("AppBlocker", "Guardian blocking $packageName (preLaunch=$fromPreLaunch, sleep=$insideSleep, expired=$expired)")
        GuardianShieldOverlay.show(service, appName)
        notificationManager.stopTimer()
        lastPackage = ""

        try {
            if (packageName != service.packageName && AppSuspendHelper.isShizukuAvailable()) {
                ShizukuRunner.executeCommand(
                    "am force-stop $packageName",
                    object : ShizukuRunner.CommandResultListener {}
                )
            }
        } catch (e: Exception) {
            Log.e("AppBlocker", "Shizuku force-stop failed", e)
        }

        val gateIntent = Intent(service, GuardianGateActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_CLEAR_TOP or
                Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra(GuardianGateActivity.EXTRA_PACKAGE_NAME, packageName)
            putExtra(GuardianGateActivity.EXTRA_APP_NAME, appName)
            putExtra(GuardianGateActivity.EXTRA_INSIDE_SLEEP, insideSleep)
            putExtra(GuardianGateActivity.EXTRA_EXPIRED, expired)
            putExtra(GuardianGateActivity.EXTRA_PRE_LAUNCH, fromPreLaunch)
        }
        service.startActivity(gateIntent)

        // Guard against cold-start Splash -> MainActivity transitions that bypass the first launch.
        val verifyKey = "guardian_verify:$packageName"
        activeRunnables.remove(verifyKey)?.let { handler.removeCallbacks(it) }
        val verifyRunnable = Runnable {
            activeRunnables.remove(verifyKey)
            if (GuardianGateActivity.isResumed) return@Runnable
            ioScope.launch {
                val currentPkg = queryLatestUsageForegroundPackage()
                if (currentPkg == packageName &&
                    !GuardianGateActivity.isResumed &&
                    GuardianEnforcementBridge.shouldIntercept(service, packageName) is InterceptDecision.Block
                ) {
                    withContext(Dispatchers.Main) {
                        lastGuardianGatePackage = ""
                        blockWithGuardianGate(packageName, appName, insideSleep, expired, fromPreLaunch = false)
                    }
                }
            }
        }
        activeRunnables[verifyKey] = verifyRunnable
        handler.postDelayed(verifyRunnable, 220L)
    }

    private fun scheduleGuardianFocusTimers(session: ActiveFocusSession, nowMs: Long) {
        val remainingMs = session.endsAtMs - nowMs
        if (remainingMs <= 0L) return

        focusTimerNotification.startTimer(
            totalMillis = remainingMs,
            timerId = "guardian_focus:${session.startedAtMs}",
            title = "专注锁屏中（${session.durationMinutes} 分钟）"
        )

        val key = "guardian_focus_expire"
        val expectedStart = session.startedAtMs
        activeRunnables.remove(key)?.let { handler.removeCallbacks(it) }
        val expiryRunnable = Runnable {
            activeRunnables.remove(key)
            val cur = GuardianFocusManager.getActiveSession(service, System.currentTimeMillis() - 1L)
            if (cur == null || cur.startedAtMs == expectedStart) {
                if (GuardianFocusManager.completeFocusNaturally(service, focusSoundPlayer)) {
                    focusTimerNotification.stopTimer()
                }
            }
        }
        activeRunnables[key] = expiryRunnable
        handler.postDelayed(expiryRunnable, remainingMs + 50L)
    }

    private fun scheduleGuardianGrantTimers(grant: ActiveGrant, nowMs: Long) {
        val remainingMs = grant.expiresAtMs - nowMs
        if (remainingMs <= 0L) return

        val revokeIntent = Intent(service, GuardianActionReceiver::class.java).apply {
            action = GuardianActionReceiver.ACTION_REVOKE_GRANT
            putExtra(GuardianActionReceiver.EXTRA_PACKAGE_NAME, grant.packageName)
        }
        val revokePending = PendingIntent.getBroadcast(
            service,
            grant.packageName.hashCode(),
            revokeIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        notificationManager.startTimer(
            totalMillis = remainingMs,
            timerId = "guardian:${grant.packageName}:${grant.grantedAtMs}",
            title = "${grant.appName} 临时授权中（${grant.taskSummary}）",
            actionLabel = "提前结束配额",
            actionPendingIntent = revokePending
        )

        val warnKey = "guardian_warn:${grant.packageName}"
        activeRunnables.remove(warnKey)?.let { handler.removeCallbacks(it) }
        val warnDelay = grant.expiresAtMs - 60_000L - nowMs
        if (warnDelay > 0L) {
            val warnRunnable = Runnable {
                activeRunnables.remove(warnKey)
                val stillActive = GuardianEnforcementBridge.getActiveGrant(service, grant.packageName)
                if (stillActive != null && stillActive.grantedAtMs == grant.grantedAtMs) {
                    GuardianEnforcementBridge.postAlertNotification(
                        service,
                        2100 + grant.packageName.hashCode().and(0xFFF),
                        "${grant.appName} 授权即将到期",
                        "将在 1 分钟后自动恢复锁定，请收尾当前任务。"
                    )
                }
            }
            activeRunnables[warnKey] = warnRunnable
            handler.postDelayed(warnRunnable, warnDelay)
        }

        val expireKey = "guardian_expire:${grant.packageName}"
        activeRunnables.remove(expireKey)?.let { handler.removeCallbacks(it) }
        val expireRunnable = Runnable {
            activeRunnables.remove(expireKey)
            val removed = GuardianEnforcementBridge.removeExpiredGrant(service, grant.packageName)
            notificationManager.stopTimer()
            val label = removed?.appName ?: grant.appName
            GuardianEnforcementBridge.postAlertNotification(
                service,
                2200 + grant.packageName.hashCode().and(0xFFF),
                "$label 临时授权已结束",
                "本次 ${grant.grantedMinutes} 分钟授权已到期，已恢复守护锁定。"
            )
            val currentPkg = resolveRealForegroundPackage(allowUsageStatsFallback = true)
            if (currentPkg == grant.packageName) {
                blockWithGuardianGate(
                    packageName = grant.packageName,
                    appName = label,
                    insideSleep = false,
                    expired = true
                )
            }
        }
        activeRunnables[expireKey] = expireRunnable
        handler.postDelayed(expireRunnable, remainingMs)
    }

    private fun handleGuardianRefresh() {
        refreshLauncherLabelMap()
        val now = System.currentTimeMillis()
        val focusSession = GuardianFocusManager.getActiveSession(service, now)
        if (focusSession != null) {
            scheduleGuardianFocusTimers(focusSession, now)
        } else {
            activeRunnables.remove("guardian_focus_expire")?.let { handler.removeCallbacks(it) }
            if (this::focusTimerNotification.isInitialized) {
                focusTimerNotification.stopTimer()
            }
        }

        val activeMap = GuardianEnforcementBridge.getAllActiveGrants(service, now).associateBy { it.packageName }
        // Cancel runnables for grants that were manually revoked.
        val keys = activeRunnables.keys.toList()
        for (key in keys) {
            if (key.startsWith("guardian_warn:") || key.startsWith("guardian_expire:")) {
                val pkg = key.substringAfter(":")
                if (!activeMap.containsKey(pkg)) {
                    activeRunnables.remove(key)?.let { handler.removeCallbacks(it) }
                }
            }
        }
        activeMap.values.forEach { grant ->
            scheduleGuardianGrantTimers(grant, now)
        }
        if (activeMap.isEmpty()) {
            notificationManager.stopTimer()
        }
        handler.post {
            val currentPkg = resolveRealForegroundPackage(allowUsageStatsFallback = true)
            if (currentPkg != null && currentPkg != service.packageName) {
                lastPackage = ""
                evaluateForegroundPackage(currentPkg, System.currentTimeMillis())
            }
        }
    }

    private fun showWarningScreen(packageName: String, groupId: String, warningConfig: AppBlockerWarningScreenConfig) {
        if (service.isDelayOver(600)) {

            // Remember the warning that was shown so the cooldown intent can read its default duration
            appBlockerWarningScrnConfgs[groupId] = warningConfig

            Log.d("AppBlocker", "Showing warning screen for $packageName")
            notificationManager.stopTimer()
            service.pressHome()
            lastPackage = ""

            try {
                if (packageName != service.packageName && AppSuspendHelper.isShizukuAvailable()) {
                    ShizukuRunner.executeCommand(
                        "am force-stop $packageName",
                        object : ShizukuRunner.CommandResultListener {})
                }
            } catch (e: Exception) {
                Log.e("AppBlocker", "Shizuku force-stop failed", e)
            }

            if (warningConfig.isWarningDialogHidden) return

            val dialogIntent = Intent(service, WarningActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
                putExtra("mode", Constants.WARNING_SCREEN_MODE_APP_BLOCKER)
                putExtra("result_id", groupId)
                putExtra("launch_package", packageName)
                putExtra(
                    "warning_config",
                    Gson().toJson(warningConfig)
                )
            }
            service.startActivity(dialogIntent)
        }
    }

    private val refreshReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent == null) return
            when (intent.action) {
                INTENT_ACTION_REFRESH_APP_BLOCKER -> setupAppBlocker(service)
                INTENT_ACTION_REFRESH_APP_BLOCKER_COOLDOWN -> handlePutCooldownIntentBroadcast(intent)
                GuardianEnforcementBridge.ACTION_GUARDIAN_REFRESH -> handleGuardianRefresh()
                INTENT_ACTION_WARNING_SCREEN_VISIBILITY -> Unit
            }
        }
    }
}
