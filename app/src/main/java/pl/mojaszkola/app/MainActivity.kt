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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.TextButton
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Scaffold
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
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
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.shape.RoundedCornerShape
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


private fun blendThemeColor(base: Color, tint: Color, amount: Float): Color = Color(
    red = base.red + (tint.red - base.red) * amount,
    green = base.green + (tint.green - base.green) * amount,
    blue = base.blue + (tint.blue - base.blue) * amount,
    alpha = base.alpha + (tint.alpha - base.alpha) * amount
)

private fun childColorScheme(base: ColorScheme, option: ChildThemeColor, darkTheme: Boolean): ColorScheme {
    val accent = if (darkTheme) option.darkAccent else option.lightAccent
    val onAccent = if (darkTheme) Color(0xFF17202B) else Color.White
    return base.copy(
        primary = accent,
        onPrimary = onAccent,
        primaryContainer = blendThemeColor(base.primaryContainer, accent, if (darkTheme) 0.34f else 0.22f),
        onPrimaryContainer = base.onSurface,
        secondary = accent,
        onSecondary = onAccent,
        secondaryContainer = blendThemeColor(base.surfaceVariant, accent, 0.22f),
        onSecondaryContainer = base.onSurface,
        background = blendThemeColor(base.background, accent, if (darkTheme) 0.075f else 0.055f),
        surface = blendThemeColor(base.surface, accent, if (darkTheme) 0.055f else 0.035f),
        surfaceVariant = blendThemeColor(base.surfaceVariant, accent, if (darkTheme) 0.16f else 0.11f),
        outline = blendThemeColor(base.outline, accent, 0.2f),
        surfaceTint = accent
    )
}

private fun childThemePreferenceKey(accountId: String): String = "child_theme_$accountId"

private val MojaSzkolaColorScheme = lightColorScheme(
    primary = Color(0xFF586AF5), onPrimary = Color.White,
    primaryContainer = Color(0xFFE8EBFF), onPrimaryContainer = Color(0xFF26347F),
    secondary = Color(0xFF3FAF91), onSecondary = Color.White,
    tertiary = Color(0xFFE99455),
    background = Color(0xFFF4F6FC), onBackground = Color(0xFF1D2943),
    surface = Color.White, onSurface = Color(0xFF1D2943),
    surfaceVariant = Color(0xFFEDF0F7), onSurfaceVariant = Color(0xFF78839B),
    outline = Color(0xFFDCE2EF), error = Color(0xFFD95F66)
)
private val MojaSzkolaDarkColorScheme = darkColorScheme(
    primary = Color(0xFFADB7FF), onPrimary = Color(0xFF17245F),
    primaryContainer = Color(0xFF35447F), onPrimaryContainer = Color(0xFFE2E6FF),
    secondary = Color(0xFF80D8BC), onSecondary = Color(0xFF063B2D),
    secondaryContainer = Color(0xFF205846), onSecondaryContainer = Color(0xFFB8F2DC),
    tertiary = Color(0xFFFFB978), onTertiary = Color(0xFF492400),
    tertiaryContainer = Color(0xFF70451F), onTertiaryContainer = Color(0xFFFFDCC0),
    background = Color(0xFF111522), onBackground = Color(0xFFE8ECF7),
    surface = Color(0xFF191F2E), onSurface = Color(0xFFE8ECF7),
    surfaceVariant = Color(0xFF252D40), onSurfaceVariant = Color(0xFFB0BAD0),
    outline = Color(0xFF414B62), error = Color(0xFFFFB4AB)
)
private val MojaSzkolaShapes = Shapes(
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(19.dp),
    large = RoundedCornerShape(26.dp)
)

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
                onLoadAdditionalLessons = { accountId ->
                    withContext(Dispatchers.IO) { container.loadAdditionalLessons(accountId) }
                },
                onSaveAdditionalLessons = { accountId, lessons ->
                    withContext(Dispatchers.IO) { container.saveAdditionalLessons(accountId, lessons) }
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
    onRefreshAllAccounts: suspend (String) -> LibrusSyncSummary,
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
    var classStatus by remember { mutableStateOf<String?>(null) }
    var timetable by remember { mutableStateOf<LibrusTimetableWeek?>(null) }
    var timetableLoading by remember { mutableStateOf(false) }
    var timetableStatus by remember { mutableStateOf<String?>(null) }
    var dashboardFreshness by remember { mutableStateOf<Map<String, Long?>>(emptyMap()) }
    var refreshingAll by remember { mutableStateOf(false) }
    var syncDiagnostics by remember { mutableStateOf<List<SyncDiagnostic>>(emptyList()) }
    var appUpdateCheckResult by remember { mutableStateOf<AppUpdateCheckResult?>(null) }
    var appUpdateDownloadState by remember { mutableStateOf<AppUpdateDownloadState?>(null) }
    var appUpdateChecking by remember { mutableStateOf(false) }
    var appUpdateStartingDownload by remember { mutableStateOf(false) }
    var showAppUpdateDialog by remember { mutableStateOf(false) }
    var accountMenuExpanded by remember { mutableStateOf(false) }
    var languageMenuExpanded by remember { mutableStateOf(false) }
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
        if (!refreshingAll) scope.launch {
            refreshingAll = true
            try {
                val summary = onRefreshAllAccounts(weekStart)
                syncDiagnostics = summary.diagnostics
                val postSyncSnapshot = onAccountSnapshot()
                accounts = postSyncSnapshot.accounts
                reauthQueue = postSyncSnapshot.accounts.filter { it.requiresLogin }
                reauthIndex = 0
                reauthLogin = ""
                reauthPassword = ""
                reauthError = null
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
    }

    val selectAccount: (pl.mojaszkola.app.data.LibrusAccountEntry) -> Unit = { account ->
        if (!loading && account.accountId != activeAccountId) {
            accountMenuExpanded = false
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
                                    "Акаунт перемкнуто. Кеш доступний; для синхронізації потрібен повторний вхід."
                                else -> "Акаунт перемкнуто без звернення до Librus. Показано локальний кеш."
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

    val baseColorScheme = if (darkTheme) MojaSzkolaDarkColorScheme else MojaSzkolaColorScheme
    val activeColorScheme = childColorScheme(baseColorScheme, ChildThemePalette.resolve(childThemeColorId), darkTheme)
    MaterialTheme(colorScheme = activeColorScheme, shapes = MojaSzkolaShapes) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Scaffold(
                topBar = {
                    if (!restoreChecking && authenticated) {
                        Row(
                            modifier = Modifier.fillMaxWidth().statusBarsPadding().height(56.dp).padding(horizontal = 16.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(modifier = Modifier.weight(1f)) {
                                val activeAccount = accounts.firstOrNull { it.accountId == activeAccountId }
                                if (accounts.size > 1) {
                                    TextButton(
                                        onClick = { accountMenuExpanded = true },
                                        enabled = !loading
                                    ) {
                                        Text(
                                            (activeAccount?.displayName?.takeIf { it.isNotBlank() } ?: "Профіль") + "  ⌄",
                                            maxLines = 1
                                        )
                                    }
                                } else {
                                    Text(
                                        activeAccount?.displayName?.takeIf { it.isNotBlank() } ?: "Профіль",
                                        style = MaterialTheme.typography.titleMedium,
                                        maxLines = 1
                                    )
                                }
                                DropdownMenu(
                                    expanded = accountMenuExpanded,
                                    onDismissRequest = { accountMenuExpanded = false }
                                ) {
                                    accounts.forEachIndexed { index, account ->
                                        DropdownMenuItem(
                                            text = {
                                                Text(
                                                    (if (account.accountId == activeAccountId) "✓ " else "") +
                                                        account.displayName.ifBlank { "Обліковий запис ${index + 1}" }
                                                )
                                            },
                                            enabled = !loading,
                                            onClick = {
                                                if (account.accountId == activeAccountId) {
                                                    accountMenuExpanded = false
                                                } else {
                                                    selectAccount(account)
                                                }
                                            }
                                        )
                                    }
                                }
                            }
                            Box {
                                TextButton(onClick = { languageMenuExpanded = true }) {
                                    Text(if (AppLocale.language(context) == AppLocale.POLISH) "PL  ⌄" else "UK  ⌄")
                                }
                                DropdownMenu(
                                    expanded = languageMenuExpanded,
                                    onDismissRequest = { languageMenuExpanded = false }
                                ) {
                                    DropdownMenuItem(
                                        text = { Text("Polski") },
                                        onClick = {
                                            languageMenuExpanded = false
                                            AppLocale.setLanguage(context, AppLocale.POLISH)
                                        }
                                    )
                                    DropdownMenuItem(
                                        text = { Text("Українська") },
                                        onClick = {
                                            languageMenuExpanded = false
                                            AppLocale.setLanguage(context, AppLocale.UKRAINIAN)
                                        }
                                    )
                                }
                            }
                        }
                    }
                },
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
                verticalArrangement = Arrangement.Top
            ) {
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
                                Column(
                                    modifier = Modifier.weight(1f).padding(vertical = 8.dp),
                                    verticalArrangement = Arrangement.spacedBy(2.dp)
                                ) {
                                    Text(
                                        (if (account.accountId == activeAccountId) "✓ " else "") +
                                            account.displayName.ifBlank { "Обліковий запис ${index + 1}" },
                                        style = MaterialTheme.typography.bodyMedium
                                    )
                                    if (account.requiresLogin) {
                                        Text(
                                            "Потрібен повторний вхід для синхронізації",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.error
                                        )
                                    }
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
                        profileStatus = profileStatus,
                        classStatus = classStatus,
                        dashboardFreshness = dashboardFreshness,
                        timetableUpdatedAt = dashboardFreshness["timetable"],
                        syncDiagnostics = syncDiagnostics,
                        refreshingAll = refreshingAll,
                        onRefreshAll = refreshAll,
                        selectedTab = dashboardTab,
                        onTabSelected = { dashboardTab = it },
                        childName = accounts.firstOrNull { it.accountId == activeAccountId }?.displayName.orEmpty(),
                        selectedHomeworkKind = selectedHomeworkKind,
                        activeAccountId = activeAccountId,
                        onLoadAdditionalLessons = onLoadAdditionalLessons,
                        onSaveAdditionalLessons = onSaveAdditionalLessons,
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
                                        "Цей тиждень ще не завантажено. Натисніть «Завантажити тиждень», щоб отримати дані."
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
                                    timetable = cached.timetable
                                    timetableStatus = when (resolveTimetableWeekRefreshStatus(refreshed, cached.timetable != null)) {
                                        TimetableWeekRefreshStatus.UPDATED -> null
                                        TimetableWeekRefreshStatus.CACHED_FALLBACK ->
                                            "Не вдалося оновити розклад. Попередні дані збережено."
                                        TimetableWeekRefreshStatus.NOT_AVAILABLE ->
                                            "Не вдалося завантажити розклад. Перевірте з’єднання або сесію Librus."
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
        when (val result = appUpdateCheckResult) {
            is AppUpdateCheckResult.Available -> {
                val release = result.release
                AlertDialog(
                    onDismissRequest = { showAppUpdateDialog = false },
                    title = { Text("Доступне оновлення") },
                    text = {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("Нова версія: ${release.version}")
                            if (release.apkSize > 0) {
                                Text(
                                    "Розмір APK: %.1f МБ".format(java.util.Locale.ROOT, release.apkSize / (1024.0 * 1024.0)),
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
                        ) { Text(if (appUpdateStartingDownload) "Завантаження…" else "Оновити") }
                    },
                    dismissButton = {
                        TextButton(onClick = { showAppUpdateDialog = false }) { Text("Пізніше") }
                    }
                )
            }
            AppUpdateCheckResult.UpToDate -> AlertDialog(
                onDismissRequest = { showAppUpdateDialog = false },
                title = { Text("Оновлення не потрібне") },
                text = { Text("Встановлено останню версію MojaSzkola: ${BuildConfig.VERSION_NAME}.") },
                confirmButton = { TextButton(onClick = { showAppUpdateDialog = false }) { Text("Закрити") } }
            )
            is AppUpdateCheckResult.Failed -> AlertDialog(
                onDismissRequest = { showAppUpdateDialog = false },
                title = { Text("Не вдалося перевірити оновлення") },
                text = { Text(result.message) },
                confirmButton = { TextButton(onClick = { showAppUpdateDialog = false }) { Text("Закрити") } }
            )
            null -> showAppUpdateDialog = false
        }
    }
    reauthQueue.getOrNull(reauthIndex)?.let { account ->
        ReauthenticationDialog(
            accountName = account.displayName.ifBlank { "Обліковий запис" },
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
                        restoredStatus = "Повторний вхід пропущено. Акаунтів, які ще потребують входу: $remaining. Локальні дані збережено."
                    }
                } else {
                    reauthIndex = nextIndex
                }
            },
            onConfirm = {
                if (reauthLogin.isBlank() || reauthPassword.isEmpty()) {
                    reauthError = "Введіть логін і пароль."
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
                            syncDiagnostics = clearSyncDiagnosticsForAccount(syncDiagnostics, account.displayName.ifBlank { "Обліковий запис" })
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
                            reauthPassword = ""
                            reauthLogin = ""
                            reauthError = null
                            dashboardFreshness = onDashboardFreshness(weekStart)
                            val nextIndex = reauthIndex + 1
                            if (nextIndex >= reauthQueue.size) {
                                reauthQueue = emptyList()
                                val remaining = snapshot.accounts.count { it.requiresLogin }
                                restoredStatus = if (remaining == 0) {
                                    "Повторний вхід виконано. Дані акаунта синхронізовано, локальний кеш оновлено."
                                } else {
                                    "Вхід виконано. Ще $remaining акаунтів потребують повторної авторизації."
                                }
                            } else {
                                reauthIndex = nextIndex
                                restoredStatus = "Вхід для ${account.displayName} виконано. Переходимо до наступного акаунта."
                            }
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: LibrusLoginRejectedException) {
                            reauthError = "Librus не прийняв логін або пароль. Перевірте облікові дані."
                        } catch (_: LibrusSessionNotEstablishedException) {
                            reauthError = "Не вдалося підтвердити сесію Librus після входу."
                        } catch (_: IOException) {
                            reauthError = "Помилка мережі під час входу. Перевірте інтернет або спробуйте пізніше."
                        } catch (error: IllegalArgumentException) {
                            reauthError = if (error.message?.contains("does not match the selected account") == true) {
                                "Цей логін не відповідає вибраному акаунту дитини."
                            } else {
                                "Не вдалося виконати повторний вхід. Перевірте введені дані."
                            }
                        } catch (_: Exception) {
                            reauthError = "Не вдалося виконати повторний вхід. Перевірте з'єднання та спробуйте ще раз."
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
        title = { Text("Повторний вхід: $accountName") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Сесія цього акаунту Librus завершилася. Увійдіть знову, щоб оновити його дані. Локальний кеш збережено.")
                OutlinedTextField(
                    value = login,
                    onValueChange = onLoginChange,
                    modifier = Modifier.fillMaxWidth().semantics { contentType = ContentType.Username },
                    label = { Text("Логін Librus") },
                    singleLine = true,
                    enabled = !loading,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text)
                )
                OutlinedTextField(
                    value = password,
                    onValueChange = onPasswordChange,
                    modifier = Modifier.fillMaxWidth().semantics { contentType = ContentType.Password },
                    label = { Text("Пароль") },
                    singleLine = true,
                    enabled = !loading,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password)
                )
                errorMessage?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                if (loading) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator()
                        Text(" Вхід і синхронізація…")
                    }
                }
            }
        },
        confirmButton = {
            Button(onClick = onConfirm, enabled = !loading) { Text("Увійти й синхронізувати") }
        },
        dismissButton = {
            TextButton(onClick = onSkip, enabled = !loading) { Text("Пропустити") }
        }
    )
}
