package com.agymac.agyremote.gecko

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.WindowInsets
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AddLink
import androidx.compose.material.icons.filled.Bookmarks
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.lifecycle.lifecycleScope
import com.agymac.agyremote.gecko.data.AppPreferences
import com.agymac.agyremote.gecko.data.RemoteBookmark
import com.agymac.agyremote.gecko.drive.DriveAuthManager
import com.agymac.agyremote.gecko.drive.DriveAuthOutcome
import com.agymac.agyremote.gecko.drive.DriveUploadResult
import com.agymac.agyremote.gecko.drive.DriveUploader
import com.agymac.agyremote.gecko.service.KeepAliveService
import kotlinx.coroutines.launch
import org.json.JSONObject
import org.mozilla.geckoview.AllowOrDeny
import org.mozilla.geckoview.ContentBlocking
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.GeckoRuntime
import org.mozilla.geckoview.GeckoRuntimeSettings
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.GeckoSessionSettings
import org.mozilla.geckoview.GeckoView
import org.mozilla.geckoview.WebExtension
import java.io.File

@OptIn(ExperimentalMaterial3Api::class)
class MainActivity : ComponentActivity() {

    private lateinit var prefs: AppPreferences
    private lateinit var driveAuth: DriveAuthManager
    private lateinit var driveUploader: DriveUploader
    private lateinit var geckoSession: GeckoSession

    private var canGoBack by mutableStateOf(false)
    private var currentUrl by mutableStateOf(AppPreferences.DEFAULT_REMOTE_URL)
    private var pageTitle by mutableStateOf("AgyRemote Gecko")
    private var loadProgress by mutableIntStateOf(100)
    private var isKeepAliveEnabled by mutableStateOf(false)
    private var bookmarks by mutableStateOf<List<RemoteBookmark>>(emptyList())

    private var isUploading by mutableStateOf(false)
    private var uploadProgress by mutableFloatStateOf(0f)
    private var uploadStatusText by mutableStateOf("")

    private var lastBackAt = 0L
    private var pendingCameraUri: Uri? = null
    private var pendingUploadUris: List<Uri> = emptyList()

    private var pendingFilePrompt: GeckoSession.PromptDelegate.FilePrompt? = null
    private var pendingFilePromptResult: GeckoResult<GeckoSession.PromptDelegate.PromptResponse>? = null

    private var bridgePort: WebExtension.Port? = null
    private var snackbarHostState: SnackbarHostState? = null

    private val driveConsentLauncher = registerForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        val uris = pendingUploadUris
        pendingUploadUris = emptyList()
        when (val outcome = driveAuth.extractTokenFromIntent(result.data)) {
            is DriveAuthOutcome.Authorized -> {
                if (uris.isNotEmpty()) executeUploads(uris, outcome.accessToken)
            }
            is DriveAuthOutcome.Error -> showToast("Drive 授权失败: ${outcome.message}")
            is DriveAuthOutcome.NeedsUserConsent -> Unit
        }
    }

    private val geckoFilePickerLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val prompt = pendingFilePrompt
        val geckoResult = pendingFilePromptResult
        pendingFilePrompt = null
        pendingFilePromptResult = null
        if (prompt == null || geckoResult == null) return@registerForActivityResult

        if (result.resultCode == RESULT_OK && result.data != null) {
            val data = result.data!!
            val clip = data.clipData
            val uris = when {
                clip != null && clip.itemCount > 0 -> Array(clip.itemCount) { i -> clip.getItemAt(i).uri }
                data.data != null -> arrayOf(data.data!!)
                else -> emptyArray()
            }
            if (uris.isNotEmpty()) {
                // 实测日志确认：直接传澎湃 OS content:// URI 会导致 GeckoView 读文件报 NotFoundError (Failed to process image)；
                // 必须先复制到本地缓存并用 Uri.fromFile(outFile) 传真实文件路径，才能通过网页的 FileReader 校验。
                val localUris = uris.mapNotNull { copyUriToLocalCache(it) }
                val finalUris = if (localUris.isNotEmpty()) localUris else uris.toList()
                val response = if (prompt.type == GeckoSession.PromptDelegate.FilePrompt.Type.SINGLE) {
                    prompt.confirm(this, finalUris.first())
                } else {
                    prompt.confirm(this, finalUris.toTypedArray())
                }
                geckoResult.complete(response)
                return@registerForActivityResult
            }
        }
        geckoResult.complete(prompt.dismiss())
    }

    private val pickMultipleMediaLauncher = registerForActivityResult(
        ActivityResultContracts.PickMultipleVisualMedia(10)
    ) { uris -> if (uris.isNotEmpty()) uploadUrisToDrive(uris) }

    private val pickDocumentsLauncher = registerForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments()
    ) { uris -> if (uris.isNotEmpty()) uploadUrisToDrive(uris) }

    private val takePictureLauncher = registerForActivityResult(
        ActivityResultContracts.TakePicture()
    ) { success ->
        val uri = pendingCameraUri
        pendingCameraUri = null
        if (success && uri != null) uploadUrisToDrive(listOf(uri))
    }

    private val cameraPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted -> if (granted) launchCameraCapture() }

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted -> setKeepAlive(granted) }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.auto(
                android.graphics.Color.TRANSPARENT,
                android.graphics.Color.TRANSPARENT
            ),
            navigationBarStyle = SystemBarStyle.auto(
                android.graphics.Color.TRANSPARENT,
                android.graphics.Color.TRANSPARENT
            )
        )
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            window.isNavigationBarContrastEnforced = false
        }

        prefs = AppPreferences(applicationContext)
        driveAuth = DriveAuthManager(applicationContext)
        driveUploader = DriveUploader(applicationContext, prefs)

        currentUrl = prefs.getCurrentUrl()
        isKeepAliveEnabled = prefs.isKeepAliveEnabled()
        bookmarks = prefs.getBookmarks()

        if (isKeepAliveEnabled) {
            KeepAliveService.start(applicationContext)
        }

        KeepAliveService.onQuickReplyListener = { replyText ->
            runOnUiThread {
                sendTextToPage(replyText, autoSend = true)
            }
        }

        val runtime = getOrCreateRuntime(applicationContext) { port ->
            bridgePort = port
            port.setDelegate(object : WebExtension.PortDelegate {
                override fun onPortMessage(message: Any, port: WebExtension.Port) {
                    val json = message as? JSONObject ?: return
                    when (json.optString("action")) {
                        "navigate_back_result" -> {
                            val handled = json.optBoolean("handled", false)
                            if (!handled) {
                                runOnUiThread { handleFallbackBack() }
                            }
                        }
                    }
                }

                override fun onDisconnect(port: WebExtension.Port) {
                    if (bridgePort == port) bridgePort = null
                }
            })
        }

        geckoSession = GeckoSession(
            GeckoSessionSettings.Builder()
                .usePrivateMode(false)
                .userAgentMode(GeckoSessionSettings.USER_AGENT_MODE_MOBILE)
                .build()
        ).apply {
            navigationDelegate = object : GeckoSession.NavigationDelegate {
                override fun onLocationChange(
                    session: GeckoSession,
                    url: String?,
                    perms: MutableList<GeckoSession.PermissionDelegate.ContentPermission>,
                    hasUserGesture: Boolean
                ) {
                    if (!url.isNullOrBlank()) {
                        currentUrl = url
                        if (url.startsWith("https://antigravity.google.com/r/")) {
                            val clean = url.substringBefore("?").substringBefore("#")
                            prefs.setCurrentUrl(clean)
                        }
                    }
                }

                override fun onCanGoBack(session: GeckoSession, canGoBack: Boolean) {
                    this@MainActivity.canGoBack = canGoBack
                }

                override fun onLoadRequest(
                    session: GeckoSession,
                    request: GeckoSession.NavigationDelegate.LoadRequest
                ): GeckoResult<AllowOrDeny> {
                    val uri = request.uri
                    if (uri.startsWith("https://drive.google.com/") || uri.startsWith("https://drive.usercontent.google.com/")) {
                        runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(uri))) }
                        return GeckoResult.fromValue(AllowOrDeny.DENY)
                    }
                    return GeckoResult.fromValue(AllowOrDeny.ALLOW)
                }
            }

            contentDelegate = object : GeckoSession.ContentDelegate {
                override fun onTitleChange(session: GeckoSession, title: String?) {
                    if (!title.isNullOrBlank()) pageTitle = title
                }

                override fun onExternalResponse(session: GeckoSession, response: org.mozilla.geckoview.WebResponse) {
                    runCatching {
                        startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(response.uri)))
                    }
                }
            }

            progressDelegate = object : GeckoSession.ProgressDelegate {
                override fun onProgressChange(session: GeckoSession, progress: Int) {
                    loadProgress = progress
                }
            }

            promptDelegate = object : GeckoSession.PromptDelegate {
                override fun onFilePrompt(
                    session: GeckoSession,
                    prompt: GeckoSession.PromptDelegate.FilePrompt
                ): GeckoResult<GeckoSession.PromptDelegate.PromptResponse> {
                    val result = GeckoResult<GeckoSession.PromptDelegate.PromptResponse>()
                    pendingFilePrompt = prompt
                    pendingFilePromptResult = result
                    // 使用标准 SAF ACTION_OPEN_DOCUMENT 替代 ACTION_GET_CONTENT，
                    // 返回标准 DocumentsProvider content:// URI（带完整 MIME 与可读流），避免澎湃 OS 定制相册 URI 导致 GeckoView 报 Failed to process image
                    val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                        addCategory(Intent.CATEGORY_OPENABLE)
                        type = "*/*"
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        putExtra(Intent.EXTRA_ALLOW_MULTIPLE, prompt.type == GeckoSession.PromptDelegate.FilePrompt.Type.MULTIPLE)
                    }
                    geckoFilePickerLauncher.launch(intent)
                    return result
                }
            }
        }

        geckoSession.open(runtime)
        geckoSession.loadUri(currentUrl)

        onBackPressedDispatcher.addCallback(
            this,
            object : OnBackPressedCallback(true) {
                override fun handleOnBackPressed() {
                    val port = bridgePort
                    if (port != null) {
                        port.postMessage(JSONObject().put("action", "navigate_back"))
                    } else {
                        handleFallbackBack()
                    }
                }
            }
        )

        handleShareIntent(intent)

        setContent {
            val darkTheme = isSystemInDarkTheme()
            MaterialTheme(
                colorScheme = if (darkTheme) darkColorScheme() else lightColorScheme()
            ) {
                val hostState = remember { SnackbarHostState() }
                snackbarHostState = hostState
                var showUploadSheet by remember { mutableStateOf(false) }
                var showSettingsDialog by remember { mutableStateOf(false) }

                Scaffold(
                    contentWindowInsets = WindowInsets(0, 0, 0, 0),
                    snackbarHost = { SnackbarHost(hostState) },
                    topBar = {
                        Surface(tonalElevation = 2.dp, shadowElevation = 2.dp) {
                            Column(modifier = Modifier.statusBarsPadding()) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(48.dp)
                                        .padding(horizontal = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(
                                        modifier = Modifier
                                            .weight(1f)
                                            .clickable { showSettingsDialog = true }
                                            .padding(horizontal = 4.dp)
                                    ) {
                                        Text(
                                            text = pageTitle,
                                            style = MaterialTheme.typography.titleSmall,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = currentUrl,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    IconButton(onClick = { showUploadSheet = true }) {
                                        Icon(
                                            Icons.Default.CloudUpload,
                                            contentDescription = "上传到 Google Drive",
                                            tint = MaterialTheme.colorScheme.primary
                                        )
                                    }
                                    IconButton(onClick = { showSettingsDialog = true }) {
                                        Icon(Icons.Default.Bookmarks, contentDescription = "书签与设置")
                                    }
                                    IconButton(onClick = { geckoSession.reload() }) {
                                        Icon(Icons.Default.Refresh, contentDescription = "刷新")
                                    }
                                }
                                if (loadProgress in 1..99) {
                                    LinearProgressIndicator(
                                        progress = { loadProgress / 100f },
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                }
                                if (isUploading) {
                                    Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)) {
                                        Text(uploadStatusText, style = MaterialTheme.typography.labelSmall)
                                        LinearProgressIndicator(
                                            progress = { uploadProgress },
                                            modifier = Modifier.fillMaxWidth()
                                        )
                                    }
                                }
                            }
                        }
                    }
                ) { innerPadding ->
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(innerPadding)
                            .imePadding()
                    ) {
                        AndroidView(
                            modifier = Modifier.fillMaxSize(),
                            factory = { ctx ->
                                GeckoView(ctx).apply { setSession(geckoSession) }
                            }
                        )
                    }
                }

                if (showUploadSheet) {
                    ModalBottomSheet(onDismissRequest = { showUploadSheet = false }) {
                        Column(modifier = Modifier.fillMaxWidth().padding(bottom = 24.dp)) {
                            Text(
                                "直传到 Google Drive (Antigravity-Inbox)",
                                style = MaterialTheme.typography.titleMedium,
                                modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp)
                            )
                            ListItem(
                                headlineContent = { Text("拍照上传") },
                                leadingContent = { Icon(Icons.Default.CameraAlt, null) },
                                modifier = Modifier.clickable {
                                    showUploadSheet = false
                                    requestCameraAndCapture()
                                }
                            )
                            ListItem(
                                headlineContent = { Text("从相册选择（支持多选）") },
                                leadingContent = { Icon(Icons.Default.PhotoLibrary, null) },
                                modifier = Modifier.clickable {
                                    showUploadSheet = false
                                    pickMultipleMediaLauncher.launch(
                                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                                    )
                                }
                            )
                            ListItem(
                                headlineContent = { Text("选择任意文件") },
                                leadingContent = { Icon(Icons.Default.FolderOpen, null) },
                                modifier = Modifier.clickable {
                                    showUploadSheet = false
                                    pickDocumentsLauncher.launch(arrayOf("*/*"))
                                }
                            )
                        }
                    }
                }

                if (showSettingsDialog) {
                    var inputUrl by remember(currentUrl) { mutableStateOf(currentUrl) }
                    var inputName by remember { mutableStateOf("") }
                    AlertDialog(
                        onDismissRequest = { showSettingsDialog = false },
                        title = { Text("AgyRemote Gecko (v${BuildConfig.VERSION_NAME})") },
                        text = {
                            Column(modifier = Modifier.fillMaxWidth()) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Icon(Icons.Default.PowerSettingsNew, null, modifier = Modifier.size(20.dp))
                                        Spacer(Modifier.width(8.dp))
                                        Column {
                                            Text("后台保活 / 超级岛", style = MaterialTheme.typography.bodyMedium)
                                            Text("保持后台活跃，防止切应用重载", style = MaterialTheme.typography.labelSmall)
                                        }
                                    }
                                    Switch(
                                        checked = isKeepAliveEnabled,
                                        onCheckedChange = { enabled ->
                                            if (enabled && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                                                ContextCompat.checkSelfPermission(this@MainActivity, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                                            ) {
                                                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                            } else {
                                                setKeepAlive(enabled)
                                            }
                                        }
                                    )
                                }
                                HorizontalDivider(modifier = Modifier.padding(vertical = 10.dp))
                                OutlinedTextField(
                                    value = inputUrl,
                                    onValueChange = { inputUrl = it },
                                    label = { Text("远程连接 URL") },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth()
                                )
                                Spacer(Modifier.height(6.dp))
                                OutlinedTextField(
                                    value = inputName,
                                    onValueChange = { inputName = it },
                                    label = { Text("书签名称") },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth()
                                )
                                Spacer(Modifier.height(8.dp))
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                                    TextButton(onClick = {
                                        if (inputUrl.isNotBlank()) {
                                            bookmarks = prefs.addOrUpdateBookmark(inputName, normalizeUrl(inputUrl))
                                            inputName = ""
                                        }
                                    }) {
                                        Icon(Icons.Default.AddLink, null, modifier = Modifier.size(18.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text("存书签")
                                    }
                                    Spacer(Modifier.width(6.dp))
                                    Button(onClick = {
                                        if (inputUrl.isNotBlank()) {
                                            val target = normalizeUrl(inputUrl)
                                            prefs.setCurrentUrl(target)
                                            geckoSession.loadUri(target)
                                            showSettingsDialog = false
                                        }
                                    }) { Text("打开") }
                                }
                                if (bookmarks.isNotEmpty()) {
                                    HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))
                                    LazyColumn(modifier = Modifier.fillMaxWidth().height(140.dp)) {
                                        items(bookmarks, key = { it.id }) { bm ->
                                            ListItem(
                                                headlineContent = { Text(bm.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                                supportingContent = { Text(bm.url, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                                trailingContent = {
                                                    IconButton(onClick = { bookmarks = prefs.removeBookmark(bm.id) }) {
                                                        Icon(Icons.Default.Delete, contentDescription = "删除")
                                                    }
                                                },
                                                modifier = Modifier.clickable {
                                                    prefs.setCurrentUrl(bm.url)
                                                    geckoSession.loadUri(bm.url)
                                                    showSettingsDialog = false
                                                }
                                            )
                                        }
                                    }
                                }
                            }
                        },
                        confirmButton = {
                            TextButton(onClick = { showSettingsDialog = false }) { Text("关闭") }
                        }
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleShareIntent(intent)
    }

    override fun onDestroy() {
        super.onDestroy()
        KeepAliveService.onQuickReplyListener = null
        geckoSession.close()
    }

    private fun handleFallbackBack() {
        if (canGoBack) {
            geckoSession.goBack()
        } else {
            val now = System.currentTimeMillis()
            if (now - lastBackAt < 2000L) {
                moveTaskToBack(true)
            } else {
                lastBackAt = now
                showToast("再滑一次退到后台（Gecko 保活）")
            }
        }
    }

    private fun setKeepAlive(enabled: Boolean) {
        prefs.setKeepAliveEnabled(enabled)
        isKeepAliveEnabled = enabled
        if (enabled) KeepAliveService.start(applicationContext) else KeepAliveService.stop(applicationContext)
    }

    private fun sendTextToPage(text: String, autoSend: Boolean) {
        copyToClipboard(text)
        val port = bridgePort
        if (port != null) {
            port.postMessage(
                JSONObject().apply {
                    put("action", "inject_text")
                    put("text", text)
                    put("autoSend", autoSend)
                }
            )
        } else {
            showToast("已复制到剪贴板，请直接粘贴")
        }
    }

    private fun uploadUrisToDrive(uris: List<Uri>) {
        if (uris.isEmpty() || isUploading) return
        lifecycleScope.launch {
            when (val auth = driveAuth.authorize()) {
                is DriveAuthOutcome.Authorized -> executeUploads(uris, auth.accessToken)
                is DriveAuthOutcome.NeedsUserConsent -> {
                    pendingUploadUris = uris
                    driveConsentLauncher.launch(IntentSenderRequest.Builder(auth.pendingIntent).build())
                }
                is DriveAuthOutcome.Error -> showToast("Drive 授权失败: ${auth.message}")
            }
        }
    }

    private fun executeUploads(uris: List<Uri>, token: String) {
        lifecycleScope.launch {
            isUploading = true
            uploadProgress = 0f
            val results = mutableListOf<DriveUploadResult>()
            try {
                uris.forEachIndexed { i, uri ->
                    uploadStatusText = "正在上传 (${i + 1}/${uris.size})..."
                    results.add(driveUploader.uploadUri(uri, token) { p -> uploadProgress = p })
                }
                val prompt = if (results.size == 1) {
                    val r = results.first()
                    "请通过 gdrive 插件读取我刚上传的文件：\n- 文件名: ${r.fileName}\n- 链接: ${r.webViewLink}"
                } else {
                    "请通过 gdrive 插件读取我刚上传的 ${results.size} 个文件：\n" +
                        results.joinToString("\n") { "- ${it.fileName}: ${it.webViewLink}" }
                }
                sendTextToPage(prompt, autoSend = false)
                showToast("已上传 ${results.size} 个文件并填入输入框")
            } catch (e: Exception) {
                showToast("上传失败: ${e.localizedMessage ?: "未知错误"}")
            } finally {
                isUploading = false
                uploadProgress = 0f
                uploadStatusText = ""
            }
        }
    }

    private fun handleShareIntent(intent: Intent?) {
        if (intent == null) return
        val uris = when (intent.action) {
            Intent.ACTION_SEND -> {
                val u = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
                } else {
                    @Suppress("DEPRECATION") intent.getParcelableExtra(Intent.EXTRA_STREAM)
                }
                if (u != null) listOf(u) else emptyList()
            }
            Intent.ACTION_SEND_MULTIPLE -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java) ?: emptyList()
                } else {
                    @Suppress("DEPRECATION") intent.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM) ?: emptyList()
                }
            }
            else -> emptyList()
        }
        if (uris.isNotEmpty()) {
            intent.action = null
            uploadUrisToDrive(uris)
        }
    }

    private fun requestCameraAndCapture() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            launchCameraCapture()
        } else {
            cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    private fun launchCameraCapture() {
        val dir = File(cacheDir, "camera").apply { mkdirs() }
        val file = File(dir, "capture_${System.currentTimeMillis()}.jpg")
        val uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", file)
        pendingCameraUri = uri
        takePictureLauncher.launch(uri)
    }

    private fun copyUriToLocalCache(uri: Uri): Uri? {
        return runCatching {
            val resolver = contentResolver
            var name = "img_${System.currentTimeMillis()}"
            resolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val idx = c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) c.getString(idx)?.takeIf { it.isNotBlank() }?.let { name = it }
                }
            }
            if (!name.contains(".")) {
                val mime = resolver.getType(uri).orEmpty()
                val ext = android.webkit.MimeTypeMap.getSingleton().getExtensionFromMimeType(mime)
                if (!ext.isNullOrBlank()) name = "$name.$ext"
            }
            val dir = File(cacheDir, "shared").apply { mkdirs() }
            val outFile = File(dir, "${System.currentTimeMillis()}_$name")
            resolver.openInputStream(uri)?.use { input ->
                outFile.outputStream().use { output -> input.copyTo(output) }
            } ?: return null
            outFile.setReadable(true, false)
            android.util.Log.d("AgyGeckoFile", "Copied ${outFile.name} (${outFile.length()} bytes)")
            Uri.fromFile(outFile)
        }.getOrNull()
    }

    private fun copyToClipboard(text: String) {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        cm?.setPrimaryClip(ClipData.newPlainText("AgyRemote", text))
    }

    private fun normalizeUrl(raw: String): String {
        val t = raw.trim()
        return if (t.startsWith("http://") || t.startsWith("https://")) t else "https://$t"
    }

    private fun showToast(msg: String) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
    }

    companion object {
        @Volatile
        private var sharedRuntime: GeckoRuntime? = null

        private fun getOrCreateRuntime(
            context: Context,
            onBridgeConnected: (WebExtension.Port) -> Unit
        ): GeckoRuntime {
            val rt = sharedRuntime ?: synchronized(this) {
                sharedRuntime ?: run {
                    // 1. 纯 TCP (HTTP/2) 长连接保活（关闭 HTTP/3 UDP 探测）
                    // 2. 放开跨站 iframe Cookie 与存储隔离（对话和插件运行在 antigravity.static.usercontent.goog 跨站 iframe 中，
                    //    Firefox 默认的 Total Cookie Protection 会隔离其 Cookie/状态导致对话和插件无限转圈）
                    val configFile = File(context.cacheDir, "geckoview-config.yaml").apply {
                        writeText(
                            """
                            prefs:
                              network.http.http3.enable: false
                              network.http.tcp_keepalive.short_lived_connections: true
                              network.http.tcp_keepalive.long_lived_connections: true
                              network.http.connection-retry-timeout: 150
                              network.cookie.cookieBehavior: 0
                              privacy.partition.network_state: false
                              privacy.trackingprotection.enabled: false
                              security.csp.enable: false
                            """.trimIndent()
                        )
                    }
                    val contentBlocking = ContentBlocking.Settings.Builder()
                        .antiTracking(ContentBlocking.AntiTracking.NONE)
                        .cookieBehavior(ContentBlocking.CookieBehavior.ACCEPT_ALL)
                        .build()
                    GeckoRuntime.create(
                        context,
                        GeckoRuntimeSettings.Builder()
                            .configFilePath(configFile.absolutePath)
                            .contentBlocking(contentBlocking)
                            .consoleOutput(true)
                            .build()
                    ).also { sharedRuntime = it }
                }
            }

            rt.webExtensionController.ensureBuiltIn(
                "resource://android/assets/agy_ext/",
                "agy-skip@agymac.com"
            ).accept { ext ->
                ext?.setMessageDelegate(
                    object : WebExtension.MessageDelegate {
                        override fun onConnect(port: WebExtension.Port) {
                            onBridgeConnected(port)
                        }
                    },
                    "agy_bridge"
                )
            }
            return rt
        }
    }
}
