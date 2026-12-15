package com.momostack.app.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.momostack.app.LinkVaultApp
import com.momostack.app.backup.BackupManager
import com.momostack.app.backup.RestoreResult
import com.momostack.app.data.model.LinkItem
import com.momostack.app.data.repository.LinkVaultRepository
import com.momostack.app.data.repository.VaultStats
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

enum class FilterMode {
    ALL,
    INSTAGRAM,
    YOUTUBE,
    TWITTER,
    THREADS,
    GITHUB,
    HUGGINGFACE,
    FAVORITES,
    NOTES,
    ARCHIVED
}

class VaultViewModel(
    private val repository: LinkVaultRepository = LinkVaultApp.instance.repository
) : ViewModel() {

    private val _searchQuery = MutableStateFlow("")
    val searchQuery = _searchQuery.asStateFlow()

    private val _selectedFilter = MutableStateFlow(FilterMode.ALL)
    val selectedFilter = _selectedFilter.asStateFlow()

    private val _selectedCategory = MutableStateFlow<String?>(null)
    val selectedCategory = _selectedCategory.asStateFlow()

    private val _stats = MutableStateFlow(VaultStats(0, 0, 0))
    val stats = _stats.asStateFlow()

    val appearancePrefs = LinkVaultApp.instance.userPreferences.appearance

    fun setThemeMode(mode: String) = LinkVaultApp.instance.userPreferences.setThemeMode(mode)
    fun setDynamicColor(enabled: Boolean) = LinkVaultApp.instance.userPreferences.setDynamicColor(enabled)
    fun setCardDensity(density: String) = LinkVaultApp.instance.userPreferences.setCardDensity(density)
    fun setShowThumbnails(show: Boolean) = LinkVaultApp.instance.userPreferences.setShowThumbnails(show)
    fun setShowDomain(show: Boolean) = LinkVaultApp.instance.userPreferences.setShowDomain(show)
    fun setShowDescription(show: Boolean) = LinkVaultApp.instance.userPreferences.setShowDescription(show)
    fun setSmoothAnimations(enabled: Boolean) = LinkVaultApp.instance.userPreferences.setSmoothAnimations(enabled)

    @OptIn(ExperimentalCoroutinesApi::class)
    val items: StateFlow<List<LinkItem>> = combine(
        _searchQuery,
        _selectedFilter,
        _selectedCategory
    ) { query, filter, category ->
        Triple(query, filter, category)
    }.flatMapLatest { (query, filter, category) ->
        if (query.isNotBlank()) {
            repository.searchItems(query)
        } else if (category != null) {
            repository.getItemsByCategory(category)
        } else {
            when (filter) {
                FilterMode.ALL -> repository.getActiveItems()
                FilterMode.INSTAGRAM -> repository.getActiveItems().map { list ->
                    list.filter { item ->
                        item.domain?.contains("instagram.com") == true ||
                        item.category.equals("Instagram", ignoreCase = true)
                    }
                }
                FilterMode.YOUTUBE -> repository.getActiveItems().map { list ->
                    list.filter { item ->
                        item.domain?.contains("youtube.com") == true ||
                        item.domain?.contains("youtu.be") == true ||
                        item.category.equals("YouTube", ignoreCase = true)
                    }
                }
                FilterMode.TWITTER -> repository.getActiveItems().map { list ->
                    list.filter { item ->
                        item.domain?.contains("twitter.com") == true ||
                        item.domain?.contains("x.com") == true ||
                        item.category.contains("Twitter", ignoreCase = true)
                    }
                }
                FilterMode.THREADS -> repository.getActiveItems().map { list ->
                    list.filter { item ->
                        item.domain?.contains("threads.net") == true ||
                        item.category.equals("Threads", ignoreCase = true)
                    }
                }
                FilterMode.GITHUB -> repository.getActiveItems().map { list ->
                    list.filter { item ->
                        item.domain?.contains("github.com") == true ||
                        item.category.equals("GitHub", ignoreCase = true)
                    }
                }
                FilterMode.HUGGINGFACE -> repository.getActiveItems().map { list ->
                    list.filter { item ->
                        item.domain?.contains("huggingface.co") == true ||
                        item.category.equals("Hugging Face", ignoreCase = true)
                    }
                }
                FilterMode.FAVORITES -> repository.getFavoriteItems()
                FilterMode.NOTES -> repository.getNotesItems()
                FilterMode.ARCHIVED -> repository.getArchivedItems()
            }
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val categories = repository.getAllCategories()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    init {
        refreshStats()
    }

    fun onSearchQueryChanged(newQuery: String) {
        _searchQuery.value = newQuery
    }

    fun setFilter(filter: FilterMode) {
        _selectedFilter.value = filter
        _selectedCategory.value = null
    }

    fun setCategory(category: String?) {
        _selectedCategory.value = category
    }

    fun toggleFavorite(item: LinkItem) {
        viewModelScope.launch {
            repository.toggleFavorite(item.id)
            refreshStats()
        }
    }

    fun toggleArchive(item: LinkItem) {
        viewModelScope.launch {
            repository.toggleArchive(item.id)
            refreshStats()
        }
    }

    fun deleteItem(itemId: String) {
        viewModelScope.launch {
            repository.deleteItem(itemId)
            refreshStats()
        }
    }

    fun updateNotes(itemId: String, notes: String) {
        viewModelScope.launch {
            repository.updateNotes(itemId, notes)
            refreshStats()
        }
    }

    fun updateCategory(itemId: String, category: String) {
        viewModelScope.launch {
            repository.updateCategory(itemId, category)
        }
    }

    fun createCategory(name: String, colorHex: String = "#4F46E5", iconName: String = "folder") {
        val trimmed = name.trim()
        if (trimmed.isBlank()) return
        val entity = com.momostack.app.data.entity.CategoryEntity(
            id = java.util.UUID.randomUUID().toString(),
            name = trimmed,
            colorHex = colorHex,
            iconName = iconName,
            isSystem = false
        )
        viewModelScope.launch {
            repository.addCategory(entity)
        }
    }

    private val _openNewNoteEditor = MutableStateFlow(false)
    val openNewNoteEditor = _openNewNoteEditor.asStateFlow()

    fun requestOpenNewNote() {
        _openNewNoteEditor.value = true
    }

    fun consumeOpenNewNote() {
        _openNewNoteEditor.value = false
    }

    fun saveDirectLink(rawUrl: String, title: String? = null, notes: String? = null) {
        if (rawUrl.isBlank()) return
        val extracted = com.momostack.app.util.UrlExtractor.extract(rawUrl)
        val urlToUse = extracted.url ?: rawUrl.trim()
        val domain = extracted.domain ?: com.momostack.app.util.UrlExtractor.extractDomain(urlToUse)
        val autoTitle = title?.takeIf { it.isNotBlank() } ?: domain ?: urlToUse
        val itemId = java.util.UUID.randomUUID().toString()

        val item = LinkItem(
            id = itemId,
            url = urlToUse,
            normalizedUrl = extracted.normalizedUrl,
            title = autoTitle,
            domain = domain,
            notes = notes?.takeIf { it.isNotBlank() },
            category = com.momostack.app.classifier.AutoClassifier.classify(domain, autoTitle, notes),
            status = com.momostack.app.data.model.ProcessingStatus.PENDING
        )

        viewModelScope.launch {
            val saved = repository.saveOrMergeItem(item)
            if (saved.url.isNotBlank()) {
                com.momostack.app.worker.EnrichmentScheduler.scheduleEnrichment(LinkVaultApp.instance, saved.id)
            }
            refreshStats()
        }
    }

    fun saveDirectNote(noteContent: String, title: String? = null) {
        if (noteContent.isBlank()) return
        viewModelScope.launch {
            val autoTitle = title?.takeIf { it.isNotBlank() }
                ?: noteContent.lines().firstOrNull { it.isNotBlank() }?.replace(Regex("^#+\\s*"), "")?.take(40)
                ?: "Quick Note"

            val item = LinkItem(
                id = java.util.UUID.randomUUID().toString(),
                url = "",
                title = autoTitle,
                notes = noteContent,
                category = "Work"
            )
            repository.saveItem(item)
            refreshStats()
        }
    }

    fun refreshStats() {
        viewModelScope.launch {
            _stats.value = repository.getStats()
        }
    }

    fun refetchItem(itemId: String) {
        viewModelScope.launch {
            com.momostack.app.worker.EnrichmentScheduler.scheduleEnrichment(LinkVaultApp.instance, itemId)
        }
    }

    fun refetchPendingItems() {
        viewModelScope.launch {
            val all = repository.getActiveItems().firstOrNull() ?: return@launch
            val pendingOrMissing = all.filter {
                it.url.isNotBlank() && (it.previewImageUrl.isNullOrBlank() || it.status != com.momostack.app.data.model.ProcessingStatus.COMPLETED)
            }
            pendingOrMissing.forEach { item ->
                com.momostack.app.worker.EnrichmentScheduler.scheduleEnrichment(LinkVaultApp.instance, item.id)
            }
        }
    }

    suspend fun createAndSaveBackupFile(context: android.content.Context): Result<com.momostack.app.backup.BackupCreationResult> {
        val db = LinkVaultApp.instance.database
        return com.momostack.app.backup.BackupManager.createAndSaveBackupFile(context, db.linkItemDao(), db.categoryDao())
    }

    suspend fun restoreBackupFromUri(context: android.content.Context, uri: android.net.Uri): com.momostack.app.backup.RestoreResult {
        val db = LinkVaultApp.instance.database
        val result = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            try {
                val inputStream = context.contentResolver.openInputStream(uri)
                    ?: return@withContext com.momostack.app.backup.RestoreResult.Error("Unable to open the selected backup file")
                inputStream.use { stream ->
                    com.momostack.app.backup.BackupManager.restoreFromInputStream(context, stream, db.linkItemDao(), db.categoryDao())
                }
            } catch (e: Exception) {
                com.momostack.app.backup.RestoreResult.Error("Failed to access backup file: ${e.localizedMessage ?: "Unknown error"}")
            }
        }
        refreshStats()
        return result
    }

    suspend fun exportBackupJson(context: android.content.Context): String {
        val db = LinkVaultApp.instance.database
        return com.momostack.app.backup.BackupManager.createBackupJson(context, db.linkItemDao(), db.categoryDao())
    }

    suspend fun restoreBackupJson(context: android.content.Context, jsonString: String, clearExisting: Boolean = false): com.momostack.app.backup.RestoreResult {
        val db = LinkVaultApp.instance.database
        val result = com.momostack.app.backup.BackupManager.restoreFromJson(context, jsonString, db.linkItemDao(), db.categoryDao(), clearExisting)
        refreshStats()
        return result
    }

    fun archiveWebPage(context: android.content.Context, item: LinkItem) {
        viewModelScope.launch {
            com.momostack.app.feature.webarchive.OfflineWebArchiveManager.archiveWebPage(
                context = context,
                repository = repository,
                item = item
            )
        }
    }

    fun deleteOfflineArchive(itemId: String) {
        viewModelScope.launch {
            repository.removeOfflineArchive(itemId)
        }
    }

    /**
     * Import a browser bookmark export (Netscape HTML from Chrome/Firefox/Edge).
     * Bookmarks already in the vault — matched on the tracker-stripped
     * normalized URL, the same key saveOrMergeItem dedupes on — are skipped,
     * as are duplicates inside the file itself. Folder names become tags, and
     * the innermost folder becomes the category unless it is a browser root
     * folder, in which case the usual auto-classifier decides.
     */
    suspend fun importBookmarksFromUri(
        context: android.content.Context,
        uri: android.net.Uri
    ): Result<BookmarkImportResult> = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        try {
            val html = context.contentResolver.openInputStream(uri)?.use { stream ->
                // A 2,000-bookmark export is well under this; the cap only
                // guards against picking some unrelated huge file. Read at
                // most cap+1 bytes so the guard itself stays cheap.
                val buffer = java.io.ByteArrayOutputStream()
                val chunk = ByteArray(64 * 1024)
                var totalRead = 0
                while (true) {
                    val read = stream.read(chunk)
                    if (read < 0) break
                    totalRead += read
                    if (totalRead > MAX_BOOKMARK_FILE_BYTES) break
                    buffer.write(chunk, 0, read)
                }
                val bytes = buffer.toByteArray()
                if (totalRead > MAX_BOOKMARK_FILE_BYTES) {
                    return@withContext Result.failure(
                        IllegalArgumentException("That file is too large to be a bookmark export.")
                    )
                }
                String(bytes, Charsets.UTF_8)
            } ?: return@withContext Result.failure(
                IllegalArgumentException("Unable to open the selected file.")
            )

            val parsed = com.momostack.app.feature.bookmarkimport.BookmarkHtmlParser.parse(html)
            if (parsed.entries.isEmpty()) {
                return@withContext Result.failure(
                    IllegalArgumentException(
                        "No web bookmarks found in that file. Export bookmarks from " +
                            "your browser as an HTML file and try again."
                    )
                )
            }

            val existingKeys = repository.getAllItemsList()
                .filter { it.url.isNotBlank() }
                .map { it.normalizedUrl?.takeIf { n -> n.isNotBlank() } ?: it.url.trim().lowercase() }
                .toMutableSet()

            val browserRootFolders = setOf(
                "bookmarks bar", "bookmarks toolbar", "other bookmarks",
                "mobile bookmarks", "bookmarks menu", "favorites bar", "favourites bar"
            )
            val now = System.currentTimeMillis()
            var imported = 0
            var skippedDuplicates = 0
            val enrichmentIds = mutableListOf<String>()

            for (entry in parsed.entries) {
                val normalized = com.momostack.app.util.UrlExtractor.normalizeUrl(entry.url)
                if (!existingKeys.add(normalized)) {
                    skippedDuplicates++
                    continue
                }
                val domain = com.momostack.app.util.UrlExtractor.extractDomain(normalized)
                val leafFolder = entry.folderPath.lastOrNull()
                    ?.takeIf { it.lowercase() !in browserRootFolders }
                val item = LinkItem(
                    id = java.util.UUID.randomUUID().toString(),
                    url = entry.url,
                    normalizedUrl = normalized,
                    title = entry.title,
                    domain = domain,
                    category = leafFolder
                        ?: com.momostack.app.classifier.AutoClassifier.classify(domain, entry.title, null),
                    tags = entry.folderPath.filter { it.lowercase() !in browserRootFolders },
                    status = com.momostack.app.data.model.ProcessingStatus.PENDING,
                    createdAt = entry.addedAtMillis ?: now,
                    updatedAt = now
                )
                repository.saveItem(item)
                imported++
                // Titles already come from the bookmark file; enrichment only
                // adds previews/descriptions. Cap the background work so a
                // 2,000-bookmark import does not queue 2,000 page fetches —
                // the rest can be refreshed from Care & Maintenance.
                if (enrichmentIds.size < MAX_IMPORT_ENRICHMENTS) {
                    enrichmentIds.add(item.id)
                }
            }

            enrichmentIds.forEach { id ->
                com.momostack.app.worker.EnrichmentScheduler.scheduleEnrichment(
                    LinkVaultApp.instance, id
                )
            }
            refreshStats()

            Result.success(
                BookmarkImportResult(
                    imported = imported,
                    skippedDuplicates = skippedDuplicates,
                    skippedNonHttp = parsed.skippedNonHttp,
                    truncated = parsed.truncated
                )
            )
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /** Real statistics about the vault, computed on-device. See VaultInsights. */
    suspend fun loadVaultInsights(context: android.content.Context): com.momostack.app.feature.insights.VaultInsights =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            val items = repository.getAllItemsList()
            val screenshotCount = try {
                com.momostack.app.feature.screenshotvault.data.ScreenshotVaultDatabase
                    .getDatabase(context).screenshotDao().getScreenshotCount()
            } catch (_: Exception) {
                0
            }
            com.momostack.app.feature.insights.VaultInsights.compute(items, screenshotCount)
        }

    private companion object {
        const val MAX_BOOKMARK_FILE_BYTES = 16 * 1024 * 1024
        const val MAX_IMPORT_ENRICHMENTS = 200
    }
}

data class BookmarkImportResult(
    val imported: Int,
    val skippedDuplicates: Int,
    val skippedNonHttp: Int,
    val truncated: Boolean
)
