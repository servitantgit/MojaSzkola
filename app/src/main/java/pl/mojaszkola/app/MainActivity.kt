package pl.mojaszkola.app

import android.os.Bundle
import android.view.autofill.AutofillManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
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
import pl.mojaszkola.app.protocol.LibrusTimetableWeek
import pl.mojaszkola.app.protocol.SessionRestoreResult
import pl.mojaszkola.app.data.LibrusAccountRegistrySnapshot
import pl.mojaszkola.app.update.AppUpdateCheckResult
import pl.mojaszkola.app.update.AppUpdateContent
import pl.mojaszkola.app.update.AppUpdateDownloadState
import pl.mojaszkola.app.update.AppUpdateManager
import pl.mojaszkola.app.update.AppUpdateRelease

class MainActivity : ComponentActivity() {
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
                        if (container.librusAccountRegistry.snapshot().accounts.isEmpty()) {
                            LibrusAutoRefreshScheduler.cancel(applicationContext)
                        }
                    }
                },
                onAccountSnapshot = {
                    withContext(Dispatchers.IO) { container.librusAccountRegistry.snapshot() }
                },
                onLoadCachedDashboard = { accountId, weekStart ->
                    withContext(Dispatchers.IO) { container.loadCachedLibrusDashboard(accountId, weekStart) }
                },
                onRefreshAllAccounts = { weekStart ->
                    withContext(Dispatchers.IO) { container.refreshAllRegisteredAccounts(weekStart) }
                },
                onSelectAccount = { accountId ->
                    withContext(Dispatchers.IO) {
                        container.selectLibrusAccount(accountId)
                    }
                },
                onDashboardFreshness = { weekStart ->
                    withContext(Dispatchers.IO) {
                        val activeId = container.librusAccountRegistry.snapshot().activeAccountId
                        LibrusAutoRefreshScheduler.schedule(applicationContext)
                        container.dashboardFreshness(activeId, weekStart)
                    }
                },
                initialAutoRefreshHours = LibrusAutoRefreshScheduler.intervalHours(applicationContext),
                onSetAutoRefreshHours = { hours ->
                    withContext(Dispatchers.IO) {
                        LibrusAutoRefreshScheduler.setIntervalHours(applicationContext, hours)
                    }
                },
                onLogin = { login, password ->
                    withContext(Dispatchers.IO) {
                        val currentWeek = LocalDate.now().with(DayOfWeek.MONDAY).toString()
                        container.loginLibrusAccount(login, password, currentWeek).also {
                            LibrusAutoRefreshScheduler.schedule(applicationContext)
                        }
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
    onRefreshAllAccounts: suspend (String) -> LibrusSyncSummary,
    onSelectAccount: suspend (String) -> SessionRestoreResult,
    onDashboardFreshness: suspend (String) -> Map<String, Long?>,
    initialAutoRefreshHours: Int,
    onSetAutoRefreshHours: suspend (Int) -> Unit,
    onLogin: suspend (String, String) -> Unit,
    onCheckAppUpdate: suspend () -> AppUpdateCheckResult,
    onStartAppUpdateDownload: suspend (AppUpdateRelease) -> AppUpdateDownloadState,
    onAppUpdateDownloadState: suspend () -> AppUpdateDownloadState?,
    onInstallAppUpdate: () -> String?
) {
    val autofillManager = LocalContext.current.getSystemService(AutofillManager::class.java)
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
    var pendingAccountRemoval by remember { mutableStateOf<pl.mojaszkola.app.data.LibrusAccountEntry?>(null) }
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
    var classStatus by remember { mutableStateOf<String?>(null) }
    var timetable by remember { mutableStateOf<LibrusTimetableWeek?>(null) }
    var timetableLoading by remember { mutableStateOf(false) }
    var timetableStatus by remember { mutableStateOf<String?>(null) }
    var dashboardFreshness by remember { mutableStateOf<Map<String, Long?>>(emptyMap()) }
    var refreshingAll by remember { mutableStateOf(false) }
    var autoRefreshHours by remember { mutableIntStateOf(initialAutoRefreshHours) }
    var appUpdateCheckResult by remember { mutableStateOf<AppUpdateCheckResult?>(null) }
    var appUpdateDownloadState by remember { mutableStateOf<AppUpdateDownloadState?>(null) }
    var appUpdateChecking by remember { mutableStateOf(false) }
    var appUpdateStartingDownload by remember { mutableStateOf(false) }
    var appUpdateInstallMessage by remember { mutableStateOf<String?>(null) }
    var showAppUpdateDialog by remember { mutableStateOf(false) }
    val currentWeekStart = remember { LocalDate.now().with(DayOfWeek.MONDAY).toString() }
    var weekStart by remember { mutableStateOf(currentWeekStart) }
    val scope = rememberCoroutineScope()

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
                profileStatus = cached.profile?.displayName ?: "Профіль: локальні дані відсутні."
                classStatus = if (cached.classMetadata == null) "Клас: локальні дані відсутні." else "Дані класу з кешу."
                timetable = cached.timetable
                timetableStatus = if (cached.timetable == null) "Розклад цього тижня ще не кешовано." else null
                grades = cached.grades.orEmpty()
                gradesStatus = if (cached.grades == null) "Оцінки ще не кешовано." else null
                homework = cached.homework.orEmpty()
                homeworkStatus = if (cached.homework == null) "Завдання ще не кешовано." else null
                restoredStatus = when {
                    accountSnapshot.accounts.firstOrNull { it.accountId == activeAccountId }?.requiresLogin == true ->
                        "Librus потребує повторного входу для синхронізації. Локальні дані доступні."
                    restoreResult == SessionRestoreResult.RestoredLocally ||
                        restoreResult == SessionRestoreResult.RestoredAndValidated ->
                        "Дані завантажено з локального сховища. Звернення до Librus не виконувалося."
                    restoreResult == SessionRestoreResult.NoSavedSession ||
                        restoreResult == SessionRestoreResult.SessionExpired ->
                        "Сесія відсутня або завершилася. Локальні дані доступні; для синхронізації потрібен повторний вхід."
                    else -> "Локальні дані доступні. Стан сесії буде визначено під час наступної синхронізації."
                }
            } else if (restoreResult == SessionRestoreResult.RestoredLocally ||
                restoreResult == SessionRestoreResult.RestoredAndValidated) {
                authenticated = true
                restoredLocally = true
                restoredStatus = "Сесію відновлено локально. Дані завантажуються лише з кешу."
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            errorMessage = "Не вдалося завантажити локальні дані MojaSzkola."
        } finally {
            if (authenticated) dashboardFreshness = onDashboardFreshness(weekStart)
            restoreChecking = false
        }
    }

    LaunchedEffect(Unit) {
        appUpdateDownloadState = onAppUpdateDownloadState()
        appUpdateChecking = true
        try {
            val result = onCheckAppUpdate()
            appUpdateCheckResult = result
            if (result is AppUpdateCheckResult.Available &&
                appUpdateDownloadState !is AppUpdateDownloadState.Downloading &&
                appUpdateDownloadState !is AppUpdateDownloadState.Downloaded) {
                showAppUpdateDialog = true
            }
        } finally {
            appUpdateChecking = false
        }
    }

    LaunchedEffect(dashboardTab) {
        if (dashboardTab == 4 && appUpdateCheckResult == null && !appUpdateChecking) {
            appUpdateChecking = true
            try {
                appUpdateCheckResult = onCheckAppUpdate()
            } finally {
                appUpdateChecking = false
            }
        }
        if (dashboardTab == 4) appUpdateDownloadState = onAppUpdateDownloadState()
    }

    LaunchedEffect((appUpdateDownloadState as? AppUpdateDownloadState.Downloading)?.id) {
        if (appUpdateDownloadState is AppUpdateDownloadState.Downloading) {
            while (true) {
                delay(1000)
                val latest = onAppUpdateDownloadState()
                if (latest !is AppUpdateDownloadState.Downloading) {
                    if (latest is AppUpdateDownloadState.Downloaded) {
                        appUpdateInstallMessage = runCatching { onInstallAppUpdate() }
                            .getOrElse { "Не вдалося відкрити системне встановлення Android." }
                    }
                    appUpdateDownloadState = latest
                    break
                }
                appUpdateDownloadState = latest
            }
        }
    }

    MaterialTheme {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Scaffold(
                bottomBar = {
                    if (!restoreChecking && authenticated) {
                        Column {
                            if (dashboardTab == 3) {
                                HomeworkTypeSwitcher(
                                    items = homework,
                                    selectedKind = selectedHomeworkKind,
                                    onSelected = { selectedHomeworkKind = it }
                                )
                            }
                            DashboardNavigationBar(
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
                verticalArrangement = Arrangement.Center
            ) {
                Text("MojaSzkola", style = MaterialTheme.typography.headlineMedium)
                Spacer(Modifier.height(24.dp))
                if (restoreChecking) {
                    CircularProgressIndicator()
                    Spacer(Modifier.height(12.dp))
                    Text("Завантаження локальних даних…")
                } else if (authenticated) {
                    if (dashboardTab == 4) {
                    accounts.forEachIndexed { index, account ->
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                        Button(
                            modifier = Modifier.weight(1f),
                            enabled = !loading && account.accountId != activeAccountId,
                            onClick = {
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
                                                homeworkStatus = null
                                                authenticated = true
                                                val refreshedAccountSnapshot = onAccountSnapshot()
                                                accounts = refreshedAccountSnapshot.accounts
                                                activeAccountId = refreshedAccountSnapshot.activeAccountId
                                                val cached = onLoadCachedDashboard(account.accountId, weekStart)
                                                profileStatus = cached.profile?.displayName ?: "Профіль: локальні дані відсутні."
                                                classStatus = if (cached.classMetadata == null) "Клас: локальні дані відсутні." else "Дані класу з кешу."
                                                timetable = cached.timetable
                                                timetableStatus = if (cached.timetable == null) "Розклад цього тижня ще не кешовано." else null
                                                grades = cached.grades.orEmpty()
                                                gradesStatus = if (cached.grades == null) "Оцінки ще не кешовано." else null
                                                homework = cached.homework.orEmpty()
                                                homeworkStatus = if (cached.homework == null) "Завдання ще не кешовано." else null
                                                restoredLocally = true
                                                restoredStatus = when {
                                                    accounts.firstOrNull { it.accountId == account.accountId }?.requiresLogin == true ||
                                                        restoreResult == SessionRestoreResult.NoSavedSession ||
                                                        restoreResult == SessionRestoreResult.SessionExpired ->
                                                        "Акаунт перемкнено. Кеш доступний; для синхронізації потрібен повторний вхід."
                                                    else -> "Акаунт перемкнено без звернення до Librus. Показано локальний кеш."
                                                }
                                            }
                                        }
                                    } finally {
                                        loading = false
                                    }
                                }
                            }
                        ) {
                            Text((if (account.accountId == activeAccountId) "✓ " else "") +
                                account.displayName.ifBlank { "Обліковий запис ${index + 1}" })
                        }
                        TextButton(
                            enabled = !loading,
                            onClick = { pendingAccountRemoval = account }
                        ) { Text("Видалити") }
                        }
                    }
                    if (accounts.size < 3) {
                        Button(
                            modifier = Modifier.fillMaxWidth(),
                            onClick = { addingAccount = true; authenticated = false; errorMessage = null }
                        ) { Text("Додати дитину") }
                    }
                    }
                    SchoolDashboardContent(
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
                        profileStatus = profileStatus,
                        classStatus = classStatus,
                        dashboardFreshness = dashboardFreshness,
                        refreshingAll = refreshingAll,
                        autoRefreshHours = autoRefreshHours,
                        onAutoRefreshHoursChange = { hours ->
                            autoRefreshHours = hours
                            scope.launch { onSetAutoRefreshHours(hours) }
                        },
                        onRefreshAll = {
                            if (!refreshingAll) scope.launch {
                                refreshingAll = true
                                try {
                                    val summary = onRefreshAllAccounts(weekStart)
                                    activeAccountId?.let { selectedId ->
                                        val cached = onLoadCachedDashboard(selectedId, weekStart)
                                        profileStatus = cached.profile?.displayName ?: "Профіль: локальні дані відсутні."
                                        classStatus = if (cached.classMetadata == null) "Клас: локальні дані відсутні." else "Дані класу з кешу."
                                        timetable = cached.timetable
                                        timetableStatus = if (cached.timetable == null) "Розклад цього тижня ще не кешовано." else null
                                        grades = cached.grades.orEmpty()
                                        gradesStatus = if (cached.grades == null) "Оцінки ще не кешовано." else null
                                        homework = cached.homework.orEmpty()
                                        homeworkStatus = if (cached.homework == null) "Завдання ще не кешовано." else null
                                    }
                                    restoredStatus = "Синхронізація всіх акаунтів: оновлено " + summary.accountsUpdated +
                                        ", потрібен повторний вхід " + summary.accountsNeedingLogin +
                                        ", тимчасово недоступні " + summary.accountsUnavailable +
                                        ", уже синхронізуються " + summary.accountsAlreadySyncing + "."
                                    dashboardFreshness = onDashboardFreshness(weekStart)
                                } finally {
                                    refreshingAll = false
                                }
                            }
                        },
                        selectedTab = dashboardTab,
                        onTabSelected = { dashboardTab = it },
                        childName = accounts.firstOrNull { it.accountId == activeAccountId }?.displayName.orEmpty(),
                        selectedHomeworkKind = selectedHomeworkKind,
                        onWeekChange = { targetWeek ->
                            weekStart = targetWeek
                            timetableStatus = null
                            scope.launch {
                                timetableLoading = true
                                try {
                                    val cached = activeAccountId?.let { onLoadCachedDashboard(it, targetWeek) }
                                    timetable = cached?.timetable
                                    timetableStatus = if (cached?.timetable == null) "Цей тиждень ще не завантажено. Натисніть «Підтягнути з Librus» для синхронізації." else null
                                    dashboardFreshness = onDashboardFreshness(targetWeek)
                                } finally {
                                    timetableLoading = false
                                }
                            }
                        }
                    )
                    if (dashboardTab == 4) {
                        AppUpdateContent(
                            currentVersion = BuildConfig.VERSION_NAME,
                            checkResult = appUpdateCheckResult,
                            downloadState = appUpdateDownloadState,
                            checking = appUpdateChecking,
                            startingDownload = appUpdateStartingDownload,
                            installMessage = appUpdateInstallMessage,
                            onCheck = {
                                if (!appUpdateChecking) scope.launch {
                                    appUpdateChecking = true
                                    appUpdateInstallMessage = null
                                    try {
                                        appUpdateCheckResult = onCheckAppUpdate()
                                        appUpdateDownloadState = onAppUpdateDownloadState()
                                    } finally {
                                        appUpdateChecking = false
                                    }
                                }
                            },
                            onDownload = { release ->
                                if (!appUpdateStartingDownload) scope.launch {
                                    appUpdateStartingDownload = true
                                    appUpdateInstallMessage = null
                                    try {
                                        appUpdateDownloadState = onStartAppUpdateDownload(release)
                                    } finally {
                                        appUpdateStartingDownload = false
                                    }
                                }
                            },
                            onInstall = {
                                appUpdateInstallMessage = onInstallAppUpdate()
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
                            profileStatus = null
                            classStatus = null
                            timetable = null
                            timetableStatus = null
                            grades = emptyList()
                            gradesStatus = null
                            homework = emptyList()
                            homeworkStatus = null
                            errorMessage = null
                        }
                    }) { Text("Вийти") }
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
                                        errorMessage = "Не вдалося повернутися до попереднього облікового запису."
                                    }
                                } finally { loading = false }
                            }
                        }) { Text("Скасувати додавання") }
                    }
                    OutlinedTextField(
                        value = login,
                        onValueChange = { login = it; errorMessage = null },
                        modifier = Modifier.fillMaxWidth().semantics { contentType = ContentType.Username },
                        label = { Text("Логін Librus") },
                        singleLine = true,
                        enabled = !loading && !restoreChecking,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text)
                    )
                    Spacer(Modifier.height(12.dp))
                    OutlinedTextField(
                        value = password,
                        onValueChange = { password = it; errorMessage = null },
                        modifier = Modifier.fillMaxWidth().semantics { contentType = ContentType.Password },
                        label = { Text("Пароль") },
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
                                errorMessage = "Введіть логін і пароль."
                            } else {
                                loading = true
                                errorMessage = null
                                scope.launch {
                                    try {
                                        onLogin(login.trim(), password)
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
                                            profileStatus = cached.profile?.displayName ?: "Профіль: локальні дані відсутні."
                                            classStatus = if (cached.classMetadata == null) "Клас: локальні дані відсутні." else "Дані класу з кешу."
                                            timetable = cached.timetable
                                            timetableStatus = if (cached.timetable == null) "Розклад цього тижня ще не кешовано." else null
                                            grades = cached.grades.orEmpty()
                                            gradesStatus = if (cached.grades == null) "Оцінки ще не кешовано." else null
                                            homework = cached.homework.orEmpty()
                                            homeworkStatus = if (cached.homework == null) "Завдання ще не кешовано." else null
                                        }
                                        restoredLocally = true
                                        restoredStatus = if (accounts.firstOrNull { it.accountId == activeAccountId }?.requiresLogin == true) {
                                            "Librus потребує повторного входу для синхронізації. Локальні дані залишаються доступними."
                                        } else {
                                            "Початкову синхронізацію виконано. Дані збережено локально."
                                        }
                                        dashboardFreshness = onDashboardFreshness(weekStart)
                                    } catch (cancelled: CancellationException) {
                                        throw cancelled
                                    } catch (_: LibrusLoginRejectedException) {
                                        errorMessage = "Librus не прийняв логін або пароль. Перевірте облікові дані."
                                        diagnosticMessage = errorMessage
                                    } catch (_: LibrusSessionNotEstablishedException) {
                                        errorMessage = "Не вдалося підтвердити сесію Librus: після входу не отримано повний набір сесійних cookie."
                                        diagnosticMessage = errorMessage
                                    } catch (_: IOException) {
                                        errorMessage = "Помилка мережі під час входу до Librus. Перевірте інтернет або спробуйте пізніше."
                                        diagnosticMessage = errorMessage
                                    } catch (error: Exception) {
                                        errorMessage = "Не вдалося виконати вхід. Перевірте діагностичне повідомлення."
                                        diagnosticMessage = "Неочікувана помилка під час входу. Тип: ${error::class.java.simpleName}. Текст помилки не містить даних відповіді сервера."
                                    } finally {
                                        loading = false
                                    }
                                }
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                        enabled = !loading && !restoreChecking
                    ) {
                        if (loading) CircularProgressIndicator() else Text("Увійти")
                    }
                }
            }
            }
        }
    }
    if (showAppUpdateDialog) {
        val release = (appUpdateCheckResult as? AppUpdateCheckResult.Available)?.release
        if (release != null) {
            AlertDialog(
                onDismissRequest = { showAppUpdateDialog = false },
                title = { Text("Доступне оновлення MojaSzkola") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("Нова версія ${release.version}")
                        if (release.name.isNotBlank()) Text(release.name, style = MaterialTheme.typography.bodySmall)
                        if (release.apkSize > 0) {
                            Text(
                                "Розмір: %.1f МБ".format(java.util.Locale.ROOT, release.apkSize / (1024.0 * 1024.0)),
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                        Text("Після завантаження Android відкриє системне підтвердження встановлення. Android збереже локальні дані й акаунти, якщо оновлення має той самий підпис і пакет застосунку.")
                    }
                },
                confirmButton = {
                    Button(
                        enabled = !appUpdateStartingDownload,
                        onClick = {
                            showAppUpdateDialog = false
                            scope.launch {
                                appUpdateStartingDownload = true
                                appUpdateInstallMessage = null
                                try {
                                    appUpdateDownloadState = onStartAppUpdateDownload(release)
                                } finally {
                                    appUpdateStartingDownload = false
                                }
                            }
                        }
                    ) { Text(if (appUpdateStartingDownload) "Початок завантаження…" else "Оновити") }
                },
                dismissButton = {
                    TextButton(onClick = { showAppUpdateDialog = false }) { Text("Пізніше") }
                }
            )
        } else {
            showAppUpdateDialog = false
        }
    }
    pendingAccountRemoval?.let { account ->
        AlertDialog(
            onDismissRequest = { pendingAccountRemoval = null },
            title = { Text("Видалити обліковий запис?") },
            text = {
                Text("Буде видалено сесію та локальний кеш цього облікового запису. Інші облікові записи не зміняться.")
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
                                    homeworkStatus = null
                                    login = ""
                                    password = ""
                                    addingAccount = false

                                    val nextAccountId = snapshot.activeAccountId
                                    if (nextAccountId != null) {
                                        onSelectAccount(nextAccountId)
                                        authenticated = true
                                        val cached = onLoadCachedDashboard(nextAccountId, weekStart)
                                        profileStatus = cached.profile?.displayName ?: "Профіль: локальні дані відсутні."
                                        classStatus = if (cached.classMetadata == null) "Клас: локальні дані відсутні." else "Дані класу з кешу."
                                        timetable = cached.timetable
                                        timetableStatus = if (cached.timetable == null) "Розклад цього тижня ще не кешовано." else null
                                        grades = cached.grades.orEmpty()
                                        gradesStatus = if (cached.grades == null) "Оцінки ще не кешовано." else null
                                        homework = cached.homework.orEmpty()
                                        homeworkStatus = if (cached.homework == null) "Завдання ще не кешовано." else null
                                        restoredLocally = true
                                        restoredStatus = "Попередній обліковий запис видалено. Відкрито локальні дані наступного."
                                        dashboardFreshness = onDashboardFreshness(weekStart)
                                    }
                                }
                            } finally {
                                loading = false
                            }
                        }
                    }
                ) { Text("Видалити") }
            },
            dismissButton = {
                TextButton(onClick = { pendingAccountRemoval = null }) { Text("Скасувати") }
            }
        )
    }
    diagnosticMessage?.let { message ->
        AlertDialog(
            onDismissRequest = { diagnosticMessage = null },
            title = { Text("Діагностика MojaSzkola") },
            text = { Text(message) },
            confirmButton = {
                TextButton(onClick = { diagnosticMessage = null }) { Text("Закрити") }
            }
        )
    }
}

