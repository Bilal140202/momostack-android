package com.momostack.app.ui

import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.GridView
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.lifecycleScope
import com.momostack.app.LinkVaultApp
import com.momostack.app.classifier.AutoClassifier
import com.momostack.app.data.model.LinkItem
import com.momostack.app.data.model.ProcessingStatus
import com.momostack.app.ui.components.MomoMascotView
import com.momostack.app.ui.components.OnboardingDialog
import com.momostack.app.ui.screens.AddLinkDialog
import com.momostack.app.ui.screens.CategoriesScreen
import com.momostack.app.ui.screens.DetailScreen
import com.momostack.app.ui.screens.FullPageNoteEditor
import com.momostack.app.ui.screens.HomeScreen
import com.momostack.app.ui.screens.NoteEditorDialog
import com.momostack.app.ui.screens.NotesScreen
import com.momostack.app.ui.screens.SettingsScreen
import com.momostack.app.ui.theme.IndigoPrimary
import com.momostack.app.ui.theme.LinkVaultTheme
import com.momostack.app.ui.theme.Slate400
import com.momostack.app.ui.theme.Slate500
import com.momostack.app.ui.viewmodel.VaultViewModel
import com.momostack.app.util.UrlExtractor
import com.momostack.app.worker.EnrichmentScheduler
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID

enum class MainTab {
    HOME,
    CATEGORIES,
    NOTES,
    SETTINGS
}

class MainActivity : ComponentActivity() {

    private val viewModel: VaultViewModel by viewModels()
    private var initialReaderItem by mutableStateOf<LinkItem?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Production Security Check: Log warning if environment exhibits tampering or active debugger
        if (com.momostack.app.util.SecurityGuard.isDebuggerActive()) {
            android.util.Log.w("MainActivity", "Warning: Application is running under an active debugging environment.")
        }
        if (com.momostack.app.util.SecurityGuard.isDeviceRooted()) {
            android.util.Log.i("MainActivity", "Device root heuristics detected.")
        }

        handleShareIntent(intent)
        handleExtraRoute(intent)

        setContent {
            val appearancePrefs by viewModel.appearancePrefs.collectAsState()
            LinkVaultTheme(
                themeMode = appearancePrefs.themeMode,
                dynamicColor = appearancePrefs.dynamicColor
            ) {
                MainAppScaffold(
                    viewModel = viewModel,
                    initialReaderItem = initialReaderItem,
                    onClearInitialReaderItem = { initialReaderItem = null }
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleShareIntent(intent)
        handleExtraRoute(intent)
    }

    private fun handleExtraRoute(intent: Intent?) {
        val extraRoute = intent?.getStringExtra(EXTRA_ROUTE) ?: return
        if (extraRoute.startsWith("offline_reader/")) {
            val itemId = extraRoute.removePrefix("offline_reader/")
            lifecycleScope.launch {
                val item = withContext(Dispatchers.IO) {
                    LinkVaultApp.instance.repository.getItemById(itemId)
                }
                if (item != null) {
                    initialReaderItem = item
                }
            }
        }
    }

    private fun handleShareIntent(intent: Intent?) {
        if (intent == null || (intent.action != Intent.ACTION_SEND && intent.action != Intent.ACTION_SEND_MULTIPLE)) return

        // 1. First extract any shared text or URL
        var sharedText = intent.getStringExtra(Intent.EXTRA_TEXT)
            ?: intent.getStringExtra(Intent.EXTRA_SUBJECT)
            ?: ""

        var htmlContent: String? = null
        val clipData = intent.clipData
        if (clipData != null && clipData.itemCount > 0) {
            val item = clipData.getItemAt(0)
            if (sharedText.isBlank()) {
                sharedText = item.text?.toString() ?: ""
            }
            htmlContent = item.htmlText
        }

        // Check if shared text contains a URL (e.g. Chrome link share)
        val hasUrl = sharedText.isNotBlank() && UrlExtractor.extract(sharedText).url != null

        // 2. Only treat as image share if it's not a URL share (single or multiple)
        val imageUris: List<android.net.Uri> = when (intent.action) {
            Intent.ACTION_SEND_MULTIPLE -> {
                if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, android.net.Uri::class.java) ?: emptyList()
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableArrayListExtra<android.net.Uri>(Intent.EXTRA_STREAM) ?: emptyList()
                }
            }
            else -> {
                val single: android.net.Uri? = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(Intent.EXTRA_STREAM, android.net.Uri::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(Intent.EXTRA_STREAM)
                }
                listOfNotNull(single)
            }
        }
        val isImageShare = !hasUrl && imageUris.isNotEmpty() && (
            intent.type?.startsWith("image/") == true ||
            imageUris.any { contentResolver.getType(it)?.startsWith("image/") == true }
        )

        if (isImageShare) {
            lifecycleScope.launch {
                var savedCount = 0
                withContext(Dispatchers.IO) {
                    val db = com.momostack.app.feature.screenshotvault.data.ScreenshotVaultDatabase.getDatabase(applicationContext)
                    val repo = com.momostack.app.feature.screenshotvault.data.ScreenshotVaultRepository(applicationContext, db.screenshotDao())
                    for (uri in imageUris) {
                        try {
                            repo.importScreenshotFromUri(uri)
                            savedCount++
                        } catch (e: Exception) {
                            android.util.Log.e("MainActivity", "Failed to save shared screenshot $uri", e)
                        }
                    }
                }
                Toast.makeText(
                    applicationContext,
                    when {
                        savedCount == 1 -> "📸 Saved to Screenshot Vault"
                        savedCount > 1 -> "📸 $savedCount screenshots saved to Vault"
                        else -> "⚠️ Couldn't save screenshot — please try again"
                    },
                    if (savedCount > 0) Toast.LENGTH_SHORT else Toast.LENGTH_LONG
                ).show()
            }
            return
        }

        if (sharedText.isBlank()) return

        // Smart format if HTML is present
        val formattedBody = if (!htmlContent.isNullOrBlank() && com.momostack.app.util.RichTextFormatter.containsHtml(htmlContent)) {
            com.momostack.app.util.RichTextFormatter.htmlToMarkdown(htmlContent)
        } else if (com.momostack.app.util.RichTextFormatter.containsHtml(sharedText)) {
            com.momostack.app.util.RichTextFormatter.htmlToMarkdown(sharedText)
        } else {
            sharedText
        }

        val extracted = UrlExtractor.extract(sharedText)
        val itemId = UUID.randomUUID().toString()

        val itemToSave = if (extracted.url != null) {
            val initialCategory = AutoClassifier.classify(extracted.domain, null, null)
            LinkItem(
                id = itemId,
                url = extracted.url,
                normalizedUrl = extracted.normalizedUrl,
                title = extracted.domain ?: extracted.url,
                domain = extracted.domain,
                notes = extracted.accompanyingText ?: if (formattedBody != sharedText) formattedBody else null,
                category = initialCategory,
                status = ProcessingStatus.PENDING
            )
        } else {
            val cleanTitle = formattedBody.lines().firstOrNull { it.isNotBlank() }
                ?.replace(Regex("^#+\\s*"), "")
                ?.take(50)
                ?: "Clipboard Note"

            LinkItem(
                id = itemId,
                url = "",
                title = cleanTitle,
                notes = formattedBody,
                category = "Work",
                status = ProcessingStatus.COMPLETED
            )
        }

        lifecycleScope.launch {
            val savedItem = withContext(Dispatchers.IO) {
                LinkVaultApp.instance.repository.saveOrMergeItem(itemToSave)
            }

            if (savedItem.url.isNotBlank()) {
                EnrichmentScheduler.scheduleEnrichment(applicationContext, savedItem.id)
            }

            viewModel.refreshStats()

            Toast.makeText(
                applicationContext,
                if (savedItem.url.isNotBlank()) "🥟 Saved to MomoStack" else "📝 Note captured in MomoStack",
                Toast.LENGTH_SHORT
            ).show()
        }
    }

    companion object {
        const val EXTRA_ROUTE = "extra_route"
    }
}

@Composable
fun MainAppScaffold(
    viewModel: VaultViewModel,
    initialReaderItem: LinkItem? = null,
    onClearInitialReaderItem: () -> Unit = {}
) {
    var selectedTab by remember { mutableStateOf(MainTab.HOME) }
    var selectedItemForDetail by remember { mutableStateOf<LinkItem?>(null) }
    var selectedItemForOfflineReader by remember { mutableStateOf<LinkItem?>(null) }
    var showQuickAddChoice by remember { mutableStateOf(false) }
    var showAddLinkDialog by remember { mutableStateOf(false) }
    var showCreateNoteDialog by remember { mutableStateOf(false) }
    // First launch only: a short tour so the vault's depth (share capture,
    // screenshot OCR, offline PDFs) is visible before the empty home screen.
    var showOnboarding by remember {
        mutableStateOf(!LinkVaultApp.instance.userPreferences.hasSeenOnboarding())
    }
    val context = LocalContext.current

    // Android 13+ drops notifications silently unless POST_NOTIFICATIONS is
    // granted at runtime; the screenshot copy-text notification needs it.
    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { /* result handled by system; notification code checks areNotificationsEnabled */ }
    LaunchedEffect(Unit) {
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU &&
            androidx.core.content.ContextCompat.checkSelfPermission(
                context, android.Manifest.permission.POST_NOTIFICATIONS
            ) != android.content.pm.PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermissionLauncher.launch(android.Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    // App-open trigger for auto screenshot capture (no-op when off).
    LaunchedEffect(Unit) {
        com.momostack.app.feature.screenshotvault.service.AutoScreenshotCapture.refresh(context)
    }

    LaunchedEffect(initialReaderItem) {
        if (initialReaderItem != null) {
            selectedItemForOfflineReader = initialReaderItem
            onClearInitialReaderItem()
        }
    }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        bottomBar = {
            if (selectedItemForDetail == null && selectedItemForOfflineReader == null) {
                MomoBottomNavigationBar(
                    selectedTab = selectedTab,
                    onTabSelected = { selectedTab = it },
                    onAddClick = { showQuickAddChoice = true }
                )
            }
        }
    ) { innerPadding ->
        if (selectedItemForOfflineReader != null) {
            BackHandler {
                selectedItemForOfflineReader = null
            }
            com.momostack.app.feature.webarchive.ui.OfflineReaderScreen(
                item = selectedItemForOfflineReader!!,
                onBack = { selectedItemForOfflineReader = null },
                onDeleteArchive = {
                    viewModel.deleteOfflineArchive(selectedItemForOfflineReader!!.id)
                    selectedItemForOfflineReader = null
                }
            )
        } else if (selectedItemForDetail != null) {
            BackHandler {
                selectedItemForDetail = null
            }
            DetailScreen(
                item = selectedItemForDetail!!,
                viewModel = viewModel,
                onBack = { selectedItemForDetail = null },
                onOpenReader = { selectedItemForOfflineReader = it },
                modifier = Modifier.padding(innerPadding)
            )
        } else {
            when (selectedTab) {
                MainTab.HOME -> HomeScreen(
                    viewModel = viewModel,
                    onItemClick = { item -> selectedItemForDetail = item },
                    onOpenReader = { item -> selectedItemForOfflineReader = item },
                    modifier = Modifier.padding(innerPadding)
                )
                MainTab.CATEGORIES -> CategoriesScreen(
                    viewModel = viewModel,
                    onCategorySelected = { categoryName ->
                        viewModel.setCategory(categoryName)
                        selectedTab = MainTab.HOME
                    },
                    modifier = Modifier.padding(innerPadding)
                )
                MainTab.NOTES -> NotesScreen(
                    viewModel = viewModel,
                    onNoteSaved = { selectedTab = MainTab.NOTES },
                    modifier = Modifier.padding(innerPadding)
                )
                MainTab.SETTINGS -> SettingsScreen(
                    viewModel = viewModel,
                    modifier = Modifier.padding(innerPadding)
                )
            }
        }

        // First-run welcome tour
        if (showOnboarding) {
            OnboardingDialog(
                onDismiss = {
                    LinkVaultApp.instance.userPreferences.setOnboardingSeen(true)
                    showOnboarding = false
                },
                onSaveFirstLink = {
                    LinkVaultApp.instance.userPreferences.setOnboardingSeen(true)
                    showOnboarding = false
                    selectedTab = MainTab.HOME
                    showAddLinkDialog = true
                }
            )
        }

        // Quick Add Choice Dialog
        if (showQuickAddChoice) {
            QuickAddDialog(
                onDismiss = { showQuickAddChoice = false },
                onAddLink = { showAddLinkDialog = true },
                onAddNote = {
                    showQuickAddChoice = false
                    selectedTab = MainTab.NOTES
                    viewModel.requestOpenNewNote()
                }
            )
        }

        // Add Link Dialog
        if (showAddLinkDialog) {
            AddLinkDialog(
                onDismiss = { showAddLinkDialog = false },
                onSave = { url, title, notes ->
                    viewModel.saveDirectLink(url, title, notes)
                    Toast.makeText(context, "Saved link to MomoStack", Toast.LENGTH_SHORT).show()
                    showAddLinkDialog = false
                    selectedTab = MainTab.HOME
                }
            )
        }

        // Create Note Full-Page Setup
        if (showCreateNoteDialog) {
            FullPageNoteEditor(
                initialTitle = "",
                initialBody = "",
                isNewNote = true,
                onBack = { showCreateNoteDialog = false },
                onSave = { title, body ->
                    viewModel.saveDirectNote(body, title)
                    Toast.makeText(context, "Saved note to MomoStack", Toast.LENGTH_SHORT).show()
                    showCreateNoteDialog = false
                    selectedTab = MainTab.NOTES
                }
            )
        }
    }
}

@Composable
fun MomoBottomNavigationBar(
    selectedTab: MainTab,
    onTabSelected: (MainTab) -> Unit,
    onAddClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .navigationBarsPadding(),
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 6.dp,
        border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(72.dp)
                .padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceAround
        ) {
            // 1. Home
            BottomNavItem(
                icon = if (selectedTab == MainTab.HOME) Icons.Filled.Home else Icons.Outlined.Home,
                label = "Home",
                isSelected = selectedTab == MainTab.HOME,
                onClick = { onTabSelected(MainTab.HOME) },
                modifier = Modifier.weight(1f)
            )

            // 2. Categories
            BottomNavItem(
                icon = if (selectedTab == MainTab.CATEGORIES) Icons.Filled.GridView else Icons.Outlined.GridView,
                label = "Categories",
                isSelected = selectedTab == MainTab.CATEGORIES,
                onClick = { onTabSelected(MainTab.CATEGORIES) },
                modifier = Modifier.weight(1f)
            )

            // 3. Center Elevated + Button
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight(),
                contentAlignment = Alignment.Center
            ) {
                Surface(
                    onClick = onAddClick,
                    shape = CircleShape,
                    color = IndigoPrimary,
                    shadowElevation = 6.dp,
                    modifier = Modifier.size(50.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Filled.Add,
                            contentDescription = "Quick Add",
                            tint = Color.White,
                            modifier = Modifier.size(28.dp)
                        )
                    }
                }
            }

            // 4. Notes
            BottomNavItem(
                icon = if (selectedTab == MainTab.NOTES) Icons.Filled.Description else Icons.Outlined.Description,
                label = "Notes",
                isSelected = selectedTab == MainTab.NOTES,
                onClick = { onTabSelected(MainTab.NOTES) },
                modifier = Modifier.weight(1f)
            )

            // 5. Settings
            BottomNavItem(
                icon = if (selectedTab == MainTab.SETTINGS) Icons.Filled.Settings else Icons.Outlined.Settings,
                label = "Settings",
                isSelected = selectedTab == MainTab.SETTINGS,
                onClick = { onTabSelected(MainTab.SETTINGS) },
                modifier = Modifier.weight(1f)
            )
        }
    }
}

@Composable
fun BottomNavItem(
    icon: ImageVector,
    label: String,
    isSelected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .fillMaxHeight()
            .clickable(onClick = onClick)
            .padding(vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        if (isSelected) {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = IndigoPrimary.copy(alpha = 0.14f),
                modifier = Modifier.padding(bottom = 2.dp)
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = label,
                    tint = IndigoPrimary,
                    modifier = Modifier
                        .padding(horizontal = 14.dp, vertical = 4.dp)
                        .size(22.dp)
                )
            }
        } else {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = Slate400,
                modifier = Modifier
                    .padding(bottom = 2.dp)
                    .size(22.dp)
            )
        }
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(
                fontSize = 11.sp,
                fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal
            ),
            color = if (isSelected) IndigoPrimary else Slate500,
            // Bottom navigation labels stay on one line. "Categories" is long enough to wrap
            // on a 320dp-wide phone, which pushed the row up and broke the bar's rhythm.
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center
        )
    }
}

@Composable
fun QuickAddDialog(
    onDismiss: () -> Unit,
    onAddLink: () -> Unit,
    onAddNote: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                MomoMascotView(size = 32.dp, animate = true, holdingCard = false)
                Spacer(modifier = Modifier.width(10.dp))
                Text("Quick Add", fontWeight = FontWeight.Bold)
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            onDismiss()
                            onAddLink()
                        },
                    shape = RoundedCornerShape(12.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Surface(
                            shape = CircleShape,
                            color = IndigoPrimary.copy(alpha = 0.15f),
                            modifier = Modifier.size(40.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(Icons.Outlined.Link, contentDescription = null, tint = IndigoPrimary)
                            }
                        }
                        Spacer(modifier = Modifier.width(12.dp))
                        Column {
                            Text("Save Link", fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.titleMedium)
                            Text("Paste URL, auto-categorize & enrich", color = Slate500, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }

                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            onDismiss()
                            onAddNote()
                        },
                    shape = RoundedCornerShape(12.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Surface(
                            shape = CircleShape,
                            color = Color(0xFFF43F5E).copy(alpha = 0.15f),
                            modifier = Modifier.size(40.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(Icons.Outlined.Description, contentDescription = null, tint = Color(0xFFF43F5E))
                            }
                        }
                        Spacer(modifier = Modifier.width(12.dp))
                        Column {
                            Text("New Note", fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.titleMedium)
                            Text("Capture thoughts, snippets & memos", color = Slate500, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        }
    )
}
