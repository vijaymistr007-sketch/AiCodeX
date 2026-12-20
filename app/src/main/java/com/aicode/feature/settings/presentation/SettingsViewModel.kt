package com.aicode.feature.settings.presentation

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.aicode.core.net.AppProxy
import com.aicode.core.util.ApkInstaller
import com.aicode.core.util.FileLogger
import com.aicode.core.util.LogLevel
import com.aicode.feature.agent.data.local.dao.ChatSessionDao
import com.aicode.feature.agent.data.local.entity.LlmCallRecordEntity
import com.aicode.feature.agent.domain.container.ConnectionState
import com.aicode.feature.agent.domain.container.ContainerImageCatalog
import com.aicode.feature.agent.domain.container.ContainerImageEntry
import com.aicode.feature.agent.domain.container.ContainerInstaller
import com.aicode.feature.agent.domain.container.ContainerOsDetector
import com.aicode.feature.agent.domain.container.ContainerProfile
import com.aicode.feature.agent.domain.container.ExecutionBackend
import com.aicode.feature.agent.domain.container.ExecutionBackendRegistry
import com.aicode.feature.agent.presentation.run.ExecutionBackendSwitchCoordinator
import com.aicode.feature.agent.domain.container.RemoteSshConnection
import com.aicode.feature.agent.domain.container.RootfsSource
import com.aicode.feature.agent.domain.container.displayLabel
import com.aicode.feature.agent.domain.model.AgentMode
import com.aicode.feature.agent.domain.permission.PermissionRule
import com.aicode.feature.agent.domain.permission.PermissionRulesRepository
import com.aicode.feature.settings.data.remote.ContainerImageDownloader
import com.aicode.feature.settings.data.remote.ContainerImageVersionProbe
import com.aicode.feature.settings.data.remote.ApkDownloadResult
import com.aicode.feature.settings.data.remote.ApkDownloader
import com.aicode.feature.settings.data.remote.ApkVerifier
import com.aicode.feature.settings.data.remote.ApkVerifyResult
import com.aicode.feature.settings.data.remote.UpdateAsset
import com.aicode.feature.settings.data.remote.UpdateCheckResult
import com.aicode.feature.settings.data.remote.UpdateCheckService
import com.aicode.feature.settings.data.repository.UpdateCheckSettingsRepository
import com.aicode.feature.settings.data.repository.UpdateChannel
import dagger.hilt.android.qualifiers.ApplicationContext
import com.aicode.feature.settings.data.repository.AppThemeMode
import com.aicode.feature.settings.data.repository.ContainerSettingsRepository
import com.aicode.feature.settings.data.repository.DownloadedImageRecord
import com.aicode.feature.settings.data.repository.effectiveVersion
import com.aicode.feature.settings.data.repository.ExecutionMode
import com.aicode.feature.settings.data.repository.ExecutionModeHolder
import com.aicode.feature.settings.data.repository.ExecutionModeRepository
import com.aicode.feature.settings.data.repository.GeneralSettingsRepository
import com.aicode.feature.settings.data.repository.DEFAULT_SFTP_CHANNEL_LIMIT
import com.aicode.feature.settings.data.repository.DEFAULT_REMOTE_WORKSPACE_ROOT
import com.aicode.feature.settings.data.repository.normalizeRemoteWorkspacePath
import com.aicode.feature.settings.data.repository.DEFAULT_SUBAGENT_MAX_RUNNING
import com.aicode.feature.settings.data.repository.AgentSoundSettingsRepository
import com.aicode.feature.settings.data.repository.KeepaliveSettingsRepository
import com.aicode.feature.settings.data.repository.LiveNotificationSettingsRepository
import com.aicode.feature.settings.data.repository.ApprovalNotificationSettingsRepository
import com.aicode.feature.settings.data.repository.LanguageSettingsRepository
import com.aicode.feature.settings.data.repository.LogSettingsRepository
import com.aicode.feature.settings.data.repository.ProxyConfig
import com.aicode.feature.settings.data.repository.ProxySettingsRepository
import com.aicode.feature.settings.data.repository.ScreenOnSettingsRepository
import com.aicode.feature.settings.data.repository.StartupSessionMode
import com.aicode.feature.settings.data.repository.ThemeSettingsRepository
import com.aicode.feature.settings.data.repository.AppearanceConfiguration
import com.aicode.feature.settings.data.repository.ThemePackRepository
import com.aicode.feature.settings.data.repository.BackgroundSettingsRepository
import com.aicode.feature.workspace.domain.RemoteAgentConfigIdentityChangedException
import com.aicode.feature.workspace.domain.model.RemoteConnection
import com.aicode.feature.workspace.domain.model.RemoteProtocol
import com.aicode.feature.workspace.domain.remote.RemoteAuth
import com.aicode.feature.workspace.domain.repository.RemoteRepository
import com.aicode.feature.settings.domain.model.ProxyType
import com.aicode.R
import com.aicode.core.theme.ThemePackSlot
import com.aicode.feature.editor.data.lsp.LspLocalRuntime
import com.aicode.feature.plugin.domain.PluginManager
import com.aicode.feature.plugin.domain.PluginTheme
import com.aicode.feature.terminal.data.repository.TerminalSettings
import com.aicode.feature.terminal.data.repository.TerminalSettingsRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.io.IOException
import javax.inject.Inject

/** 镜像下载页的完整 UI 状态：空闲 / 下载中（进度）/ 下载完成（可安装）/ 失败。 */
sealed interface ContainerImageDownloadUiState {
    data object Idle : ContainerImageDownloadUiState
    data class Downloading(
        val entryId: String,
        val name: String,
        val version: String,
        val sourceId: String,
        val bytesRead: Long,
        val totalBytes: Long
    ) : ContainerImageDownloadUiState
    data class Done(
        val entryId: String,
        val name: String,
        val version: String,
        val fileUri: String
    ) : ContainerImageDownloadUiState
    data class Error(val entryId: String, val message: String) : ContainerImageDownloadUiState
}

/** 重置容器的进行状态：重置中才有值，[deleted] 为已删除的文件与目录数。 */
data class ContainerResetUiState(val name: String, val deleted: Int)

/** 检查更新弹窗状态（全局弹窗宿主在主页 AppNavigation 层渲染，自动/手动共用）。 */
sealed interface UpdateCheckUiState {
    data object Idle : UpdateCheckUiState
    data object Checking : UpdateCheckUiState
    data object UpToDate : UpdateCheckUiState

    /** 检测到新版本。[asset] 为该版本可下载的更新包；Release 没挂 APK 时为 null（只能去浏览器下载）。 */
    data class NewVersion(
        val latestTag: String,
        val changelog: String,
        val asset: UpdateAsset? = null
    ) : UpdateCheckUiState

    /** 正在下载更新包（关闭弹窗不中断，重开可见进度）。 */
    data class Downloading(
        val latestTag: String,
        val percent: Int,
        val downloaded: Long,
        val total: Long
    ) : UpdateCheckUiState

    /** 更新包已落盘并通过自检，等待拉起安装器。[needPermission] 为真表示还没授权安装未知应用。 */
    data class ReadyToInstall(
        val previous: NewVersion,
        val apk: File,
        val needPermission: Boolean
    ) : UpdateCheckUiState

    /** 下载或自检失败。[previous] 保留版本信息，供「重试」与「浏览器下载」继续使用。 */
    data class DownloadFailed(
        val previous: NewVersion,
        val message: String,
        val showDownloadHint: Boolean = false
    ) : UpdateCheckUiState

    data class Error(val message: String) : UpdateCheckUiState
}

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
@HiltViewModel
class SettingsViewModel @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val logSettingsRepository: LogSettingsRepository,
    private val themeSettingsRepository: ThemeSettingsRepository,
    private val themePacks: ThemePackRepository,
    private val pluginManager: PluginManager,
    private val backgroundSettingsRepository: BackgroundSettingsRepository,
    private val keepaliveSettingsRepository: KeepaliveSettingsRepository,
    private val screenOnSettingsRepository: ScreenOnSettingsRepository,
    private val agentSoundSettingsRepository: AgentSoundSettingsRepository,
    private val liveNotificationSettingsRepository: LiveNotificationSettingsRepository,
    private val approvalNotificationSettingsRepository: ApprovalNotificationSettingsRepository,
    private val generalSettingsRepository: GeneralSettingsRepository,
    private val languageSettingsRepository: LanguageSettingsRepository,
    private val permissionRulesRepository: PermissionRulesRepository,
    private val containerSettingsRepository: ContainerSettingsRepository,
    private val containerImageCatalog: ContainerImageCatalog,
    private val containerImageDownloader: ContainerImageDownloader,
    private val containerImageVersionProbe: ContainerImageVersionProbe,
    private val containerInstaller: ContainerInstaller,
    private val containerOsDetector: ContainerOsDetector,
    private val executionModeRepository: ExecutionModeRepository,
    private val executionModeHolder: ExecutionModeHolder,
    private val executionBackendRegistry: ExecutionBackendRegistry,
    private val executionBackendSwitchCoordinator: ExecutionBackendSwitchCoordinator,
    private val remoteSshConnection: RemoteSshConnection,
    private val remoteRepository: RemoteRepository,
    chatSessionDao: ChatSessionDao,
    private val updateCheckSettingsRepository: UpdateCheckSettingsRepository,
    private val updateCheckService: UpdateCheckService,
    private val apkDownloader: ApkDownloader,
    private val apkVerifier: ApkVerifier,
    private val terminalSettingsRepository: TerminalSettingsRepository,
    private val proxySettingsRepository: ProxySettingsRepository,
    private val lspLocalRuntime: LspLocalRuntime
) : ViewModel() {
    private companion object {
        /** 正式包的 applicationId：只有它能应用内覆盖安装 GitHub Releases 里的包。 */
        const val RELEASE_APPLICATION_ID = "com.aicodex"
        const val CALLS_PAGE_SIZE = 10
        const val STATS_PAGE_SIZE = 5
        /** 背景透明度停止拖动后的落盘延迟。 */
        const val BACKGROUND_ALPHA_WRITE_DEBOUNCE_MS = 80L

        /** 技能文件导入接受的扩展名（小写，不含点）。 */
        val MARKDOWN_EXTENSIONS = setOf("md", "markdown", "txt")

        /** 技能压缩包导入接受的扩展名（小写，不含点）。 */
        val ZIP_EXTENSIONS = setOf("zip")
    }

    /** 终端个性化配置。 */
    val terminalSettings: StateFlow<TerminalSettings> = terminalSettingsRepository.settingsFlow
        .stateIn(viewModelScope, SharingStarted.Eagerly, TerminalSettings())

    fun setTerminalTheme(themeId: String) {
        viewModelScope.launch { terminalSettingsRepository.setThemeId(themeId) }
    }

    fun setTerminalFontSize(sizeSp: Int) {
        viewModelScope.launch { terminalSettingsRepository.setFontSizeSp(sizeSp) }
    }

    fun setTerminalCursorStyle(style: Int) {
        viewModelScope.launch { terminalSettingsRepository.setCursorStyle(style) }
    }

    fun setTerminalFontPath(path: String) {
        viewModelScope.launch { terminalSettingsRepository.setFontPath(path) }
    }

    fun setTerminalShowPluginTabs(enabled: Boolean) {
        viewModelScope.launch { terminalSettingsRepository.setShowPluginTabs(enabled) }
    }

    // ── 全局代理 ──

    /** 全局代理配置快照（SharedPreferences 即时读写，改即对新连接生效）。 */
    val proxyConfig: StateFlow<ProxyConfig> = proxySettingsRepository.config

    /** 代理连通性测试状态。 */
    sealed interface ProxyTestUiState {
        data object Idle : ProxyTestUiState
        data object Testing : ProxyTestUiState
        data class Success(val message: String) : ProxyTestUiState
        data class Error(val message: String) : ProxyTestUiState
    }

    private val _proxyTestState = MutableStateFlow<ProxyTestUiState>(ProxyTestUiState.Idle)
    val proxyTestState: StateFlow<ProxyTestUiState> = _proxyTestState.asStateFlow()

    fun setProxyEnabled(enabled: Boolean) = proxySettingsRepository.setEnabled(enabled)
    fun setProxyType(type: ProxyType) = proxySettingsRepository.setType(type)
    fun setProxyHost(host: String) = proxySettingsRepository.setHost(host)
    fun setProxyPort(port: Int) = proxySettingsRepository.setPort(port)
    fun setProxyUsername(username: String) = proxySettingsRepository.setUsername(username)
    fun setProxyPassword(password: String) = proxySettingsRepository.setPassword(password)
    fun setProxyNoProxy(noProxy: String) = proxySettingsRepository.setNoProxy(noProxy)

    fun testProxy(probeUrl: String) = testProxy(proxySettingsRepository.config.value, probeUrl)

    /** 测任意一份代理配置（供提供商代理独立页复用表单态配置）。 */
    fun testProxy(cfg: ProxyConfig, probeUrl: String) {
        if (_proxyTestState.value is ProxyTestUiState.Testing) return
        _proxyTestState.value = ProxyTestUiState.Testing
        viewModelScope.launch {
            val result = AppProxy.testProxy(context, cfg, probeUrl)
            _proxyTestState.value = if (result.ok) {
                ProxyTestUiState.Success(result.message)
            } else {
                ProxyTestUiState.Error(result.message)
            }
        }
    }

    private val _logLevel = MutableStateFlow(LogLevel.VERBOSE)
    val logLevel: StateFlow<LogLevel> = _logLevel.asStateFlow()

    internal val logViewer = SettingsLogViewer(context, chatSessionDao, viewModelScope)

    private val _updateCheckState = MutableStateFlow<UpdateCheckUiState>(UpdateCheckUiState.Idle)
    val updateCheckState: StateFlow<UpdateCheckUiState> = _updateCheckState.asStateFlow()

    /**
     * 更新弹窗是否可见。与 [updateCheckState] 分开：下载中关掉弹窗只收起界面、不打断下载，
     * 之后再点「版本」行即可按原状态重新亮出来（不必重下已完成的包）。
     */
    private val _updateCheckVisible = MutableStateFlow(false)
    val updateCheckVisible: StateFlow<Boolean> = _updateCheckVisible.asStateFlow()

    private val _updateCheckEnabled = MutableStateFlow(updateCheckSettingsRepository.autoCheckEnabled)
    val updateCheckEnabled: StateFlow<Boolean> = _updateCheckEnabled.asStateFlow()

    private val _updateCheckChannel = MutableStateFlow(updateCheckSettingsRepository.channel)
    val updateCheckChannel: StateFlow<UpdateChannel> = _updateCheckChannel.asStateFlow()

    /** 更新包下载协程；重试前先顶掉上一个，避免两路并发写同一状态。 */
    private var apkDownloadJob: Job? = null

    private val _keepaliveEnabled = MutableStateFlow(false)
    val keepaliveEnabled: StateFlow<Boolean> = _keepaliveEnabled.asStateFlow()

    private val _screenOnEnabled = MutableStateFlow(false)
    val screenOnEnabled: StateFlow<Boolean> = _screenOnEnabled.asStateFlow()

    private val _agentSoundEnabled = MutableStateFlow(false)
    val agentSoundEnabled: StateFlow<Boolean> = _agentSoundEnabled.asStateFlow()

    private val _liveNotificationEnabled = MutableStateFlow(false)
    val liveNotificationEnabled: StateFlow<Boolean> = _liveNotificationEnabled.asStateFlow()

    private val _approvalNotificationEnabled = MutableStateFlow(false)
    val approvalNotificationEnabled: StateFlow<Boolean> = _approvalNotificationEnabled.asStateFlow()

    private val _autoRemoveStaleModels = MutableStateFlow(true)
    val autoRemoveStaleModels: StateFlow<Boolean> = _autoRemoveStaleModels.asStateFlow()

    private val _startupSessionMode = MutableStateFlow(StartupSessionMode.NEW_SESSION)
    val startupSessionMode: StateFlow<StartupSessionMode> = _startupSessionMode.asStateFlow()

    private val _firstByteTimeoutSec = MutableStateFlow(300)
    val firstByteTimeoutSec: StateFlow<Int> = _firstByteTimeoutSec.asStateFlow()

    private val _streamIdleTimeoutSec = MutableStateFlow(300)
    val streamIdleTimeoutSec: StateFlow<Int> = _streamIdleTimeoutSec.asStateFlow()

    private val _maxNetworkRetries = MutableStateFlow(6)
    val maxNetworkRetries: StateFlow<Int> = _maxNetworkRetries.asStateFlow()

    private val _sftpChannelLimit = MutableStateFlow(DEFAULT_SFTP_CHANNEL_LIMIT)
    val sftpChannelLimit: StateFlow<Int> = _sftpChannelLimit.asStateFlow()

    private val _subagentMaxRunning = MutableStateFlow(DEFAULT_SUBAGENT_MAX_RUNNING)
    val subagentMaxRunning: StateFlow<Int> = _subagentMaxRunning.asStateFlow()

    private val _enterToSend = MutableStateFlow(false)
    val enterToSend: StateFlow<Boolean> = _enterToSend.asStateFlow()

    private val _autoExpandReasoning = MutableStateFlow(false)
    val autoExpandReasoning: StateFlow<Boolean> = _autoExpandReasoning.asStateFlow()

    private val _compactionThresholdPercent = MutableStateFlow(85)
    val compactionThresholdPercent: StateFlow<Int> = _compactionThresholdPercent.asStateFlow()

    private val _sendFileMaxSizeMb = MutableStateFlow(100)
    val sendFileMaxSizeMb: StateFlow<Int> = _sendFileMaxSizeMb.asStateFlow()

    private val _goalMaxTurns = MutableStateFlow(50)
    val goalMaxTurns: StateFlow<Int> = _goalMaxTurns.asStateFlow()

    private val _goalMaxTokens = MutableStateFlow(500_000)
    val goalMaxTokens: StateFlow<Int> = _goalMaxTokens.asStateFlow()

    private val _deleteExternalWorkspaceSessions = MutableStateFlow(false)
    val deleteExternalWorkspaceSessions: StateFlow<Boolean> = _deleteExternalWorkspaceSessions.asStateFlow()

    private val _themeMode = MutableStateFlow(AppThemeMode.AUTO)
    val themeMode: StateFlow<AppThemeMode> = _themeMode.asStateFlow()

    private val _themePresetId = MutableStateFlow<String?>(null)
    val themePresetId: StateFlow<String?> = _themePresetId.asStateFlow()

    private val _dynamicColorEnabled = MutableStateFlow(false)
    val dynamicColorEnabled: StateFlow<Boolean> = _dynamicColorEnabled.asStateFlow()

    internal val appearance = themePacks.appearanceFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), AppearanceConfiguration.Default)
    internal val availableThemePacks = pluginManager.plugins
        .map { installed -> installed.filter { it.isActive }.flatMap { it.content.themes }.sortedBy { it.spec.name } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    internal val themePacksLoaded = pluginManager.isLoaded

    /** 全局自定义背景图文件路径（null=未设置），供设置弹窗展示与预览。 */
    private val _backgroundImagePath = MutableStateFlow<String?>(null)
    val backgroundImagePath: StateFlow<String?> = _backgroundImagePath.asStateFlow()

    /** 背景图不透明度（0~0.2，实际范围由 BackgroundSettingsRepository 的 MIN/MAX 决定），实时写 DataStore，全局背景同步变化。 */
    private val _backgroundAlpha = MutableStateFlow(BackgroundSettingsRepository.DEFAULT_ALPHA)
    val backgroundAlpha: StateFlow<Float> = _backgroundAlpha.asStateFlow()

    /** 透明度落盘的节流 job，见 [setBackgroundAlpha]。 */
    private var backgroundAlphaWriteJob: Job? = null

    /** 用户选择的应用语言 tag（null 表示跟随系统）。 */
    private val _languageTag = MutableStateFlow<String?>(null)
    val languageTag: StateFlow<String?> = _languageTag.asStateFlow()

    private val _globalRules = MutableStateFlow<List<PermissionRule>>(emptyList())
    val globalRules: StateFlow<List<PermissionRule>> = _globalRules.asStateFlow()

    private val _projectRules = MutableStateFlow<List<PermissionRule>>(emptyList())
    val projectRules: StateFlow<List<PermissionRule>> = _projectRules.asStateFlow()

    val currentProjectName: StateFlow<String?> = permissionRulesRepository.currentProjectNameFlow
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    private val _activeProfileId = MutableStateFlow(ContainerProfile.BUILTIN_ID)
    val activeProfileId: StateFlow<String> = _activeProfileId.asStateFlow()

    private val _defaultContainerId = MutableStateFlow(ContainerProfile.BUILTIN_ID)
    val defaultContainerId: StateFlow<String> = _defaultContainerId.asStateFlow()

    private val _customProfiles = MutableStateFlow<List<ContainerProfile>>(emptyList())
    val customProfiles: StateFlow<List<ContainerProfile>> = _customProfiles.asStateFlow()

    /** 全部 profile（内置 Alpine 也作为普通一项持久化在列表里，首次启动自动写入）。 */
    val profiles: StateFlow<List<ContainerProfile>> = customProfiles
        .stateIn(viewModelScope, kotlinx.coroutines.flow.SharingStarted.Eagerly, listOf(ContainerProfile.BUILTIN_ALPINE))

    /** 各容器已识别的系统类型（profile id → os id），UI 据此显示对应系统图标。 */
    val containerOsMap: StateFlow<Map<String, String>> = containerOsDetector.osMap

    /** 公告内容（跟随界面语言），与 [containerAnnouncementOutdated] 配套供弹窗渲染。 */
    private val _containerAnnouncementText = MutableStateFlow("")
    val containerAnnouncementText: StateFlow<String> = _containerAnnouncementText.asStateFlow()

    /** 公告是否需要弹出：本地未存哈希或与当前内容哈希不一致（内容更新过）时为 true。 */
    private val _containerAnnouncementOutdated = MutableStateFlow(false)
    val containerAnnouncementOutdated: StateFlow<Boolean> = _containerAnnouncementOutdated.asStateFlow()

    /** 「提示词」页公告内容（跟随界面语言），与 [promptsAnnouncementOutdated] 配套供弹窗渲染。 */
    private val _promptsAnnouncementText = MutableStateFlow("")
    val promptsAnnouncementText: StateFlow<String> = _promptsAnnouncementText.asStateFlow()

    /** 「提示词」页公告是否需要弹出：本地未存哈希或与当前内容哈希不一致（内容更新过）时为 true。 */
    private val _promptsAnnouncementOutdated = MutableStateFlow(false)
    val promptsAnnouncementOutdated: StateFlow<Boolean> = _promptsAnnouncementOutdated.asStateFlow()

    private val _imageCatalog = MutableStateFlow<List<ContainerImageEntry>>(emptyList())
    val imageCatalog: StateFlow<List<ContainerImageEntry>> = _imageCatalog.asStateFlow()

    /** 全局下载源 id 列表（来自目录 JSON 的 sources 键，保持顺序），供右上角切换。 */
    private val _imageSourceOptions = MutableStateFlow<List<String>>(emptyList())
    val imageSourceOptions: StateFlow<List<String>> = _imageSourceOptions.asStateFlow()

    /** 当前选中的下载源（默认官方）。 */
    private val _selectedImageSource = MutableStateFlow("official")
    val selectedImageSource: StateFlow<String> = _selectedImageSource.asStateFlow()

    /** 已下载/已安装的镜像记录（entryId → 记录），跨重启保留。 */
    private val _downloadedImages = MutableStateFlow<Map<String, DownloadedImageRecord>>(emptyMap())
    val downloadedImages: StateFlow<Map<String, DownloadedImageRecord>> = _downloadedImages.asStateFlow()

    /** 当前选中源下无下载 URL 的镜像 id（如腾讯云不提供 Ubuntu），UI 据此禁用下载按钮。 */
    private val _sourceUnavailableIds = MutableStateFlow<Set<String>>(emptySet())
    val sourceUnavailableIds: StateFlow<Set<String>> = _sourceUnavailableIds.asStateFlow()

    /**
     * 运行时探测到的精确版本（entryId → 版本号，如 Debian 的 `12.15`）。
     * 只有配了 versionPath 且探测成功的条目会出现在表中；其余条目 UI 回退到内置版本号。
     */
    private val _imageVersions = MutableStateFlow<Map<String, String>>(emptyMap())
    val imageVersions: StateFlow<Map<String, String>> = _imageVersions.asStateFlow()

    private val _containerImageDownload = MutableStateFlow<ContainerImageDownloadUiState>(ContainerImageDownloadUiState.Idle)
    val containerImageDownload: StateFlow<ContainerImageDownloadUiState> = _containerImageDownload.asStateFlow()

    /** 正在重置的容器（含已删条目数），为 null 说明不在重置。UI 据此弹进度框。 */
    private val _containerReset = MutableStateFlow<ContainerResetUiState?>(null)
    val containerReset: StateFlow<ContainerResetUiState?> = _containerReset.asStateFlow()

    /** 当前下载任务句柄，取消下载时 cancel 它（底层 OkHttp call 同步中断）。 */
    private var downloadJob: kotlinx.coroutines.Job? = null

    /** 当前执行模式（本地 PRoot / 远程 SSH），供 UI 判断是否显示远程连接指示器。 */
    val executionMode: StateFlow<ExecutionMode> = executionModeHolder.mode

    /** 当前激活的执行后端（内置 PRoot / 内置 SSH / 插件执行后端）。 */
    val activeBackend: StateFlow<ExecutionBackend> = executionBackendRegistry.activeBackend

    /** 当前激活的执行后端 ID。 */
    val activeBackendId: StateFlow<String> = executionBackendRegistry.activeBackendId

    /** 插件注册的非内置执行后端列表。 */
    val pluginExecutionBackends: StateFlow<List<ExecutionBackend>> = executionBackendRegistry.backends
        .map { backends ->
            backends.filter {
                it.id != ExecutionBackendRegistry.BUILTIN_LOCAL_PROOT_ID &&
                    it.id != ExecutionBackendRegistry.BUILTIN_REMOTE_SSH_ID
            }
        }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    /** 远程 SSH 连接状态，供 UI 显示指示器。 */
    val connectionState: StateFlow<ConnectionState> = remoteSshConnection.connectionState

    /** 顶栏连接失败时的「重连」：立即尝试一次，失败后保持 FAILED 供再次点击。 */
    fun reconnectSsh() {
        remoteSshConnection.clearHostKeyDismissal()
        viewModelScope.launch {
            try {
                remoteSshConnection.tryReconnectIfDisconnected()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                FileLogger.w("SettingsViewModel", "手动重连 SSH 失败", e)
            }
        }
    }

    /** 工作区已配置的远程连接通道，供容器镜像 SSH 模式下拉复用。 */
    val remoteConnections: StateFlow<List<RemoteConnection>> = remoteRepository.getConnections()
        .stateIn(viewModelScope, kotlinx.coroutines.flow.SharingStarted.Eagerly, emptyList())

    init {
        // 先同步拿本地目录（内存 → 磁盘缓存 → 内置 assets），保证首帧就有列表、断网也不为空
        containerImageCatalog.load()
        // 目录快照变化时同步刷新列表与源选项：启动预热从仓库拉到最新版本号后会在这里反映出来
        viewModelScope.launch {
            containerImageCatalog.catalog.collect { data ->
                _imageCatalog.value = data.images
                _imageSourceOptions.value = data.sources.keys.toList()
                // 仅在当前选中源已不存在时才回退（否则会把用户刚切的源重置掉）
                if (_selectedImageSource.value !in data.sources) {
                    _selectedImageSource.value = data.sources.keys.firstOrNull { it == "official" }
                        ?: data.sources.keys.firstOrNull() ?: "official"
                }
            }
        }
        // 已下载/已安装记录跨重启保留
        viewModelScope.launch {
            containerSettingsRepository.downloadedImagesFlow.collect { records ->
                _downloadedImages.value = records.associateBy { it.entryId }
            }
        }
        // 当前源下不可用的镜像集合（源切换后自动更新）
        viewModelScope.launch {
            combine(_imageCatalog, _selectedImageSource) { entries, sourceId ->
                entries.filter { containerImageCatalog.urlFor(it, sourceId, ContainerImageCatalog.CURRENT_ABI) == null }
                    .map { it.id }.toSet()
            }.collect { _sourceUnavailableIds.value = it }
        }
        // 精确版本探测：Debian 之类的条目内置值只有主版本，而 rootfs 内容随上游滚动，
        // 故按「当前源 + 当前架构」读版本文件补上补丁号。失败静默保留内置版本；
        // 切源后重探（版本文件 URL 随源变化），collectLatest 顺带取消上一轮未完成的探测。
        viewModelScope.launch {
            combine(_imageCatalog, _selectedImageSource) { entries, sourceId -> entries to sourceId }
                .collectLatest { (entries, sourceId) ->
                    _imageVersions.value = entries.mapNotNull { entry ->
                        val url = containerImageCatalog.versionUrlFor(
                            entry, sourceId, ContainerImageCatalog.CURRENT_ABI
                        ) ?: return@mapNotNull null
                        containerImageVersionProbe.probe(url)?.let { entry.id to it }
                    }.toMap()
                }
        }
        // 公告按「内容哈希比对」判断是否弹出：首次（无哈希）或内容更新（哈希不一致）即弹。
        viewModelScope.launch {
            combine(_languageTag, containerSettingsRepository.announcementShownHashFlow) { tag, storedHash ->
                val text = loadContainerAnnouncement(context, tag)
                _containerAnnouncementText.value = text
                _containerAnnouncementOutdated.value = storedHash != sha256(text)
            }.collect {}
        }
        // 「提示词」页公告同样按「内容哈希比对」判断是否弹出。
        viewModelScope.launch {
            combine(_languageTag, generalSettingsRepository.promptsAnnouncementShownHashFlow) { tag, storedHash ->
                val text = loadPromptsAnnouncement(context, tag)
                _promptsAnnouncementText.value = text
                _promptsAnnouncementOutdated.value = storedHash != sha256(text)
            }.collect {}
        }
        viewModelScope.launch {
            launch {
                logSettingsRepository.levelFlow.collectLatest {
                    _logLevel.value = it
                }
            }

            launch {
                keepaliveSettingsRepository.enabledFlow.collectLatest {
                    _keepaliveEnabled.value = it
                }
            }

            launch {
                screenOnSettingsRepository.enabledFlow.collectLatest {
                    _screenOnEnabled.value = it
                }
            }

            launch {
                agentSoundSettingsRepository.enabledFlow.collectLatest {
                    _agentSoundEnabled.value = it
                }
            }

            launch {
                liveNotificationSettingsRepository.enabledFlow.collectLatest {
                    _liveNotificationEnabled.value = it
                }
            }

            launch {
                approvalNotificationSettingsRepository.enabledFlow.collectLatest {
                    _approvalNotificationEnabled.value = it
                }
            }

            launch {
                generalSettingsRepository.autoRemoveStaleModelsFlow.collectLatest {
                    _autoRemoveStaleModels.value = it
                }
            }

            launch {
                generalSettingsRepository.startupSessionModeFlow.collectLatest {
                    _startupSessionMode.value = it
                }
            }

            launch {
                generalSettingsRepository.firstByteTimeoutSecFlow.collectLatest {
                    _firstByteTimeoutSec.value = it
                }
            }

            launch {
                generalSettingsRepository.streamIdleTimeoutSecFlow.collectLatest {
                    _streamIdleTimeoutSec.value = it
                }
            }

            launch {
                generalSettingsRepository.maxNetworkRetriesFlow.collectLatest {
                    _maxNetworkRetries.value = it
                }
            }

            launch {
                generalSettingsRepository.sftpChannelLimitFlow.collectLatest {
                    _sftpChannelLimit.value = it
                }
            }

            launch {
                generalSettingsRepository.subagentMaxRunningFlow.collectLatest {
                    _subagentMaxRunning.value = it
                }
            }

            launch {
                generalSettingsRepository.enterToSendFlow.collectLatest {
                    _enterToSend.value = it
                }
            }

            launch {
                generalSettingsRepository.autoExpandReasoningFlow.collectLatest {
                    _autoExpandReasoning.value = it
                }
            }

            launch {
                generalSettingsRepository.compactionThresholdPercentFlow.collectLatest {
                    _compactionThresholdPercent.value = it
                }
            }

            launch {
                generalSettingsRepository.sendFileMaxSizeMbFlow.collectLatest {
                    _sendFileMaxSizeMb.value = it
                }
            }

            launch {
                generalSettingsRepository.goalMaxTurnsFlow.collectLatest {
                    _goalMaxTurns.value = it
                }
            }

            launch {
                generalSettingsRepository.goalMaxTokensFlow.collectLatest {
                    _goalMaxTokens.value = it
                }
            }

            launch {
                generalSettingsRepository.deleteExternalWorkspaceSessionsFlow.collectLatest {
                    _deleteExternalWorkspaceSessions.value = it
                }
            }

            launch {
                themeSettingsRepository.themeModeFlow.collectLatest {
                    _themeMode.value = it
                }
            }

            launch {
                themeSettingsRepository.themePresetIdFlow.collectLatest {
                    _themePresetId.value = it
                }
            }

            launch {
                themeSettingsRepository.dynamicColorFlow.collectLatest {
                    _dynamicColorEnabled.value = it
                }
            }

            launch {
                backgroundSettingsRepository.imagePathFlow.collectLatest {
                    _backgroundImagePath.value = it
                }
            }

            launch {
                backgroundSettingsRepository.alphaFlow.collectLatest {
                    _backgroundAlpha.value = it
                }
            }

            launch {
                languageSettingsRepository.languageFlow.collectLatest {
                    _languageTag.value = it
                }
            }

            launch {
                containerSettingsRepository.activeProfileIdFlow.collectLatest {
                    _activeProfileId.value = it
                }
            }

            launch {
                containerSettingsRepository.defaultContainerIdFlow.collectLatest {
                    _defaultContainerId.value = it
                }
            }

            launch {
                // 先做存量数据归一，再开始收集，避免升级后的第一帧闪出旧顺序：
                // 1) 首次启动写入内置 Alpine 默认项（置位标记后不再自动补回）；
                // 2) 把存量列表顺序归一为「新建在前」的显示序（此后顺序由用户拖拽决定，不再实时排序）。
                containerSettingsRepository.ensureBuiltinDefault()
                containerSettingsRepository.ensureProfileDisplayOrder()
                containerSettingsRepository.customProfilesFlow.collectLatest {
                    // 存储顺序即显示顺序：新增插到最前、编辑不动位置、拖拽重排由 reorderCustomProfiles 落库
                    _customProfiles.value = it
                }
            }

            launch {
                permissionRulesRepository.globalRulesFlow.collectLatest {
                    _globalRules.value = it
                }
            }

            launch {
                permissionRulesRepository.currentProjectRulesFlow.collectLatest {
                    _projectRules.value = it
                }
            }

        }
    }

    fun setLogLevel(level: LogLevel) {
        viewModelScope.launch {
            logSettingsRepository.setLevel(level)
        }
    }

    // ── 检查更新 ──

    /**
     * 检查更新。手动模式（关于页点击）不受开关与间隔限制；自动模式（主页启动）
     * 需开关开启且距上次自动检测已满 12 小时，失败时静默（不弹错误窗），无论结果都记录检测时间。
     */
    fun checkUpdate(manual: Boolean) {
        val current = _updateCheckState.value
        // 下载中 / 安装包已就绪：不打断当前流程；手动点「版本」行只把弹窗重新亮出来，不重下
        if (current is UpdateCheckUiState.Downloading || current is UpdateCheckUiState.ReadyToInstall) {
            if (manual) _updateCheckVisible.value = true
            return
        }
        // 已在检测中：手动点击同样只需把弹窗亮回来（用户可能刚把它关掉）
        if (current == UpdateCheckUiState.Checking) {
            if (manual) _updateCheckVisible.value = true
            return
        }
        if (!manual) {
            if (!updateCheckSettingsRepository.autoCheckEnabled) return
            if (updateCheckSettingsRepository.hasCheckedRecently()) return
        }
        viewModelScope.launch {
            // 手动检查显示「检测中」反馈；自动检查全程无感，仅检测到新版本才弹窗
            if (manual) {
                _updateCheckVisible.value = true
                _updateCheckState.value = UpdateCheckUiState.Checking
            }
            val result = updateCheckService.checkForUpdate(
                currentVersion = currentVersionName(),
                channel = updateCheckSettingsRepository.channel
            )
            _updateCheckState.value = when (result) {
                is UpdateCheckResult.UpToDate -> {
                    if (manual) UpdateCheckUiState.UpToDate else UpdateCheckUiState.Idle
                }
                is UpdateCheckResult.NewVersion -> {
                    _updateCheckVisible.value = true
                    UpdateCheckUiState.NewVersion(
                        latestTag = result.info.latestTag,
                        changelog = result.info.changelog,
                        asset = result.info.latestAsset
                    )
                }
                is UpdateCheckResult.Error -> {
                    if (manual) UpdateCheckUiState.Error(result.message) else UpdateCheckUiState.Idle
                }
            }
            // 无论结果如何，都刷新 ~/.aicode/update-info.json 供 AI 读取
            updateCheckSettingsRepository.writeUpdateInfo(
                currentVersion = currentVersionName(),
                channel = updateCheckSettingsRepository.channel,
                result = result
            )
            if (!manual) {
                updateCheckSettingsRepository.markCheckedNow()
            }
        }
    }

    /**
     * 应用内安装是否可用：只对正式包开放。beta/debug 变体的 applicationId 带后缀
     * （`com.aicode.beta` / `com.aicode.debug`），装 GitHub 上的正式包等于「装上第二个 App」，
     * 包名自检也会把它拦下——索性不给下载入口，省掉一次十几 MB 的白下载。
     */
    val inAppInstallSupported: Boolean
        get() = context.packageName == RELEASE_APPLICATION_ID

    /**
     * 下载并安装（更新弹窗主按钮）。
     *
     * 按当前状态分派：已就绪 → 直接拉起安装器（用户可能刚授完权回来）；检测到新版本 → 下载；
     * 下载失败 → 用保留的版本信息重试。直连 GitHub Releases，下完先做包名/签名/versionCode
     * 自检，全过才交给系统安装器。
     */
    fun downloadAndInstall() {
        if (!inAppInstallSupported) return
        when (val current = _updateCheckState.value) {
            is UpdateCheckUiState.ReadyToInstall -> startInstall(current)
            is UpdateCheckUiState.NewVersion -> startDownload(current)
            is UpdateCheckUiState.DownloadFailed -> startDownload(current.previous)
            else -> Unit
        }
    }

    private fun startDownload(target: UpdateCheckUiState.NewVersion) {
        val asset = target.asset
        if (asset == null) {
            // Release 没挂 APK 资产（或资产命名不认识）：只能引导去浏览器下载
            _updateCheckState.value = UpdateCheckUiState.DownloadFailed(
                previous = target,
                message = context.getString(R.string.about_update_verify_not_apk)
            )
            return
        }
        if (apkDownloadJob?.isActive == true) return
        _updateCheckVisible.value = true
        apkDownloadJob = viewModelScope.launch {
            _updateCheckState.value = UpdateCheckUiState.Downloading(
                latestTag = target.latestTag,
                percent = 0,
                downloaded = 0,
                total = asset.size
            )
            val result = apkDownloader.download(
                url = asset.url,
                fileName = "aicode-${target.latestTag}.apk",
                expectedSize = asset.size,
                expectedSha256 = asset.sha256
            ) { downloaded, total ->
                _updateCheckState.value = UpdateCheckUiState.Downloading(
                    latestTag = target.latestTag,
                    percent = if (total > 0) ((downloaded * 100) / total).toInt().coerceIn(0, 100) else 0,
                    downloaded = downloaded,
                    total = total
                )
            }
            when (result) {
                is ApkDownloadResult.Success -> {
                    val verify = apkVerifier.verify(result.file)
                    if (verify is ApkVerifyResult.Ok) {
                        val ready = UpdateCheckUiState.ReadyToInstall(
                            previous = target,
                            apk = result.file,
                            needPermission = !ApkInstaller.canInstall(context)
                        )
                        _updateCheckState.value = ready
                        // 已授权就直接拉起安装器；未授权则停在「就绪」态，授权后回来再点一次即可
                        if (!ready.needPermission) startInstall(ready)
                    } else {
                        _updateCheckState.value = UpdateCheckUiState.DownloadFailed(
                            previous = target,
                            message = verifyFailureMessage(verify)
                        )
                    }
                }
                is ApkDownloadResult.Failure -> {
                    _updateCheckState.value = UpdateCheckUiState.DownloadFailed(
                        previous = target,
                        message = result.message,
                        showDownloadHint = true
                    )
                }
            }
        }
    }

    /**
     * 拉起系统安装器。未授权「安装未知应用」时先引导去设置页，授权后回到 App 再点一次即装
     * （安装包已落盘，不重下）。
     */
    private fun startInstall(ready: UpdateCheckUiState.ReadyToInstall) {
        when (ApkInstaller.install(context, ready.apk)) {
            ApkInstaller.Result.STARTED -> {
                FileLogger.i("SettingsViewModel", "已拉起系统安装器：${ready.apk.name}")
                _updateCheckVisible.value = false
                _updateCheckState.value = UpdateCheckUiState.Idle
            }
            ApkInstaller.Result.NEED_PERMISSION -> {
                _updateCheckState.value = ready.copy(needPermission = true)
                _updateCheckVisible.value = true
                if (!ApkInstaller.openInstallPermissionSettings(context)) {
                    _updateCheckState.value = UpdateCheckUiState.DownloadFailed(
                        previous = ready.previous,
                        message = context.getString(R.string.about_update_install_failed)
                    )
                }
            }
            ApkInstaller.Result.NO_HANDLER -> {
                _updateCheckState.value = UpdateCheckUiState.DownloadFailed(
                    previous = ready.previous,
                    message = context.getString(R.string.about_update_install_failed)
                )
            }
        }
    }

    private fun verifyFailureMessage(result: ApkVerifyResult): String = when (result) {
        is ApkVerifyResult.Ok -> ""
        is ApkVerifyResult.NotAnApk -> context.getString(R.string.about_update_verify_not_apk)
        is ApkVerifyResult.PackageMismatch -> context.getString(R.string.about_update_verify_package)
        is ApkVerifyResult.SignatureMismatch -> context.getString(R.string.about_update_verify_signature)
        is ApkVerifyResult.NotNewer -> context.getString(R.string.about_update_verify_not_newer)
    }

    /** 关闭更新弹窗：只收起界面，下载中的任务继续跑（状态保留，重开可见）。 */
    fun dismissUpdateCheck() {
        _updateCheckVisible.value = false
    }

    /** 自动检查更新开关（默认开启）。 */
    fun setUpdateCheckEnabled(enabled: Boolean) {
        updateCheckSettingsRepository.autoCheckEnabled = enabled
        _updateCheckEnabled.value = enabled
    }

    /** 更新通道：稳定版 / 最新版。 */
    fun setUpdateCheckChannel(channel: UpdateChannel) {
        updateCheckSettingsRepository.channel = channel
        _updateCheckChannel.value = channel
    }

    private fun currentVersionName(): String = runCatching {
        context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "unknown"
    }.getOrDefault("unknown")

    // 仅持久化标志位——启停 Service 由 AIEditorApp 监听 enabledFlow 统一完成。
    fun setKeepaliveEnabled(enabled: Boolean) {
        viewModelScope.launch {
            keepaliveSettingsRepository.setEnabled(enabled)
        }
    }

    // 仅持久化标志位——窗口 FLAG_KEEP_SCREEN_ON 的增删由 MainActivity 监听 enabledFlow 统一完成。
    fun setScreenOnEnabled(enabled: Boolean) {
        viewModelScope.launch {
            screenOnSettingsRepository.setEnabled(enabled)
        }
    }

    fun setAgentSoundEnabled(enabled: Boolean) {
        viewModelScope.launch {
            agentSoundSettingsRepository.setEnabled(enabled)
        }
    }

    fun setLiveNotificationEnabled(enabled: Boolean) {
        viewModelScope.launch {
            liveNotificationSettingsRepository.setEnabled(enabled)
        }
    }

    fun setApprovalNotificationEnabled(enabled: Boolean) {
        viewModelScope.launch {
            approvalNotificationSettingsRepository.setEnabled(enabled)
        }
    }

    /** 拉取模型成功后是否自动移除远端已不存在的本地模型。 */
    fun setAutoRemoveStaleModels(enabled: Boolean) {
        viewModelScope.launch {
            generalSettingsRepository.setAutoRemoveStaleModels(enabled)
        }
    }

    /** 启动（含切换工作区）时进入新会话还是最近会话。 */
    fun setStartupSessionMode(mode: StartupSessionMode) {
        viewModelScope.launch {
            generalSettingsRepository.setStartupSessionMode(mode)
        }
    }

    /** 流式请求首字超时（秒）；0 表示不限制。 */
    fun setFirstByteTimeoutSec(sec: Int) {
        viewModelScope.launch {
            generalSettingsRepository.setFirstByteTimeoutSec(sec)
        }
    }

    /** 流式响应相邻数据块间隔超时（秒）；0 表示不限制。 */
    fun setStreamIdleTimeoutSec(sec: Int) {
        viewModelScope.launch {
            generalSettingsRepository.setStreamIdleTimeoutSec(sec)
        }
    }

    /** 网络请求最大重试次数；0 表示不重试。 */
    fun setMaxNetworkRetries(count: Int) {
        viewModelScope.launch {
            generalSettingsRepository.setMaxNetworkRetries(count)
        }
    }

    /** 远程模式下并发的 SFTP 通道上限。 */
    fun setSftpChannelLimit(limit: Int) {
        viewModelScope.launch {
            generalSettingsRepository.setSftpChannelLimit(limit)
        }
    }

    /** 每个会话同时运行的子代理上限。 */
    fun setSubagentMaxRunning(limit: Int) {
        viewModelScope.launch {
            generalSettingsRepository.setSubagentMaxRunning(limit)
        }
    }

    /** 回车键是否直接发送消息。 */
    fun setEnterToSend(enabled: Boolean) {
        viewModelScope.launch {
            generalSettingsRepository.setEnterToSend(enabled)
        }
    }

    /** 思考卡片是否默认展开正文。 */
    fun setAutoExpandReasoning(enabled: Boolean) {
        viewModelScope.launch {
            generalSettingsRepository.setAutoExpandReasoning(enabled)
        }
    }

    /** 自动压缩触发阈值（上下文窗口百分比，1..100）。 */
    fun setCompactionThresholdPercent(percent: Int) {
        viewModelScope.launch {
            generalSettingsRepository.setCompactionThresholdPercent(percent)
        }
    }

    /** sendFile 单个文件大小上限（MB，不小于 1）。 */
    fun setSendFileMaxSizeMb(mb: Int) {
        viewModelScope.launch {
            generalSettingsRepository.setSendFileMaxSizeMb(mb)
        }
    }

    /** goal 自主循环最大续跑轮数（不小于 1）。 */
    fun setGoalMaxTurns(turns: Int) {
        viewModelScope.launch {
            generalSettingsRepository.setGoalMaxTurns(turns)
        }
    }

    /** goal 自主循环 token 预算（不小于 1000）。 */
    fun setGoalMaxTokens(tokens: Int) {
        viewModelScope.launch {
            generalSettingsRepository.setGoalMaxTokens(tokens)
        }
    }

    /** 移除外部本地工作区时是否一并删除其聊天记录。 */
    fun setDeleteExternalWorkspaceSessions(enabled: Boolean) {
        viewModelScope.launch {
            generalSettingsRepository.setDeleteExternalWorkspaceSessions(enabled)
        }
    }

    fun setThemeMode(mode: AppThemeMode) {
        viewModelScope.launch {
            themeSettingsRepository.setThemeMode(mode)
        }
    }

    fun setThemePreset(id: String) {
        viewModelScope.launch {
            themeSettingsRepository.setThemePresetId(id)
        }
    }

    fun setDynamicColorEnabled(enabled: Boolean) {
        viewModelScope.launch {
            themeSettingsRepository.setDynamicColorEnabled(enabled)
        }
    }

    internal fun loadThemePacks() {
        viewModelScope.launch(Dispatchers.IO) { pluginManager.ensureLoaded() }
    }

    internal suspend fun applyThemePack(theme: PluginTheme, slots: Set<ThemePackSlot>): Boolean =
        pluginManager.applyTheme(theme, slots)

    internal suspend fun selectAppearancePreset(id: String): Boolean = updateThemeSource {
        themeSettingsRepository.setThemePresetId(id)
    }

    internal suspend fun selectDynamicAppearance(): Boolean = updateThemeSource {
        themeSettingsRepository.setDynamicColorEnabled(true)
    }

    internal suspend fun useBuiltInIcons(): Boolean = updateThemeSource {
        themePacks.useBuiltInIcons()
    }

    internal suspend fun selectTerminalAppearance(id: String): Boolean = updateThemeSource {
        terminalSettingsRepository.setThemeId(id)
    }

    internal suspend fun useBuiltInEditorTheme(): Boolean = updateThemeSource {
        themePacks.useBuiltInEditorTheme()
    }

    internal suspend fun selectAppearanceBackground(usePersonal: Boolean): Boolean = updateThemeSource {
        backgroundAlphaWriteJob?.cancel()
        themePacks.selectBackground(usePersonal)
    }

    internal suspend fun resetAppearanceSources(): Boolean = updateThemeSource {
        backgroundAlphaWriteJob?.cancel()
        themePacks.resetSources()
    }

    private suspend fun updateThemeSource(update: suspend () -> Unit): Boolean = try {
        update()
        true
    } catch (_: IOException) {
        false
    }

    /** 选择新背景图（拷贝到私有目录后替换）。 */
    fun setBackgroundImage(uri: Uri) {
        viewModelScope.launch {
            backgroundSettingsRepository.setBackgroundImage(uri)
        }
    }

    /** 移除背景图。 */
    fun clearBackgroundImage() {
        viewModelScope.launch {
            backgroundSettingsRepository.clearBackground()
        }
    }

    /**
     * 调节背景图透明度（0~0.2，实际范围由 BackgroundSettingsRepository 的 MIN_ALPHA/MAX_ALPHA 决定）。
     *
     * 滑块拖动会连续打进数十个值，DataStore 的写是串行的，逐个落盘会积压出肉眼可见的延迟，
     * 回读又会把整个设置页带着重组。此处只保留最后一个值，停手约 80ms 后写一次。
     */
    fun setBackgroundAlpha(alpha: Float) {
        backgroundAlphaWriteJob?.cancel()
        backgroundAlphaWriteJob = viewModelScope.launch {
            delay(BACKGROUND_ALPHA_WRITE_DEBOUNCE_MS)
            backgroundSettingsRepository.setBackgroundAlpha(alpha)
        }
    }

    /** 设置应用语言；tag 为空字符串或 null 表示跟随系统。 */
    fun setLanguage(tag: String?) {
        viewModelScope.launch {
            languageSettingsRepository.setLanguage(tag?.takeIf { it.isNotBlank() })
        }
    }

    /**
     * 切换当前选中的容器 profile，并按其 [ContainerProfile.mode] 同步切全局执行模式。
     *
     * 本地镜像 → [ExecutionMode.LOCAL_PROOT]；远程 SSH 镜像 → [ExecutionMode.REMOTE_SSH]，
     * 连接参数由 ActiveRemoteConnectionResolver 按激活 profile 实时解析，AIEditorApp 的常驻订阅据此重连。
     * 委托层每次调用读 holder，切换即时生效，无需重启。
     */
    fun setActiveContainerProfile(id: String) {
        viewModelScope.launch {
            applyProfile(id)
        }
    }

    fun openRemoteConnection(connection: RemoteConnection, onResult: (Boolean, String) -> Unit) {
        viewModelScope.launch {
            if (connection.protocol != RemoteProtocol.SFTP) {
                onResult(false, context.getString(R.string.remote_login_requires_sftp))
                return@launch
            }
            val profiles = containerSettingsRepository.customProfilesFlow.first()
            _customProfiles.value = profiles
            val existingProfile = profiles.firstOrNull { existing ->
                val ssh = existing.rootfsSource as? RootfsSource.RemoteSsh
                existing.mode == ExecutionMode.REMOTE_SSH && ssh?.connectionId == connection.id
            }
            val profile = existingProfile ?: ContainerProfile(
                id = "remote-${java.util.UUID.randomUUID()}",
                name = context.getString(R.string.remote_login_profile_name, connection.name),
                rootfsSource = RootfsSource.RemoteSsh(connection.id, DEFAULT_REMOTE_WORKSPACE_ROOT),
                shellPath = null,
                isBuiltin = false,
                mode = ExecutionMode.REMOTE_SSH,
                createdAt = System.currentTimeMillis()
            ).also { containerSettingsRepository.upsertCustomProfile(it) }

            val remotePath = normalizeRemoteWorkspacePath(
                (profile.rootfsSource as RootfsSource.RemoteSsh).remoteWorkspacePath,
                connection.username
            )
            fun authMatches(config: com.aicode.feature.agent.domain.container.RemoteConnectionConfig?): Boolean = when {
                config == null || config.host != connection.host || config.port != connection.port ||
                    config.username != connection.username || config.remoteWorkspacePath != remotePath -> false
                connection.authType.equals("key", ignoreCase = true) ->
                    (config.auth as? RemoteAuth.PrivateKey)?.privateKeyPath == connection.authData
                else -> (config.auth as? RemoteAuth.Password)?.password == connection.password
            }

            val alreadyConnected = _activeProfileId.value == profile.id &&
                executionBackendRegistry.currentBackend().id == ExecutionBackendRegistry.BUILTIN_REMOTE_SSH_ID &&
                remoteSshConnection.connectionState.value == ConnectionState.CONNECTED &&
                authMatches(remoteSshConnection.config)
            if (alreadyConnected) {
                onResult(true, "")
                return@launch
            }

            val previousGeneration = remoteSshConnection.connectionGeneration
            if (existingProfile == null) {
                _customProfiles.value = withTimeoutOrNull(5_000L) {
                    containerSettingsRepository.customProfilesFlow.first { it.any { candidate -> candidate.id == profile.id } }
                } ?: containerSettingsRepository.customProfilesFlow.first()
            }
            applyProfile(profile.id)
            _activeProfileId.first { it == profile.id }
            val state = withTimeoutOrNull(90_000L) {
                remoteSshConnection.connectionState.first {
                    remoteSshConnection.connectionGeneration > previousGeneration &&
                        it in setOf(ConnectionState.CONNECTED, ConnectionState.FAILED) &&
                        authMatches(remoteSshConnection.config)
                }
            }
            val connected = state == ConnectionState.CONNECTED && authMatches(remoteSshConnection.config)
            when {
                connected -> onResult(true, "")
                state == null -> onResult(false, context.getString(R.string.remote_login_timeout))
                else -> onResult(false, context.getString(R.string.remote_login_failed, connection.host))
            }
        }
    }

    /** 设置远程工作区模式下的默认容器（仅本地 PRoot 容器可选）。 */
    fun setDefaultContainerId(id: String) {
        viewModelScope.launch {
            containerSettingsRepository.setDefaultContainerId(id)
        }
    }

    /** 切换到指定执行后端（内置或插件后端），并持久化 activeBackendId。 */
    fun setActiveExecutionBackend(id: String) {
        viewModelScope.launch {
            if (executionBackendRegistry.currentBackend().id != id) {
                executionBackendSwitchCoordinator.cleanup(executionBackendRegistry.currentBackend())
            }
            executionBackendRegistry.setActiveBackend(id)
            executionModeRepository.setActiveBackendId(executionBackendRegistry.currentBackend().id)
        }
    }

    /** 把 [id] 应用为当前激活 profile：持久化 + 按 mode 切执行模式。找不到时回退列表第一个，再兜底内置。 */
    private suspend fun applyProfile(id: String) {
        val profile = _customProfiles.value.firstOrNull { it.id == id }
            ?: ContainerProfile.BUILTIN_ALPINE.takeIf { it.id == id }
            ?: _customProfiles.value.firstOrNull()
            ?: return
        if (profile.mode == ExecutionMode.REMOTE_SSH && profile.rootfsSource !is RootfsSource.RemoteSsh) return
        val targetBackendId = when (profile.mode) {
            ExecutionMode.LOCAL_PROOT -> ExecutionBackendRegistry.BUILTIN_LOCAL_PROOT_ID
            ExecutionMode.REMOTE_SSH -> ExecutionBackendRegistry.BUILTIN_REMOTE_SSH_ID
        }
        if (_activeProfileId.value != profile.id || executionBackendRegistry.currentBackend().id != targetBackendId) {
            executionBackendSwitchCoordinator.cleanup(executionBackendRegistry.currentBackend())
        }
        containerSettingsRepository.setActiveProfile(profile.id)
        when (profile.mode) {
            ExecutionMode.LOCAL_PROOT -> {
                executionModeRepository.setActiveBackendId(ExecutionBackendRegistry.BUILTIN_LOCAL_PROOT_ID)
                executionBackendRegistry.setActiveBackend(ExecutionBackendRegistry.BUILTIN_LOCAL_PROOT_ID)
            }

            ExecutionMode.REMOTE_SSH -> {
                // 连接参数由 ActiveRemoteConnectionResolver 按激活 profile 实时解析，AIEditorApp 的常驻订阅据此重连。
                executionModeRepository.setActiveBackendId(ExecutionBackendRegistry.BUILTIN_REMOTE_SSH_ID)
                executionBackendRegistry.setActiveBackend(ExecutionBackendRegistry.BUILTIN_REMOTE_SSH_ID)
            }
        }
    }

    /** 重置容器：内置恢复出厂（清覆盖配置 + 删 rootfs），自定义本地镜像删 rootfs 下次重新解压。远程 SSH 无本地数据，UI 不提供入口。 */
    fun resetContainer(profile: ContainerProfile) {
        if (_containerReset.value != null) return
        viewModelScope.launch {
            // 与 LSP 启动共享维护门控：先终止旧进程并拒绝新进程，再删除 rootfs。
            withLspMaintenance {
                if (profile.isBuiltin) {
                    containerSettingsRepository.upsertCustomProfile(ContainerProfile.BUILTIN_ALPINE)
                }
                withResetProgress(profile) { onProgress ->
                    containerInstaller.resetRootfs(profile, onProgress)
                }
            }
        }
    }

    /** 删 profile 附带的 rootfs 清理，带进度；内置与远程 SSH 没本地 rootfs 可删，不弹进度框。 */
    private suspend fun cleanRootfsWithProgress(profile: ContainerProfile) {
        if (profile.isBuiltin || profile.rootfsSource is RootfsSource.RemoteSsh) {
            containerInstaller.deleteCustomRootfs(profile)
            return
        }
        withResetProgress(profile) { onProgress ->
            containerInstaller.deleteCustomRootfs(profile, onProgress)
        }
    }

    /** LSP 维护门控失败时中止容器操作（fail closed），不把异常抛到 viewModelScope 造成崩溃。 */
    private suspend fun withLspMaintenance(block: suspend () -> Unit) {
        try {
            lspLocalRuntime.withMaintenance(block)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            FileLogger.w("SettingsViewModel", "LSP 维护门控失败，已中止容器操作: ${e.javaClass.simpleName}")
        }
    }

    /**
     * 包住一次 rootfs 删除：期间把已删条目数写进 [_containerReset] 驱动进度框，结束后清掉。
     * 大容器删一遍要几十秒，删除本体在 IO 线程跑，界面只等不卡。
     */
    private suspend fun withResetProgress(
        profile: ContainerProfile,
        block: suspend ((Int) -> Unit) -> Unit
    ) {
        _containerReset.value = ContainerResetUiState(profile.name, 0)
        try {
            block { deleted -> _containerReset.value = ContainerResetUiState(profile.name, deleted) }
        } finally {
            _containerReset.value = null
        }
    }

    /** 空态恢复：把内置 Alpine 默认配置重新加回列表。 */
    fun restoreBuiltinAlpine() {
        viewModelScope.launch {
            containerSettingsRepository.upsertCustomProfile(ContainerProfile.BUILTIN_ALPINE)
        }
    }

    /** 保存（新增/覆盖）自定义容器 profile。 */
    fun saveCustomContainerProfile(profile: ContainerProfile) {
        viewModelScope.launch {
            containerSettingsRepository.upsertCustomProfile(profile)
        }
    }

    /**
     * 容器列表长按拖拽排序：同步更新内存顺序（列表已重排 UI 才重绘，避免松手瞬间回跳），
     * 再异步持久化新顺序（存储顺序即显示顺序）。
     */
    fun reorderContainerProfiles(fromIndex: Int, toIndex: Int) {
        if (fromIndex == toIndex) return
        val current = _customProfiles.value
        if (fromIndex !in current.indices || toIndex !in current.indices) return
        val reordered = current.toMutableList().apply {
            add(toIndex, removeAt(fromIndex))
        }
        _customProfiles.value = reordered
        viewModelScope.launch {
            containerSettingsRepository.reorderCustomProfiles(reordered.map { it.id })
        }
    }

    /** 编辑自定义 profile：覆盖配置；若镜像来源变了则删旧 rootfs 触发重新解压。 */
    fun editCustomContainerProfile(profile: ContainerProfile) {
        viewModelScope.launch {
            // 镜像来源变化 = reimport：整个清理+保存过程都挡住 LSP 新进程，避免旧 ty 进程钉在旧 rootfs。
            withLspMaintenance {
                val old = _customProfiles.value.firstOrNull { it.id == profile.id }
                if (_activeProfileId.value == profile.id && old != profile) {
                    executionBackendSwitchCoordinator.cleanup(executionBackendRegistry.currentBackend())
                }
                val oldUri = (old?.rootfsSource as? RootfsSource.LocalFile)?.uri
                val newUri = (profile.rootfsSource as? RootfsSource.LocalFile)?.uri
                if (old != null && oldUri != newUri) {
                    cleanRootfsWithProgress(profile)
                }
                containerSettingsRepository.upsertCustomProfile(profile)
            }
        }
    }

    /** 删除容器 profile（内置 Alpine 也可删，删光后由空态恢复），连带清理本地 rootfs。 */
    fun deleteContainerProfile(profile: ContainerProfile) {
        viewModelScope.launch {
            // 删除 profile/rootfs 期间终止并挡住 LSP，防止旧进程在目录删除后继续持有 fd。
            withLspMaintenance {
                if (_activeProfileId.value == profile.id) {
                    executionBackendSwitchCoordinator.cleanup(executionBackendRegistry.currentBackend())
                }
                containerSettingsRepository.deleteCustomProfile(profile.id)
                if (_defaultContainerId.value == profile.id) {
                    val next = _customProfiles.value
                        .firstOrNull { it.id != profile.id && it.mode == ExecutionMode.LOCAL_PROOT }
                    containerSettingsRepository.setDefaultContainerId(next?.id ?: ContainerProfile.BUILTIN_ID)
                }
                cleanRootfsWithProgress(profile)
                if (_activeProfileId.value == profile.id) {
                    // 删除的是当前激活项：切到剩余第一个；列表空则回退内置 id（引擎 Alpine 兜底）
                    val remaining = _customProfiles.value.filterNot { it.id == profile.id }
                    applyProfile(remaining.firstOrNull()?.id ?: ContainerProfile.BUILTIN_ID)
                }
            }
        }
    }

    /** 标记公告已展示：把当前内容哈希写入存储，下次内容不变则不再弹；内容更新哈希变自然重新弹。 */
    fun markContainerAnnouncementShown() {
        viewModelScope.launch {
            containerSettingsRepository.markAnnouncementShown(sha256(_containerAnnouncementText.value))
        }
    }

    /** 标记「提示词」页公告已展示；与容器公告同理，内容更新（哈希变）后自动重新弹。 */
    fun markPromptsAnnouncementShown() {
        viewModelScope.launch {
            generalSettingsRepository.markPromptsAnnouncementShown(sha256(_promptsAnnouncementText.value))
        }
    }

    /** 切换全局下载源（官方/华为云/阿里云/腾讯云等）。 */
    fun setImageSource(sourceId: String) {
        _selectedImageSource.value = sourceId
    }

    /** 源显示名：按界面语言取目录 JSON 里定义的 name，跟随系统语言时按系统语言。 */
    fun sourceDisplayName(sourceId: String, languageTag: String?): String {
        val lang = languageTag?.takeIf { it.isNotBlank() } ?: java.util.Locale.getDefault().language
        val key = if (lang.startsWith("zh", ignoreCase = true)) "zh" else "en"
        return containerImageCatalog.sourceName(sourceId, key) ?: sourceId
    }

    /** 开始下载镜像：按当前架构与全局源拼 URL，进度实时写入 [_containerImageDownload]。 */
    fun startContainerImageDownload(entry: ContainerImageEntry, sourceId: String) {
        if (_containerImageDownload.value is ContainerImageDownloadUiState.Downloading) return
        val url = containerImageCatalog.urlFor(entry, sourceId, ContainerImageCatalog.CURRENT_ABI) ?: return
        val suffix = when {
            url.endsWith(".tar.gz") -> "tar.gz"
            url.endsWith(".tar.xz") || url.endsWith(".txz") -> "tar.xz"
            url.endsWith(".tgz") -> "tgz"
            else -> "tar.gz"
        }
        // 记录里存「探测到的精确版本」（如 Debian 的 12.15），文件名与后续展示都以此为准，
        // 避免用户下载到 12.15 却在文件名/容器名里看到 12。
        val version = _imageVersions.value[entry.id] ?: entry.version
        val fileName = "download_${entry.id}_${version}_${System.currentTimeMillis()}.$suffix"
        // 目录里带了官方校验和就校验（Alpine/Ubuntu 有，Debian 没有 → 传 null 跳过）
        val expectedSha256 = containerImageCatalog.sha256For(entry, ContainerImageCatalog.CURRENT_ABI)
        downloadJob = viewModelScope.launch {
            _containerImageDownload.value =
                ContainerImageDownloadUiState.Downloading(entry.id, entry.name, version, sourceId, 0, 0)
            try {
                val uri = containerImageDownloader.download(url, fileName, expectedSha256) { read, total ->
                    _containerImageDownload.value = ContainerImageDownloadUiState.Downloading(
                        entry.id, entry.name, version, sourceId, read, total
                    )
                }
                // 下载完成即持久化记录，安装与否都保留，跨重启可见。版本一并记下，
                // 之后上游发新补丁时列表才能提示「有新版」而不是一直显示「已下载」。
                containerSettingsRepository.upsertDownloadedImage(DownloadedImageRecord(entry.id, uri, version = version))
                _containerImageDownload.value =
                    ContainerImageDownloadUiState.Done(entry.id, entry.name, version, uri)
            } catch (e: kotlinx.coroutines.CancellationException) {
                _containerImageDownload.value = ContainerImageDownloadUiState.Idle
                throw e
            } catch (e: Exception) {
                _containerImageDownload.value =
                    ContainerImageDownloadUiState.Error(entry.id, e.message ?: context.getString(R.string.container_download_failed, ""))
            }
        }
    }

    /** 取消正在进行的下载（半成品文件由下载器清理）。 */
    fun cancelContainerImageDownload() {
        downloadJob?.cancel()
        downloadJob = null
    }

    /**
     * 把已下载的镜像作为自定义 profile 导入容器列表（可重复导入，每次新建 profile），后续流程与手动导入一致。
     */
    fun importDownloadedImage(entryId: String, fileUri: String) {
        val entry = _imageCatalog.value.firstOrNull { it.id == entryId } ?: return
        val record = _downloadedImages.value[entryId]
        viewModelScope.launch {
            val profile = ContainerProfile(
                id = "custom-${System.currentTimeMillis()}",
                // 用**磁盘上这份文件的实际版本**命名：记录字段优先，升级前的旧记录退回文件名解析，
                // 都拿不到才用目录当前版本。否则会出现「名字写着 3.21.8、实际解压的是 3.21.7」。
                name = entry.displayLabel(
                    record?.effectiveVersion()?.takeIf { it.isNotBlank() } ?: _imageVersions.value[entry.id]
                ),
                rootfsSource = RootfsSource.LocalFile(fileUri),
                shellPath = null,
                extraArgs = ContainerProfile.DEFAULT_PROOT_ARGS,
                isBuiltin = false
            )
            containerSettingsRepository.upsertCustomProfile(profile)
            // 保留已下载记录（含下载时的版本号，供「有新版」判定），仅标记已导入；UI 状态不消失。
            // 旧记录在这里顺带把文件名解析出的版本回写进去，下次就不必再解析。
            containerSettingsRepository.upsertDownloadedImage(
                DownloadedImageRecord(
                    entryId = entryId,
                    fileUri = fileUri,
                    version = record?.effectiveVersion().orEmpty(),
                    installed = true
                )
            )
            _containerImageDownload.value = ContainerImageDownloadUiState.Idle
        }
    }

    /** 删除已下载的镜像：清记录 + 删下载文件（仅限 rootfs_images 目录，防误删）；若正在下载该条目先取消。 */
    fun deleteDownloadedImage(entryId: String) = deleteDownloadedImages(setOf(entryId))

    /**
     * 批量删除已下载镜像（列表多选批量操作）。逐条清记录 + 删文件；
     * 正在下载的条目若在选中集合里，先取消下载再删。
     */
    fun deleteDownloadedImages(entryIds: Set<String>) {
        if (entryIds.isEmpty()) return
        val downloadingEntryId = (_containerImageDownload.value as? ContainerImageDownloadUiState.Downloading)?.entryId
        if (downloadingEntryId != null && downloadingEntryId in entryIds) {
            cancelContainerImageDownload()
        }
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                entryIds.forEach { entryId ->
                    val record = _downloadedImages.value[entryId] ?: return@forEach
                    runCatching {
                        val file = java.io.File(Uri.parse(record.fileUri).path ?: return@runCatching)
                        if (file.parentFile?.name == "rootfs_images") file.delete()
                    }
                    containerSettingsRepository.removeDownloadedImage(entryId)
                }
            }
        }
    }

    /** 设置识图模型；providerId 留空等同 [clearVisionModel]（跟随聊天模型）。 */
    fun deleteGlobalRule(rule: PermissionRule) {
        viewModelScope.launch { permissionRulesRepository.removeGlobalRule(rule) }
    }

    fun deleteProjectRule(rule: PermissionRule) {
        val name = currentProjectName.value ?: return
        viewModelScope.launch { permissionRulesRepository.removeProjectRule(name, rule) }
    }

    fun promoteRuleToGlobal(rule: PermissionRule) {
        val name = currentProjectName.value ?: return
        viewModelScope.launch { permissionRulesRepository.promoteToGlobal(name, rule) }
    }

}

/**
 * 远程模式下技能/子代理清单的“暂不可用”是否属于瞬态：
 * - 刚启动/刚切换模式时 SSH 配置或主目录尚未就绪（异常文案标识）；
 * - 读取过程中连接身份变化（刚好连上或重连，见 [RemoteAgentConfigIdentityChangedException]）。
 * 这两类后续会被连接就绪/文件变更监听重扫补齐，不应按故障打 WARN。
 */
private fun isTransientRemoteConfigError(error: java.io.IOException): Boolean =
    error is RemoteAgentConfigIdentityChangedException ||
        error.message == "SSH configuration unavailable" ||
        error.message == "SSH home unavailable"

/** 读取公告 md（zh 用中文版，其余英文版）；跟随系统语言时按系统语言判断。读取失败返回空串（空内容不弹窗）。 */
private fun loadContainerAnnouncement(context: Context, languageTag: String?): String {
    val lang = languageTag?.takeIf { it.isNotBlank() } ?: java.util.Locale.getDefault().language
    val zh = lang.startsWith("zh", ignoreCase = true)
    return runCatching {
        context.assets.open("announcements/container-guide.${if (zh) "zh" else "en"}.md")
            .bufferedReader().use { it.readText() }
    }.getOrDefault("")
}

/** 读取「提示词」页公告 md（zh 用中文版，其余英文版）；读取失败返回空串（空内容不弹窗）。 */
private fun loadPromptsAnnouncement(context: Context, languageTag: String?): String {
    val lang = languageTag?.takeIf { it.isNotBlank() } ?: java.util.Locale.getDefault().language
    val zh = lang.startsWith("zh", ignoreCase = true)
    return runCatching {
        context.assets.open("announcements/prompts-guide.${if (zh) "zh" else "en"}.md")
            .bufferedReader().use { it.readText() }
    }.getOrDefault("")
}

/** SHA-256 十六进制摘要，用于公告内容比对：内容更新则哈希变，自动重新弹出。 */
private fun sha256(text: String): String =
    java.security.MessageDigest.getInstance("SHA-256")
        .digest(text.toByteArray())
        .joinToString("") { "%02x".format(it) }

/** 文件名的扩展名（小写，不含点）是否在 [exts] 白名单内。 */
private fun String.hasExtension(exts: Set<String>): Boolean {
    val dot = lastIndexOf('.')
    if (dot < 0 || dot == length - 1) return false
    return substring(dot + 1).lowercase() in exts
}
