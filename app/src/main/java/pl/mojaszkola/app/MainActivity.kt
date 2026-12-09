package pl.mojaszkola.app

import android.os.Bundle
import android.content.Context
import android.view.autofill.AutofillManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.TextButton
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.time.DayOfWeek
import java.time.LocalDate
import pl.mojaszkola.app.protocol.LibrusLoginRejectedException
import pl.mojaszkola.app.protocol.LibrusSessionNotEstablishedException
import pl.mojaszkola.app.protocol.LibrusGrade
import pl.mojaszkola.app.protocol.LibrusHomework
import pl.mojaszkola.app.protocol.LibrusSchoolNotice
import pl.mojaszkola.app.protocol.LibrusTimetableWeek
import pl.mojaszkola.app.protocol.LibrusMessagesInboxResult
import pl.mojaszkola.app.protocol.LibrusMessagesDetailResult
import pl.mojaszkola.app.protocol.LibrusMessageReceiver
import pl.mojaszkola.app.protocol.LibrusMessageReceiverGroup
import pl.mojaszkola.app.protocol.LibrusMessageSendRequest
import pl.mojaszkola.app.protocol.LibrusMessagesSendResult
import pl.mojaszkola.app.protocol.SessionRestoreResult
import pl.mojaszkola.app.data.LibrusAccountRegistrySnapshot
import pl.mojaszkola.app.update.AppUpdateCheckResult
import pl.mojaszkola.app.update.AppUpdateContent
import pl.mojaszkola.app.update.AppUpdateDownloadState
import pl.mojaszkola.app.update.AppUpdateManager
import pl.mojaszkola.app.update.AppUpdateRelease
import pl.mojaszkola.app.design.MojaSzkolaTheme
import pl.mojaszkola.app.design.MojaSzkolaNavigationBar
import pl.mojaszkola.app.design.MojaSzkolaTopBar
import pl.mojaszkola.app.design.MojaSzkolaAccountOption
import pl.mojaszkola.app.design.MojaSzkolaLanguageOption


private fun childThemePreferenceKey(accountId: String): String = "child_theme_$accountId"

class MainActivity : ComponentActivity() {
    override fun attachBaseContext(newBase: Context) { super.attachBaseContext(AppLocale.wrap(newBase)) }

    private lateinit var appUpdateManager: AppUpdateManager

    override fun onResume() {
        super.onResume()
        if (::appUpdateManager.isInitialized) {
            runCatching {
                if (appUpdateManager.hasPendingAutoInstall() &&
                    appUpdateManager.downloadState() is AppUpdateDownloadState.Downloaded) {
                    appUpdateManager.openInstaller(this)
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Keep the Activity window title empty; the app name belongs only to the launcher label.
        title = ""
        val container = (application as MojaSzkolaApplication).appContainer
        appUpdateManager = AppUpdateManager(applicationContext)
        setContent {
            MojaSzkolaApp(
                onRestoreSession = {
                    withContext(Dispatchers.IO) {
                        container.restoreActiveLibrusAccount().second
                    }
                },
                onLogout = {
                    withContext(Dispatchers.IO) {
                        val activeId = container.librusAccountRegistry.snapshot().activeAccountId
                        if (activeId == null) container.logoutLibrus() else container.logoutLibrusAccount(activeId)
                    }
                },
                onRemoveAccount = { accountId ->
                    withContext(Dispatchers.IO) {
                        container.removeLibrusAccount(accountId)
                    }
                },
                onAccountSnapshot = {
                    withContext(Dispatchers.IO) { container.librusAccountRegistry.snapshot() }
                },
                onLoadCachedDashboard = { accountId, weekStart ->
                    withContext(Dispatchers.IO) { container.loadCachedLibrusDashboard(accountId, weekStart) }
                },
                onLoadTimetableWeek = { accountId, weekStart ->
                    withContext(Dispatchers.IO) { container.refreshTimetableWeek(accountId, weekStart) }
                },
                onLoadMessagesInbox = { accountId ->
                    withContext(Dispatchers.IO) { container.loadLibrusMessagesInbox(accountId) }
                },
                onLoadMessagesSent = { accountId ->
                    withContext(Dispatchers.IO) { container.loadLibrusSentMessages(accountId) }
                },
                onLoadMessageDetail = { accountId, messageId, sent ->
                    withContext(Dispatchers.IO) { container.loadLibrusMessageDetail(accountId, messageId, sent) }
                },
                onLoadCachedMessages = { accountId, sent ->
                    withContext(Dispatchers.IO) { container.loadCachedLibrusMessages(accountId, sent) }
                },
                onLoadCachedMessageDetail = { accountId, messageId, sent ->
                    withContext(Dispatchers.IO) { container.loadCachedLibrusMessageDetail(accountId, messageId, sent) }
                },
                onCachedMessagesFresh = { accountId, sent ->
                    withContext(Dispatchers.IO) { container.isCachedLibrusMessagesFresh(accountId, sent) }
                },
                onCachedMessageDetailFresh = { accountId, messageId, sent ->
                    withContext(Dispatchers.IO) { container.isCachedLibrusMessageDetailFresh(accountId, messageId, sent) }
                },
                onLoadMessageReceiverGroups = { accountId ->
                    withContext(Dispatchers.IO) { container.loadLibrusMessageReceiverGroups(accountId) }
                },
                onLoadMessageReceivers = { accountId, typeId ->
                    withContext(Dispatchers.IO) { container.loadLibrusMessageReceivers(accountId, typeId) }
                },
                onSendMessage = { accountId, request ->
                    withContext(Dispatchers.IO) { container.sendLibrusMessage(accountId, request) }
                },
                onLoadAdditionalLessons = { accountId ->
                    withContext(Dispatchers.IO) { container.loadAdditionalLessons(accountId) }
                },
                onSaveAdditionalLessons = { accountId, lessons ->
                    withContext(Dispatchers.IO) { container.saveAdditionalLessons(accountId, lessons) }
                },
                onRefreshAllAccounts = { weekStart ->
                    withContext(Dispatchers.IO) { container.refreshAllRegisteredAccounts(weekStart) }
                },
                onAutoSyncActiveAccount = { accountId, weekStart ->
                    withContext(Dispatchers.IO) { container.refreshActiveAccountIfDue(accountId, weekStart) }
                },
                onRefreshModule = { accountId, module, weekStart ->
                    withContext(Dispatchers.IO) { container.refreshLibrusModule(accountId, module, weekStart) }
                },
                onSelectAccount = { accountId ->
                    withContext(Dispatchers.IO) {
                        container.selectLibrusAccount(accountId)
                    }
                },
                onDashboardFreshness = { weekStart ->
                    withContext(Dispatchers.IO) {
                        val activeId = container.librusAccountRegistry.snapshot().activeAccountId
                        container.dashboardFreshness(activeId, weekStart)
                    }
                },
                onLogin = { login, password, expectedAccountId ->
                    withContext(Dispatchers.IO) {
                        val currentWeek = LocalDate.now().with(DayOfWeek.MONDAY).toString()
                        container.loginLibrusAccount(login, password, currentWeek, expectedAccountId)
                    }
                },
                onCheckAppUpdate = { appUpdateManager.checkForUpdate(BuildConfig.VERSION_NAME) },
                onStartAppUpdateDownload = { release ->
                    withContext(Dispatchers.IO) { appUpdateManager.startDownload(release) }
                },
                onAppUpdateDownloadState = {
                    withContext(Dispatchers.IO) { appUpdateManager.downloadState() }
                },
                onInstallAppUpdate = { appUpdateManager.openInstaller(this@MainActivity) }
            )
        }
    }
}

@Composable
private fun MojaSzkolaApp(
    onRestoreSession: suspend () -> SessionRestoreResult,
    onLogout: suspend () -> Unit,
    onRemoveAccount: suspend (String) -> Unit,
    onAccountSnapshot: suspend () -> LibrusAccountRegistrySnapshot,
    onLoadCachedDashboard: suspend (String, String) -> CachedLibrusDashboard,
    onLoadTimetableWeek: suspend (String, String) -> Boolean,
    onLoadAdditionalLessons: suspend (String) -> List<AdditionalLesson>,
    onSaveAdditionalLessons: suspend (String, List<AdditionalLesson>) -> Unit,
    onLoadMessagesInbox: suspend (String) -> LibrusMessagesInboxResult,
    onLoadMessagesSent: suspend (String) -> LibrusMessagesInboxResult,
    onLoadMessageDetail: suspend (String, String, Boolean) -> LibrusMessagesDetailResult,
    onLoadCachedMessages: suspend (String, Boolean) -> List<pl.mojaszkola.app.protocol.LibrusMessageSummary>?,
    onLoadCachedMessageDetail: suspend (String, String, Boolean) -> pl.mojaszkola.app.protocol.LibrusMessageDetail?,
    onCachedMessagesFresh: suspend (String, Boolean) -> Boolean,
    onCachedMessageDetailFresh: suspend (String, String, Boolean) -> Boolean,
    onLoadMessageReceiverGroups: suspend (String) -> List<LibrusMessageReceiverGroup>,
    onLoadMessageReceivers: suspend (String, String) -> List<LibrusMessageReceiver>,
    onSendMessage: suspend (String, LibrusMessageSendRequest) -> LibrusMessagesSendResult,
    onRefreshAllAccounts: suspend (String) -> LibrusSyncSummary,
    onAutoSyncActiveAccount: suspend (String, String) -> LibrusSyncSummary?,
    onRefreshModule: suspend (String, String, String) -> LibrusModuleRefreshResult,
    onSelectAccount: suspend (String) -> SessionRestoreResult,
    onDashboardFreshness: suspend (String) -> Map<String, Long?>,
    onLogin: suspend (String, String, String?) -> Unit,
    onCheckAppUpdate: suspend () -> AppUpdateCheckResult,
    onStartAppUpdateDownload: suspend (AppUpdateRelease) -> AppUpdateDownloadState,
    onAppUpdateDownloadState: suspend () -> AppUpdateDownloadState?,
    onInstallAppUpdate: () -> String?
) {
    val context = LocalContext.current
    val autofillManager = context.getSystemService(AutofillManager::class.java)
    val appearancePreferences = remember(context) {
        context.getSharedPreferences("mojaszkola_appearance", android.content.Context.MODE_PRIVATE)
    }
    var darkTheme by remember {
        mutableStateOf(appearancePreferences.getBoolean("dark_theme", false))
    }
    var login by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var loading by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var diagnosticMessage by remember { mutableStateOf<String?>(null) }
    var authenticated by remember { mutableStateOf(false) }
    var dashboardTab by remember { mutableIntStateOf(0) }
    var selectedHomeworkKind by remember { mutableStateOf("homework") }
    var addingAccount by remember { mutableStateOf(false) }
    var accounts by remember { mutableStateOf<List<pl.mojaszkola.app.data.LibrusAccountEntry>>(emptyList()) }
    var activeAccountId by remember { mutableStateOf<String?>(null) }
    var childThemeColorId by remember(activeAccountId) {
        mutableStateOf(
            activeAccountId?.let {
                appearancePreferences.getString(childThemePreferenceKey(it), ChildThemePalette.DEFAULT_ID)
            } ?: ChildThemePalette.DEFAULT_ID
        )
    }
    var pendingAccountRemoval by remember { mutableStateOf<pl.mojaszkola.app.data.LibrusAccountEntry?>(null) }
    var reauthQueue by remember { mutableStateOf<List<pl.mojaszkola.app.data.LibrusAccountEntry>>(emptyList()) }
    var reauthIndex by remember { mutableIntStateOf(0) }
    var reauthLogin by remember { mutableStateOf("") }
    var reauthPassword by remember { mutableStateOf("") }
    var reauthError by remember { mutableStateOf<String?>(null) }
    var reauthSubmitting by remember { mutableStateOf(false) }
    var restoreChecking by remember { mutableStateOf(true) }
    var restoredLocally by remember { mutableStateOf(false) }
    var restoredStatus by remember { mutableStateOf<String?>(null) }
    var profileStatus by remember { mutableStateOf<String?>(null) }
    var grades by remember { mutableStateOf<List<LibrusGrade>>(emptyList()) }
    var gradesStatus by remember { mutableStateOf<String?>(null) }
    var gradesLoading by remember { mutableStateOf(false) }
    var homework by remember { mutableStateOf<List<LibrusHomework>>(emptyList()) }
    var homeworkStatus by remember { mutableStateOf<String?>(null) }
    var homeworkLoading by remember { mutableStateOf(false) }
    var announcements by remember { mutableStateOf<List<LibrusSchoolNotice>>(emptyList()) }
    var announcementsStatus by remember { mutableStateOf<String?>(null) }
    var classStatus by remember { mutableStateOf<String?>(null) }
    var classMetadata by remember { mutableStateOf<pl.mojaszkola.app.protocol.LibrusClassMetadata?>(null) }
    var timetable by remember { mutableStateOf<LibrusTimetableWeek?>(null) }
    var timetableLoading by remember { mutableStateOf(false) }
    var timetableStatus by remember { mutableStateOf<String?>(null) }
    var dashboardFreshness by remember { mutableStateOf<Map<String, Long?>>(emptyMap()) }
    var refreshingAll by remember { mutableStateOf(false) }
    var autoSyncInProgress by remember { mutableStateOf(false) }
    var autoSyncAccountId by remember { mutableStateOf<String?>(null) }
    var pendingAutoSyncAccountId by remember { mutableStateOf<String?>(null) }
    var mailboxCacheRevision by remember { mutableIntStateOf(0) }
    var refreshingModule by remember { mutableStateOf<String?>(null) }
    var syncDiagnostics by remember { mutableStateOf<List<SyncDiagnostic>>(emptyList()) }
    var syncNetworkDiagnostics by remember { mutableStateOf<String?>(null) }
    var appUpdateCheckResult by remember { mutableStateOf<AppUpdateCheckResult?>(null) }
    var appUpdateDownloadState by remember { mutableStateOf<AppUpdateDownloadState?>(null) }
    var appUpdateChecking by remember { mutableStateOf(false) }
    var appUpdateStartingDownload by remember { mutableStateOf(false) }
    var showAppUpdateDialog by remember { mutableStateOf(false) }
    val currentWeekStart = remember { LocalDate.now().with(DayOfWeek.MONDAY).toString() }
    var weekStart by remember { mutableStateOf(currentWeekStart) }
    val scope = rememberCoroutineScope()
    val lifecycleOwner = context as? LifecycleOwner

    val runAutoSync: suspend (String) -> Unit = { accountId ->
        if (autoSyncInProgress) {
            if (accountId != autoSyncAccountId) pendingAutoSyncAccountId = accountId
        } else if (!restoreChecking && !loading && authenticated) {
            autoSyncInProgress = true
            autoSyncAccountId = accountId
            try {
                val summary = onAutoSyncActiveAccount(accountId, weekStart)
                if (summary != null && activeAccountId == accountId) {
                    mailboxCacheRevision++
                    syncDiagnostics = summary.diagnostics
                    if (summary.accountsUpdated > 0) {
                        syncNetworkDiagnostics = summary.networkDiagnostics
                    }
                    val snapshot = onAccountSnapshot()
                    accounts = snapshot.accounts
                    if (summary.accountsUpdated > 0) {
                        val cached = onLoadCachedDashboard(accountId, weekStart)
                        profileStatus = cached.profile?.displayName ?: context.getString(R.string.profile_cache_missing)
                        classMetadata = cached.classMetadata
                        classStatus = if (cached.classMetadata == null) context.getString(R.string.class_cache_missing) else context.getString(R.string.class_data_cached)
                        timetable = cached.timetable
                        timetableStatus = if (cached.timetable == null) context.getString(R.string.timetable_not_cached) else null
                        grades = cached.grades.orEmpty()
                        gradesStatus = if (cached.grades == null) context.getString(R.string.grades_not_cached) else null
                        homework = cached.homework.orEmpty()
                        announcements = cached.announcements.orEmpty()
                        announcementsStatus = if (cached.announcements == null) context.getString(R.string.announcements_not_cached) else null
                        homeworkStatus = if (cached.homework == null) context.getString(R.string.tasks_not_cached) else null
                        dashboardFreshness = onDashboardFreshness(weekStart)
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // Keep the already-rendered cache; a later lifecycle resume can retry after cooldown.
            } finally {
                autoSyncAccountId = null
                autoSyncInProgress = false
            }
        }
    }
    val latestAutoSync by rememberUpdatedState(runAutoSync)

    LaunchedEffect(autoSyncInProgress, pendingAutoSyncAccountId, activeAccountId, loading, authenticated) {
        val pending = pendingAutoSyncAccountId
        if (!autoSyncInProgress && pending != null) {
            pendingAutoSyncAccountId = null
            if (pending == activeAccountId && !loading && authenticated) {
                latestAutoSync(pending)
            }
        }
    }

    LaunchedEffect(restoreChecking, activeAccountId, loading, authenticated) {
        val accountId = activeAccountId
        if (!restoreChecking && !loading && authenticated && accountId != null) {
            latestAutoSync(accountId)
        }
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                val accountId = activeAccountId
                if (!restoreChecking && !loading && authenticated && accountId != null) {
                    scope.launch { latestAutoSync(accountId) }
                }
            }
        }
        lifecycleOwner?.lifecycle?.addObserver(observer)
        onDispose { lifecycleOwner?.lifecycle?.removeObserver(observer) }
    }

    LaunchedEffect(Unit) {
        try {
            val accountSnapshot = onAccountSnapshot()
            accounts = accountSnapshot.accounts
            activeAccountId = accountSnapshot.activeAccountId
            val restoreResult = onRestoreSession()
            if (activeAccountId != null) {
                val cached = onLoadCachedDashboard(activeAccountId!!, weekStart)
                authenticated = true
                restoredLocally = true
                profileStatus = cached.profile?.displayName ?: context.getString(R.string.profile_cache_missing)
                classMetadata = cached.classMetadata
                classStatus = if (cached.classMetadata == null) context.getString(R.string.class_cache_missing) else context.getString(R.string.class_data_cached)
                timetable = cached.timetable
                timetableStatus = if (cached.timetable == null) context.getString(R.string.timetable_not_cached) else null
                grades = cached.grades.orEmpty()
                gradesStatus = if (cached.grades == null) context.getString(R.string.grades_not_cached) else null
                homework = cached.homework.orEmpty()
                announcements = cached.announcements.orEmpty()
                announcementsStatus = if (cached.announcements == null) context.getString(R.string.announcements_not_cached) else null
                homeworkStatus = if (cached.homework == null) context.getString(R.string.tasks_not_cached) else null
                restoredStatus = when {
                    accountSnapshot.accounts.firstOrNull { it.accountId == activeAccountId }?.requiresLogin == true ->
                        context.getString(R.string.librus_reauth_needed_local)
                    restoreResult == SessionRestoreResult.RestoredLocally ||
                        restoreResult == SessionRestoreResult.RestoredAndValidated ->
                        context.getString(R.string.loaded_from_local_storage)
                    restoreResult == SessionRestoreResult.NoSavedSession ||
                        restoreResult == SessionRestoreResult.SessionExpired ->
                        context.getString(R.string.session_missing_local_available)
                    else -> context.getString(R.string.session_state_pending)
                }
            } else if (restoreResult == SessionRestoreResult.RestoredLocally ||
                restoreResult == SessionRestoreResult.RestoredAndValidated) {
                authenticated = true
                restoredLocally = true
                restoredStatus = context.getString(R.string.session_restored_cache_only)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            errorMessage = context.getString(R.string.local_data_load_failed)
        } finally {
            if (authenticated) dashboardFreshness = onDashboardFreshness(weekStart)
            restoreChecking = false
        }
    }

    LaunchedEffect(Unit) {
        appUpdateDownloadState = onAppUpdateDownloadState()
    }

    LaunchedEffect(dashboardTab) {
        if (dashboardTab == 4) appUpdateDownloadState = onAppUpdateDownloadState()
    }

    LaunchedEffect((appUpdateDownloadState as? AppUpdateDownloadState.Downloading)?.id) {
        if (appUpdateDownloadState is AppUpdateDownloadState.Downloading) {
            while (true) {
                delay(1000)
                val latest = onAppUpdateDownloadState()
                if (latest !is AppUpdateDownloadState.Downloading) {
                    if (latest is AppUpdateDownloadState.Downloaded) {
                        runCatching { onInstallAppUpdate() }
                    }
                    appUpdateDownloadState = latest
                    break
                }
                appUpdateDownloadState = latest
            }
        }
    }

    val refreshAll: () -> Unit = {
        if (!refreshingAll && refreshingModule == null) scope.launch {
            refreshingAll = true
            try {
                val summary = onRefreshAllAccounts(weekStart)
                syncDiagnostics = summary.diagnostics
                syncNetworkDiagnostics = summary.networkDiagnostics
                val postSyncSnapshot = onAccountSnapshot()
                accounts = postSyncSnapshot.accounts
                reauthQueue = postSyncSnapshot.accounts.filter { it.requiresLogin }
                reauthIndex = 0
                reauthLogin = ""
                reauthPassword = ""
                reauthError = null
                activeAccountId?.let { selectedId ->
                    val cached = onLoadCachedDashboard(selectedId, weekStart)
                    profileStatus = cached.profile?.displayName ?: context.getString(R.string.profile_cache_missing)
                    classMetadata = cached.classMetadata
                    classStatus = if (cached.classMetadata == null) context.getString(R.string.class_cache_missing) else context.getString(R.string.class_data_cached)
                    timetable = cached.timetable
                    timetableStatus = if (cached.timetable == null) context.getString(R.string.timetable_not_cached) else null
                    grades = cached.grades.orEmpty()
                    gradesStatus = if (cached.grades == null) context.getString(R.string.grades_not_cached) else null
                    homework = cached.homework.orEmpty()
                announcements = cached.announcements.orEmpty()
                announcementsStatus = if (cached.announcements == null) context.getString(R.string.announcements_not_cached) else null
                    homeworkStatus = if (cached.homework == null) context.getString(R.string.tasks_not_cached) else null
                }
                restoredStatus = context.getString(R.string.sync_all_accounts_summary, summary.accountsUpdated, summary.accountsNeedingLogin, summary.accountsUnavailable, summary.accountsAlreadySyncing)
                dashboardFreshness = onDashboardFreshness(weekStart)
            } finally {
                refreshingAll = false
            }
        }
    }

    val refreshModule: (String) -> Unit = { module ->
        val selectedAccountId = activeAccountId
        if (selectedAccountId != null && !refreshingAll && refreshingModule == null) {
            refreshingModule = module
            scope.launch {
                try {
                    val result = onRefreshModule(selectedAccountId, module, weekStart)
                    val accountLabel = accounts.firstOrNull { it.accountId == selectedAccountId }
                        ?.displayName.orEmpty().ifBlank { context.getString(R.string.account_label) }
                    val diagnosticModuleLabels = when (module) {
                        IndependentSyncModules.PROFILE -> setOf("Profil", "Профіль")
                        IndependentSyncModules.CLASS -> setOf("Klasa", "Клас")
                        IndependentSyncModules.TIMETABLE -> setOf("Plan lekcji", "Розклад")
                        IndependentSyncModules.GRADES -> setOf("Oceny", "Оцінки")
                        else -> setOf("Zadania", "Завдання")
                    }
                    syncDiagnostics = syncDiagnostics.filterNot {
                        it.accountLabel == accountLabel && it.module in diagnosticModuleLabels
                    } + result.diagnostics

                    val cached = onLoadCachedDashboard(selectedAccountId, weekStart)
                    profileStatus = cached.profile?.displayName ?: context.getString(R.string.profile_cache_missing)
                    classMetadata = cached.classMetadata
                    classStatus = if (cached.classMetadata == null) {
                        context.getString(R.string.class_cache_missing)
                    } else context.getString(R.string.class_data_cached)
                    timetable = cached.timetable
                    timetableStatus = if (cached.timetable == null) context.getString(R.string.timetable_not_cached) else null
                    grades = cached.grades.orEmpty()
                    gradesStatus = if (cached.grades == null) context.getString(R.string.grades_not_cached) else null
                    homework = cached.homework.orEmpty()
                    homeworkStatus = if (cached.homework == null) context.getString(R.string.tasks_not_cached) else null
                    announcements = cached.announcements.orEmpty()
                    announcementsStatus = if (cached.announcements == null) context.getString(R.string.announcements_not_cached) else null
                    val moduleLabelRes = when (module) {
                        IndependentSyncModules.PROFILE -> R.string.profile
                        IndependentSyncModules.CLASS -> R.string.school_class
                        IndependentSyncModules.TIMETABLE -> R.string.timetable
                        IndependentSyncModules.GRADES -> R.string.grades
                        else -> R.string.tasks
                    }
                    restoredStatus = context.getString(
                        if (result.updated) R.string.module_refresh_success else R.string.module_refresh_failed,
                        context.getString(moduleLabelRes)
                    )
                    accounts = onAccountSnapshot().accounts
                    dashboardFreshness = onDashboardFreshness(weekStart)
                } finally {
                    refreshingModule = null
                }
            }
        }
    }

    val selectAccount: (pl.mojaszkola.app.data.LibrusAccountEntry) -> Unit = { account ->
        if (!loading && account.accountId != activeAccountId) {
            loading = true
            scope.launch {
                try {
                    val restoreResult = onSelectAccount(account.accountId)
                    when (restoreResult) {
                        SessionRestoreResult.RestoredAndValidated,
                        SessionRestoreResult.SessionValidationUnavailable,
                        SessionRestoreResult.SessionValidationUnknown,
                        SessionRestoreResult.RestoredLocally,
                        SessionRestoreResult.NoSavedSession,
                        SessionRestoreResult.SessionExpired,
                        SessionRestoreResult.CatalogUnavailable -> {
                            activeAccountId = account.accountId
                            restoredLocally = false
                            restoredStatus = null
                            profileStatus = null
                            classStatus = null
                            timetable = null
                            timetableStatus = null
                            grades = emptyList()
                            gradesStatus = null
                            homework = emptyList()
                            announcements = emptyList()
                            announcementsStatus = null
                            homeworkStatus = null
                            authenticated = true
                            val refreshedAccountSnapshot = onAccountSnapshot()
                            accounts = refreshedAccountSnapshot.accounts
                            activeAccountId = refreshedAccountSnapshot.activeAccountId
                            val cached = onLoadCachedDashboard(account.accountId, weekStart)
                            profileStatus = cached.profile?.displayName ?: context.getString(R.string.profile_cache_missing)
                            classMetadata = cached.classMetadata
                            classStatus = if (cached.classMetadata == null) context.getString(R.string.class_cache_missing) else context.getString(R.string.class_data_cached)
                            timetable = cached.timetable
                            timetableStatus = if (cached.timetable == null) context.getString(R.string.timetable_not_cached) else null
                            grades = cached.grades.orEmpty()
                            gradesStatus = if (cached.grades == null) context.getString(R.string.grades_not_cached) else null
                            homework = cached.homework.orEmpty()
                announcements = cached.announcements.orEmpty()
                announcementsStatus = if (cached.announcements == null) context.getString(R.string.announcements_not_cached) else null
                            homeworkStatus = if (cached.homework == null) context.getString(R.string.tasks_not_cached) else null
                            restoredLocally = true
                            restoredStatus = when {
                                accounts.firstOrNull { it.accountId == account.accountId }?.requiresLogin == true ||
                                    restoreResult == SessionRestoreResult.NoSavedSession ||
                                    restoreResult == SessionRestoreResult.SessionExpired ->
                                    context.getString(R.string.account_switched_reauth)
                                else -> context.getString(R.string.account_switched_offline)
                            }
                            dashboardFreshness = onDashboardFreshness(weekStart)
                        }
                    }
                } finally {
                    loading = false
                }
            }
        }
    }

    MojaSzkolaTheme(darkTheme = darkTheme, childThemeColorId = childThemeColorId) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Scaffold(
                topBar = {
                    if (!restoreChecking && authenticated) {
                        MojaSzkolaTopBar(
                            accounts = accounts.mapIndexed { index, account ->
                                MojaSzkolaAccountOption(
                                    id = account.accountId,
                                    label = account.displayName.ifBlank { context.getString(R.string.account_number, index + 1) }
                                )
                            },
                            selectedAccountId = activeAccountId,
                            activeAccountLabel = accounts.firstOrNull { it.accountId == activeAccountId }
                                ?.displayName?.takeIf { it.isNotBlank() } ?: context.getString(R.string.profile),
                            accountSelectionEnabled = !loading,
                            languageOptions = listOf(
                                MojaSzkolaLanguageOption(AppLocale.POLISH, "PL", context.getString(R.string.language_polish_native)),
                                MojaSzkolaLanguageOption(AppLocale.UKRAINIAN, "UK", context.getString(R.string.language_ukrainian_native))
                            ),
                            selectedLanguageCode = AppLocale.language(context),
                            onAccountSelected = { accountId ->
                                accounts.firstOrNull { it.accountId == accountId }?.let(selectAccount)
                            },
                            onLanguageSelected = { languageCode -> AppLocale.setLanguage(context, languageCode) }
                        )
                    }
                },
                bottomBar = {
                    if (!restoreChecking && authenticated) {
                        Column {
                            if (dashboardTab == 3) {
                                HomeworkTypeSwitcher(
                                    items = homework,
                                    announcementsCount = announcements.size,
                                    selectedKind = selectedHomeworkKind,
                                    onSelected = { selectedHomeworkKind = it }
                                )
                            }
                            MojaSzkolaNavigationBar(
                                selectedTab = dashboardTab,
                                onTabSelected = { dashboardTab = it }
                            )
                        }
                    }
                }
            ) { contentPadding ->
            Column(
                Modifier.fillMaxSize().padding(contentPadding).verticalScroll(rememberScrollState()).padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Top
            ) {
                if (restoreChecking) {
                    CircularProgressIndicator()
                    Spacer(Modifier.height(12.dp))
                    Text(stringResource(R.string.loading_local_data))
                } else if (authenticated) {
                    if (dashboardTab == 4) {
                        accounts.forEachIndexed { index, account ->
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(
                                    modifier = Modifier.weight(1f).padding(vertical = 8.dp),
                                    verticalArrangement = Arrangement.spacedBy(2.dp)
                                ) {
                                    Text(
                                        (if (account.accountId == activeAccountId) "✓ " else "") +
                                            account.displayName.ifBlank { context.getString(R.string.account_number, index + 1) },
                                        style = MaterialTheme.typography.bodyMedium
                                    )
                                    if (account.requiresLogin) {
                                        Text(
                                            context.getString(R.string.librus_reauth_needed_local),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.error
                                        )
                                    }
                                }
                                TextButton(
                                    enabled = !loading,
                                    onClick = { pendingAccountRemoval = account }
                                ) { Text(stringResource(R.string.delete)) }
                            }
                        }
                        if (accounts.size < 3) {
                            Button(
                                modifier = Modifier.fillMaxWidth(),
                                onClick = { addingAccount = true; authenticated = false; errorMessage = null }
                            ) { Text(stringResource(R.string.add_child)) }
                        }
                    }
                    SchoolDashboardContent(
                        darkTheme = darkTheme,
                        onDarkThemeChange = { enabled ->
                            darkTheme = enabled
                            appearancePreferences.edit().putBoolean("dark_theme", enabled).apply()
                        },
                        childThemeColorId = childThemeColorId,
                        onChildThemeColorChange = { colorId ->
                            childThemeColorId = ChildThemePalette.resolve(colorId).id
                            activeAccountId?.let { accountId ->
                                appearancePreferences.edit()
                                    .putString(childThemePreferenceKey(accountId), childThemeColorId)
                                    .apply()
                            }
                        },
                        restoredStatus = restoredStatus,
                        restoredLocally = restoredLocally,
                        timetable = timetable,
                        timetableLoading = timetableLoading,
                        timetableStatus = timetableStatus,
                        weekStart = weekStart,
                        currentWeekStart = currentWeekStart,
                        grades = grades,
                        gradesLoading = gradesLoading,
                        gradesStatus = gradesStatus,
                        homework = homework,
                        homeworkLoading = homeworkLoading,
                        homeworkStatus = homeworkStatus,
                        announcements = announcements,
                        announcementsStatus = announcementsStatus,
                        profileStatus = profileStatus,
                        classStatus = classStatus,
                        classMetadata = classMetadata,
                        dashboardFreshness = dashboardFreshness,
                        timetableUpdatedAt = dashboardFreshness["timetable"],
                        syncDiagnostics = syncDiagnostics,
                        syncNetworkDiagnostics = syncNetworkDiagnostics,
                        refreshingAll = refreshingAll || refreshingModule != null,
                        refreshingModule = refreshingModule,
                        onRefreshAll = refreshAll,
                        onRefreshModule = refreshModule,
                        selectedTab = dashboardTab,
                        onTabSelected = { dashboardTab = it },
                        onOpenTasks = { kind -> selectedHomeworkKind = kind; dashboardTab = 3 },
                        childName = accounts.firstOrNull { it.accountId == activeAccountId }?.displayName.orEmpty(),
                        selectedHomeworkKind = selectedHomeworkKind,
                        activeAccountId = activeAccountId,
                        mailboxCacheRevision = mailboxCacheRevision,
                        onLoadAdditionalLessons = onLoadAdditionalLessons,
                        onSaveAdditionalLessons = onSaveAdditionalLessons,
                        onLoadMessagesInbox = onLoadMessagesInbox,
                        onLoadMessagesSent = onLoadMessagesSent,
                        onLoadMessageDetail = onLoadMessageDetail,
                        onLoadCachedMessages = onLoadCachedMessages,
                        onLoadCachedMessageDetail = onLoadCachedMessageDetail,
                        onCachedMessagesFresh = onCachedMessagesFresh,
                        onCachedMessageDetailFresh = onCachedMessageDetailFresh,
                        onLoadMessageReceiverGroups = onLoadMessageReceiverGroups,
                        onLoadMessageReceivers = onLoadMessageReceivers,
                        onSendMessage = onSendMessage,
                        onWeekChange = { targetWeek ->
                            weekStart = targetWeek
                            timetableStatus = null
                            scope.launch {
                                timetableLoading = true
                                try {
                                    val selectedAccountId = activeAccountId
                                    val cached = selectedAccountId?.let { onLoadCachedDashboard(it, targetWeek) }
                                    timetable = cached?.timetable
                                    timetableStatus = if (cached?.timetable == null) {
                                        context.getString(R.string.week_not_loaded)
                                    } else null
                                    dashboardFreshness = onDashboardFreshness(targetWeek)
                                } finally {
                                    timetableLoading = false
                                }
                            }
                        },
                        onRefreshTimetableWeek = {
                            val selectedAccountId = activeAccountId
                            if (selectedAccountId != null && !timetableLoading) scope.launch {
                                timetableLoading = true
                                timetableStatus = null
                                try {
                                    val refreshed = onLoadTimetableWeek(selectedAccountId, weekStart)
                                    val cached = onLoadCachedDashboard(selectedAccountId, weekStart)
                                    classMetadata = cached.classMetadata
                                    timetable = cached.timetable
                                    timetableStatus = when (resolveTimetableWeekRefreshStatus(refreshed, cached.timetable != null)) {
                                        TimetableWeekRefreshStatus.UPDATED -> null
                                        TimetableWeekRefreshStatus.CACHED_FALLBACK ->
                                            context.getString(R.string.timetable_refresh_failed)
                                        TimetableWeekRefreshStatus.NOT_AVAILABLE ->
                                            context.getString(R.string.timetable_download_failed)
                                    }
                                    dashboardFreshness = onDashboardFreshness(weekStart)
                                    accounts = onAccountSnapshot().accounts
                                } finally {
                                    timetableLoading = false
                                }
                            }
                        }
                    )
                    if (dashboardTab == 4) {
                        AppUpdateContent(
                            currentVersion = BuildConfig.VERSION_NAME,
                            checking = appUpdateChecking,
                            onCheck = {
                                if (!appUpdateChecking) scope.launch {
                                    appUpdateChecking = true
                                    try {
                                        appUpdateCheckResult = onCheckAppUpdate()
                                        showAppUpdateDialog = true
                                    } finally {
                                        appUpdateChecking = false
                                    }
                                }
                            }
                        )
                    }
                    if (dashboardTab == 4) {
                    Button(onClick = {
                        scope.launch {
                            onLogout()
                            val snapshot = onAccountSnapshot()
                            accounts = snapshot.accounts
                            activeAccountId = snapshot.activeAccountId
                            authenticated = false
                            restoredLocally = false
                            restoredStatus = null
                            syncDiagnostics = emptyList()
                            profileStatus = null
                            classStatus = null
                            timetable = null
                            timetableStatus = null
                            grades = emptyList()
                            gradesStatus = null
                            homework = emptyList()
                            announcements = emptyList()
                            announcementsStatus = null
                            homeworkStatus = null
                            errorMessage = null
                        }
                    }) { Text(stringResource(R.string.logout)) }
                    }
                } else {
                    if (addingAccount && activeAccountId != null) {
                        Button(onClick = {
                            scope.launch {
                                loading = true
                                try {
                                    val result = onSelectAccount(activeAccountId!!)
                                    if (result == SessionRestoreResult.RestoredAndValidated ||
                                        result == SessionRestoreResult.SessionValidationUnavailable ||
                                        result == SessionRestoreResult.SessionValidationUnknown ||
                                        result == SessionRestoreResult.RestoredLocally
                                    ) {
                                        authenticated = true
                                        addingAccount = false
                                        errorMessage = null
                                    } else {
                                        errorMessage = context.getString(R.string.previous_account_restore_failed)
                                    }
                                } finally { loading = false }
                            }
                        }) { Text(stringResource(R.string.cancel_adding)) }
                    }
                    OutlinedTextField(
                        value = login,
                        onValueChange = { login = it; errorMessage = null },
                        modifier = Modifier.fillMaxWidth().semantics { contentType = ContentType.Username },
                        label = { Text(stringResource(R.string.librus_login)) },
                        singleLine = true,
                        enabled = !loading && !restoreChecking,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text)
                    )
                    Spacer(Modifier.height(12.dp))
                    OutlinedTextField(
                        value = password,
                        onValueChange = { password = it; errorMessage = null },
                        modifier = Modifier.fillMaxWidth().semantics { contentType = ContentType.Password },
                        label = { Text(stringResource(R.string.password)) },
                        singleLine = true,
                        enabled = !loading,
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password)
                    )
                    errorMessage?.let {
                        Spacer(Modifier.height(12.dp))
                        Text(it, color = MaterialTheme.colorScheme.error)
                    }
                    Spacer(Modifier.height(20.dp))
                    Button(
                        onClick = {
                            if (login.isBlank() || password.isEmpty()) {
                                errorMessage = context.getString(R.string.enter_login_password)
                            } else {
                                loading = true
                                errorMessage = null
                                scope.launch {
                                    try {
                                        onLogin(login.trim(), password, null)
                                        // Ask Android Autofill to save credentials only after successful authentication.
                                        autofillManager?.commit()
                                        val snapshot = onAccountSnapshot()
                                        accounts = snapshot.accounts
                                        activeAccountId = snapshot.activeAccountId
                                        addingAccount = false
                                        authenticated = true
                                        password = ""
                                        activeAccountId?.let { selectedId ->
                                            val cached = onLoadCachedDashboard(selectedId, weekStart)
                                            profileStatus = cached.profile?.displayName ?: context.getString(R.string.profile_cache_missing)
                                            classMetadata = cached.classMetadata
                                            classStatus = if (cached.classMetadata == null) context.getString(R.string.class_cache_missing) else context.getString(R.string.class_data_cached)
                                            timetable = cached.timetable
                                            timetableStatus = if (cached.timetable == null) context.getString(R.string.timetable_not_cached) else null
                                            grades = cached.grades.orEmpty()
                                            gradesStatus = if (cached.grades == null) context.getString(R.string.grades_not_cached) else null
                                            homework = cached.homework.orEmpty()
                announcements = cached.announcements.orEmpty()
                announcementsStatus = if (cached.announcements == null) context.getString(R.string.announcements_not_cached) else null
                                            homeworkStatus = if (cached.homework == null) context.getString(R.string.tasks_not_cached) else null
                                        }
                                        restoredLocally = true
                                        restoredStatus = if (accounts.firstOrNull { it.accountId == activeAccountId }?.requiresLogin == true) {
                                            context.getString(R.string.librus_reauth_local_kept)
                                        } else {
                                            context.getString(R.string.initial_sync_complete)
                                        }
                                        dashboardFreshness = onDashboardFreshness(weekStart)
                                    } catch (cancelled: CancellationException) {
                                        throw cancelled
                                    } catch (_: LibrusLoginRejectedException) {
                                        errorMessage = context.getString(R.string.librus_login_rejected)
                                        diagnosticMessage = errorMessage
                                    } catch (_: LibrusSessionNotEstablishedException) {
                                        errorMessage = context.getString(R.string.session_not_established)
                                        diagnosticMessage = errorMessage
                                    } catch (_: IOException) {
                                        errorMessage = context.getString(R.string.login_network_error)
                                        diagnosticMessage = errorMessage
                                    } catch (error: Exception) {
                                        errorMessage = context.getString(R.string.login_failed_diagnostic)
                                        diagnosticMessage = context.getString(R.string.unexpected_login_error, error::class.java.simpleName)
                                    } finally {
                                        loading = false
                                    }
                                }
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                        enabled = !loading && !restoreChecking
                    ) {
                        if (loading) CircularProgressIndicator() else Text(stringResource(R.string.login))
                    }
                }
            }
            }
        }
    }
    if (showAppUpdateDialog) {
        when (val result = appUpdateCheckResult) {
            is AppUpdateCheckResult.Available -> {
                val release = result.release
                AlertDialog(
                    onDismissRequest = { showAppUpdateDialog = false },
                    title = { Text(stringResource(R.string.update_available)) },
                    text = {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(stringResource(R.string.new_version, release.version))
                            if (release.apkSize > 0) {
                                Text(
                                    stringResource(R.string.apk_size, "%.1f".format(java.util.Locale.ROOT, release.apkSize / (1024.0 * 1024.0))),
                                    style = MaterialTheme.typography.bodySmall
                                )
                            }
                        }
                    },
                    confirmButton = {
                        Button(
                            enabled = !appUpdateStartingDownload,
                            onClick = {
                                showAppUpdateDialog = false
                                scope.launch {
                                    appUpdateStartingDownload = true
                                    try {
                                        appUpdateDownloadState = onStartAppUpdateDownload(release)
                                    } finally {
                                        appUpdateStartingDownload = false
                                    }
                                }
                            }
                        ) { Text(stringResource(if (appUpdateStartingDownload) R.string.loading else R.string.update)) }
                    },
                    dismissButton = {
                        TextButton(onClick = { showAppUpdateDialog = false }) { Text(stringResource(R.string.later)) }
                    }
                )
            }
            AppUpdateCheckResult.UpToDate -> AlertDialog(
                onDismissRequest = { showAppUpdateDialog = false },
                title = { Text(stringResource(R.string.no_update_needed)) },
                text = { Text(stringResource(R.string.installed_latest_version, BuildConfig.VERSION_NAME)) },
                confirmButton = { TextButton(onClick = { showAppUpdateDialog = false }) { Text(stringResource(R.string.close)) } }
            )
            is AppUpdateCheckResult.Failed -> AlertDialog(
                onDismissRequest = { showAppUpdateDialog = false },
                title = { Text(stringResource(R.string.update_check_failed)) },
                text = { Text(result.message) },
                confirmButton = { TextButton(onClick = { showAppUpdateDialog = false }) { Text(stringResource(R.string.close)) } }
            )
            null -> showAppUpdateDialog = false
        }
    }
    reauthQueue.getOrNull(reauthIndex)?.let { account ->
        ReauthenticationDialog(
            accountName = account.displayName.ifBlank { context.getString(R.string.account_label) },
            login = reauthLogin,
            password = reauthPassword,
            errorMessage = reauthError,
            loading = reauthSubmitting,
            onLoginChange = { reauthLogin = it; reauthError = null },
            onPasswordChange = { reauthPassword = it; reauthError = null },
            onSkip = {
                reauthLogin = ""
                reauthPassword = ""
                reauthError = null
                val nextIndex = reauthIndex + 1
                if (nextIndex >= reauthQueue.size) {
                    reauthQueue = emptyList()
                    scope.launch {
                        val snapshot = onAccountSnapshot()
                        accounts = snapshot.accounts
                        val remaining = snapshot.accounts.count { it.requiresLogin }
                        restoredStatus = context.getString(R.string.reauth_skipped, remaining)
                    }
                } else {
                    reauthIndex = nextIndex
                }
            },
            onConfirm = {
                if (reauthLogin.isBlank() || reauthPassword.isEmpty()) {
                    reauthError = context.getString(R.string.enter_login_password)
                } else if (!reauthSubmitting) {
                    reauthSubmitting = true
                    reauthError = null
                    scope.launch {
                        try {
                            onLogin(reauthLogin.trim(), reauthPassword, account.accountId)
                            autofillManager?.commit()
                            val snapshot = onAccountSnapshot()
                            accounts = snapshot.accounts
                            activeAccountId = snapshot.activeAccountId
                            syncDiagnostics = clearSyncDiagnosticsForAccount(syncDiagnostics, account.displayName.ifBlank { context.getString(R.string.account_label) })
                            val cached = onLoadCachedDashboard(account.accountId, weekStart)
                            profileStatus = cached.profile?.displayName ?: context.getString(R.string.profile_cache_missing)
                            classMetadata = cached.classMetadata
                            classStatus = if (cached.classMetadata == null) context.getString(R.string.class_cache_missing) else context.getString(R.string.class_data_cached)
                            timetable = cached.timetable
                            timetableStatus = if (cached.timetable == null) context.getString(R.string.timetable_not_cached) else null
                            grades = cached.grades.orEmpty()
                            gradesStatus = if (cached.grades == null) context.getString(R.string.grades_not_cached) else null
                            homework = cached.homework.orEmpty()
                announcements = cached.announcements.orEmpty()
                announcementsStatus = if (cached.announcements == null) context.getString(R.string.announcements_not_cached) else null
                            homeworkStatus = if (cached.homework == null) context.getString(R.string.tasks_not_cached) else null
                            restoredLocally = true
                            reauthPassword = ""
                            reauthLogin = ""
                            reauthError = null
                            dashboardFreshness = onDashboardFreshness(weekStart)
                            val nextIndex = reauthIndex + 1
                            if (nextIndex >= reauthQueue.size) {
                                reauthQueue = emptyList()
                                val remaining = snapshot.accounts.count { it.requiresLogin }
                                restoredStatus = if (remaining == 0) {
                                    context.getString(R.string.reauth_completed)
                                } else {
                                    context.getString(R.string.reauth_remaining, remaining)
                                }
                            } else {
                                reauthIndex = nextIndex
                                restoredStatus = context.getString(R.string.reauth_next_account, account.displayName)
                            }
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: LibrusLoginRejectedException) {
                            reauthError = context.getString(R.string.librus_login_rejected)
                        } catch (_: LibrusSessionNotEstablishedException) {
                            reauthError = context.getString(R.string.reauth_session_failed)
                        } catch (_: IOException) {
                            reauthError = context.getString(R.string.login_network_error)
                        } catch (error: IllegalArgumentException) {
                            reauthError = if (error.message?.contains("does not match the selected account") == true) {
                                context.getString(R.string.account_login_mismatch)
                            } else {
                                context.getString(R.string.reauth_failed_credentials)
                            }
                        } catch (_: Exception) {
                            reauthError = context.getString(R.string.reauth_failed_network)
                        } finally {
                            reauthSubmitting = false
                        }
                    }
                }
            }
        )
    }
    pendingAccountRemoval?.let { account ->
        AlertDialog(
            onDismissRequest = { pendingAccountRemoval = null },
            title = { Text(stringResource(R.string.delete_account_title)) },
            text = {
                Text(stringResource(R.string.delete_account_confirmation))
            },
            confirmButton = {
                TextButton(
                    enabled = !loading,
                    onClick = {
                        pendingAccountRemoval = null
                        scope.launch {
                            loading = true
                            try {
                                val wasActive = account.accountId == activeAccountId
                                onRemoveAccount(account.accountId)
                                appearancePreferences.edit().remove(childThemePreferenceKey(account.accountId)).apply()
                                val snapshot = onAccountSnapshot()
                                accounts = snapshot.accounts
                                activeAccountId = snapshot.activeAccountId
                                if (wasActive) {
                                    authenticated = false
                                    restoredLocally = false
                                    restoredStatus = null
                                    profileStatus = null
                                    classStatus = null
                                    timetable = null
                                    timetableStatus = null
                                    grades = emptyList()
                                    gradesStatus = null
                                    homework = emptyList()
                            announcements = emptyList()
                            announcementsStatus = null
                                    homeworkStatus = null
                                    login = ""
                                    password = ""
                                    addingAccount = false

                                    val nextAccountId = snapshot.activeAccountId
                                    if (nextAccountId != null) {
                                        onSelectAccount(nextAccountId)
                                        authenticated = true
                                        val cached = onLoadCachedDashboard(nextAccountId, weekStart)
                                        profileStatus = cached.profile?.displayName ?: context.getString(R.string.profile_cache_missing)
                                        classMetadata = cached.classMetadata
                                        classStatus = if (cached.classMetadata == null) context.getString(R.string.class_cache_missing) else context.getString(R.string.class_data_cached)
                                        timetable = cached.timetable
                                        timetableStatus = if (cached.timetable == null) context.getString(R.string.timetable_not_cached) else null
                                        grades = cached.grades.orEmpty()
                                        gradesStatus = if (cached.grades == null) context.getString(R.string.grades_not_cached) else null
                                        homework = cached.homework.orEmpty()
                announcements = cached.announcements.orEmpty()
                announcementsStatus = if (cached.announcements == null) context.getString(R.string.announcements_not_cached) else null
                                        homeworkStatus = if (cached.homework == null) context.getString(R.string.tasks_not_cached) else null
                                        restoredLocally = true
                                        restoredStatus = context.getString(R.string.previous_account_deleted)
                                        dashboardFreshness = onDashboardFreshness(weekStart)
                                    }
                                }
                            } finally {
                                loading = false
                            }
                        }
                    }
                ) { Text(stringResource(R.string.delete)) }
            },
            dismissButton = {
                TextButton(onClick = { pendingAccountRemoval = null }) { Text(stringResource(R.string.cancel)) }
            }
        )
    }
    diagnosticMessage?.let { message ->
        AlertDialog(
            onDismissRequest = { diagnosticMessage = null },
            title = { Text(stringResource(R.string.diagnostics_title)) },
            text = { Text(message) },
            confirmButton = {
                TextButton(onClick = { diagnosticMessage = null }) { Text(stringResource(R.string.close)) }
            }
        )
    }
}



@Composable
private fun ReauthenticationDialog(
    accountName: String,
    login: String,
    password: String,
    errorMessage: String?,
    loading: Boolean,
    onLoginChange: (String) -> Unit,
    onPasswordChange: (String) -> Unit,
    onSkip: () -> Unit,
    onConfirm: () -> Unit
) {
    AlertDialog(
        onDismissRequest = { if (!loading) onSkip() },
        title = { Text(stringResource(R.string.reauth_dialog_title, accountName)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(stringResource(R.string.reauth_dialog_message))
                OutlinedTextField(
                    value = login,
                    onValueChange = onLoginChange,
                    modifier = Modifier.fillMaxWidth().semantics { contentType = ContentType.Username },
                    label = { Text(stringResource(R.string.librus_login)) },
                    singleLine = true,
                    enabled = !loading,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text)
                )
                OutlinedTextField(
                    value = password,
                    onValueChange = onPasswordChange,
                    modifier = Modifier.fillMaxWidth().semantics { contentType = ContentType.Password },
                    label = { Text(stringResource(R.string.password)) },
                    singleLine = true,
                    enabled = !loading,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password)
                )
                errorMessage?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                if (loading) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator()
                        Text(" " + stringResource(R.string.login_and_sync))
                    }
                }
            }
        },
        confirmButton = {
            Button(onClick = onConfirm, enabled = !loading) { Text(stringResource(R.string.login_and_sync_button)) }
        },
        dismissButton = {
            TextButton(onClick = onSkip, enabled = !loading) { Text(stringResource(R.string.skip)) }
        }
    )
}
