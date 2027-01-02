package com.legitbydefault.mymedia

import android.Manifest
import android.content.Context
import android.net.Uri
import android.content.Intent
import android.content.pm.PackageManager
import android.app.Activity
import android.app.RecoverableSecurityException
import android.content.ContentValues
import android.provider.MediaStore
import android.widget.Toast
import android.os.Build
import android.os.Bundle
import android.graphics.drawable.AnimatedImageDrawable
import android.graphics.ImageDecoder
import android.util.Size
import android.widget.ImageView
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Collections
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkInfo
import com.legitbydefault.mymedia.semantic.MediaEmbeddingWorker
import com.legitbydefault.mymedia.semantic.TinyClipEncoderProvider
import androidx.media3.common.MediaItem as PlayerMediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

private val Ink = Color(0xFF101114)
private val Panel = Color(0xFF1B1D22)
private val Accent = Color(0xFF83A9FF)
private val Paper = Color(0xFFF4F5F7)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = false
            isAppearanceLightNavigationBars = false
        }
        window.statusBarColor = android.graphics.Color.TRANSPARENT
        window.navigationBarColor = android.graphics.Color.TRANSPARENT
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            window.isNavigationBarContrastEnforced = false
        }
        setContent { MyMediaApp() }
    }
}

private fun MediaItem.albumKey(): String =
    bucketId?.takeIf { it.isNotBlank() }?.let { "bucket:$it" }
        ?: relativePath?.trim('/')?.takeIf { it.isNotBlank() }?.let { "path:$it" }
        ?: "name:${bucketName?.takeIf { it.isNotBlank() } ?: "Other"}"

private fun MediaItem.albumDisplayName(): String =
    bucketName?.takeIf { it.isNotBlank() }
        ?: relativePath?.trimEnd('/')?.substringAfterLast('/')?.takeIf { it.isNotBlank() }
        ?: "Other"

@Composable
private fun MyMediaApp() {
    val context = LocalContext.current
    var media by remember { mutableStateOf<List<MediaItem>>(emptyList()) }
    var granted by remember { mutableStateOf(hasMediaPermission(context)) }
    var query by remember { mutableStateOf("") }
    var visualSearchMode by remember { mutableStateOf(false) }
    var visualResults by remember { mutableStateOf<List<MediaItem>?>(null) }
    var visualSearchError by remember { mutableStateOf<String?>(null) }
    var isVisualSearching by remember { mutableStateOf(false) }
    var visualSearchRequestToken by remember { mutableIntStateOf(0) }
    var selectedFilter by remember { mutableStateOf("All") }
    var selectedTab by remember { mutableStateOf("Pictures") }
    var openedAlbum by remember { mutableStateOf<Pair<String, String>?>(null) }
    var openedFolderPath by remember { mutableStateOf<String?>(null) }
    var showAbout by remember { mutableStateOf(false) }
    var showSettings by remember { mutableStateOf(false) }
    var showHelp by remember { mutableStateOf(false) }
    var drawerOpen by remember { mutableStateOf(false) }
    val drawerState = rememberDrawerState(initialValue = DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    val lifecycleOwner = LocalLifecycleOwner.current
    var previewEnabled by remember {
        mutableStateOf(context.getSharedPreferences("my_media_local", Context.MODE_PRIVATE).getBoolean("press_preview_enabled", true))
    }
    var previewItem by remember { mutableStateOf<MediaItem?>(null) }
    val previewPlayer = remember { ExoPlayer.Builder(context).build().apply { repeatMode = Player.REPEAT_MODE_ONE } }
    DisposableEffect(previewPlayer) { onDispose { previewPlayer.release() } }
    LaunchedEffect(previewItem?.uri, previewItem?.kind, previewEnabled) {
        val item = previewItem
        if (!previewEnabled || item?.kind != MediaKind.VIDEO) {
            previewPlayer.pause()
            previewPlayer.clearMediaItems()
        } else {
            previewPlayer.setMediaItem(PlayerMediaItem.fromUri(item.uri))
            previewPlayer.prepare()
            previewPlayer.playWhenReady = true
        }
    }
    LaunchedEffect(previewEnabled) { if (!previewEnabled) previewItem = null }
    LaunchedEffect(selectedTab, selectedFilter, query, visualSearchMode, openedAlbum, openedFolderPath) {
        previewItem = null
    }
    // Discard results from an earlier query or search mode immediately.
    // The in-flight encoder may finish, but its request token will no longer match.
    LaunchedEffect(query, visualSearchMode) {
        visualSearchRequestToken += 1
        visualResults = null
        visualSearchError = null
        // A query change invalidates the previous request immediately, so the
        // Search action is available while that stale encoder call winds down.
        isVisualSearching = false
    }
    var openedMedia by remember { mutableStateOf<MediaItem?>(null) }
    var showDeleteConfirmation by remember { mutableStateOf(false) }
    var destinationTreeUri by remember { mutableStateOf(context.getSharedPreferences("my_media_local", Context.MODE_PRIVATE).getString("destination_tree_uri", null)) }
    var fileOperationMode by remember { mutableStateOf<String?>(null) }
    var fileOperationBusy by remember { mutableStateOf(false) }
    var pendingMoveDelete by remember { mutableStateOf(false) }
    var showRenameDialog by remember { mutableStateOf(false) }
    var renameText by remember { mutableStateOf("") }
    var pendingRename by remember { mutableStateOf<Pair<MediaItem, String>?>(null) }
    var favorites by remember {
        mutableStateOf(
            context.getSharedPreferences("my_media_local", Context.MODE_PRIVATE)
                .getStringSet("favorites", mutableSetOf<String>())?.toSet() ?: emptySet()
        )
    }
    var selectedSort by remember { mutableStateOf("Newest") }
    var showSortMenu by remember { mutableStateOf(false) }

    var mediaRefreshToken by remember { mutableIntStateOf(0) }
    var isLoadingMedia by remember { mutableStateOf(false) }
    var mediaLoadError by remember { mutableStateOf<String?>(null) }
    var localIndexStats by remember { mutableStateOf(MediaIndexStats(0, 0, 0L)) }

    fun refreshIndexStats() {
        scope.launch {
            localIndexStats = withContext(Dispatchers.IO) {
                val database = MediaIndexDatabase(context)
                try {
                    database.stats()
                } finally {
                    database.close()
                }
            }
        }
    }

    fun retryFailedEmbeddings() {
        scope.launch {
            withContext(Dispatchers.IO) {
                val database = MediaIndexDatabase(context)
                try {
                    database.retryFailedEmbeddings()
                } finally {
                    database.close()
                }
            }
            MediaEmbeddingWorker.enqueue(context)
            refreshIndexStats()
        }
    }

    fun runVisualSearch() {
        val searchText = query.trim()
        if (searchText.isBlank()) return
        visualSearchRequestToken += 1
        val requestToken = visualSearchRequestToken
        visualResults = null
        visualSearchError = null
        isVisualSearching = true
        scope.launch {
            try {
                val matches = withContext(Dispatchers.IO) {
                    val encoder = TinyClipEncoderProvider.get(context)
                    val queryEmbedding = encoder.encodeText(searchText)
                    val database = MediaIndexDatabase(context)
                    try {
                        database.searchEmbeddings(queryEmbedding, encoder.modelKey).map { it.item }
                    } finally {
                        database.close()
                    }
                }
                if (requestToken == visualSearchRequestToken) visualResults = matches
            } catch (error: Exception) {
                if (requestToken == visualSearchRequestToken) {
                    visualSearchError = error.localizedMessage ?: "Visual search failed."
                }
            } finally {
                if (requestToken == visualSearchRequestToken) {
                    isVisualSearching = false
                }
            }
        }
    }

    fun refresh(forceFullScan: Boolean = false) {
        mediaRefreshToken += 1
        val requestToken = mediaRefreshToken
        scope.launch {
            mediaLoadError = null
            // Restore the last indexed library immediately on app open. The
            // incremental MediaStore query then updates it without blocking the gallery.
            val cachedItems = if (!forceFullScan && hasFullMediaAccess(context)) {
                withContext(Dispatchers.IO) {
                    val database = MediaIndexDatabase(context)
                    try {
                        database.allMedia()
                    } finally {
                        database.close()
                    }
                }
            } else emptyList()
            if (requestToken == mediaRefreshToken && cachedItems.isNotEmpty()) {
                media = cachedItems
            }
            isLoadingMedia = media.isEmpty()
            val scanResult = withContext(Dispatchers.IO) {
                if (!hasMediaPermission(context)) {
                    Triple(
                        emptyList<MediaItem>(),
                        null,
                        "Media access is disabled. Grant access in Android Settings to show your library."
                    )
                } else {
                    runCatching {
                        val repository = MediaStoreRepository(context)
                        val fullAccess = hasFullMediaAccess(context)
                        val database = MediaIndexDatabase(context)
                        val scan: MediaScanResult
                        val stats: MediaIndexStats
                        val visibleItems: List<MediaItem>
                        try {
                            val checkpoint = if (fullAccess) database.mediaStoreCheckpoint() else null
                            scan = if (!forceFullScan && checkpoint != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                                repository.scanMediaSince(checkpoint.generation, checkpoint.volumeVersion)
                            } else {
                                repository.scanMedia()
                            }
                            database.sync(
                                scan.items,
                                removeMissing = scan.complete && fullAccess && !scan.incremental,
                                scanStartedAt = scan.scanStartedAt,
                                checkpoint = if (scan.complete && fullAccess && scan.generation > 0L) {
                                    MediaStoreCheckpoint(scan.generation, scan.volumeVersion)
                                } else null,
                                fullReconciliation = scan.complete && fullAccess && !scan.incremental
                            )
                            stats = database.stats()
                            visibleItems = if (scan.incremental && scan.complete) database.allMedia() else scan.items
                        } finally {
                            database.close()
                        }
                        MediaEmbeddingWorker.enqueue(context)
                        val replaceVisibleMedia = MediaScanDisplayPolicy.shouldReplaceVisibleMedia(
                            scanComplete = scan.complete,
                            hasAnyAccess = true,
                            hasFullAccess = fullAccess
                        )
                        Triple(
                            if (replaceVisibleMedia) visibleItems else null,
                            stats,
                            if (scan.complete) null else
                                "Android could not read every media collection. The list shows only items currently returned by Android; retry the refresh."
                        )
                    }.getOrElse { error ->
                        Triple(
                            null,
                            null,
                            error.localizedMessage ?: "Could not refresh the media library. Your existing view has been kept."
                        )
                    }
                }
            }
            // Ignore an older scan if a newer refresh was requested while it was running.
            if (requestToken == mediaRefreshToken) {
                scanResult.first?.let { media = it }
                scanResult.second?.let { localIndexStats = it }
                mediaLoadError = scanResult.third
                isLoadingMedia = false
            }
        }
    }

    fun updateMediaDisplayName(item: MediaItem, newName: String) {
        val values = ContentValues().apply { put(MediaStore.MediaColumns.DISPLAY_NAME, newName) }
        val updated = context.contentResolver.update(item.uri, values, null, null)
        if (updated <= 0) throw IllegalStateException("Android did not rename the file.")
        openedMedia = item.copy(name = newName)
        refresh()
        Toast.makeText(context, "File renamed.", Toast.LENGTH_SHORT).show()
    }

    val renameApproval = rememberLauncherForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        val pending = pendingRename
        pendingRename = null
        if (result.resultCode == Activity.RESULT_OK && pending != null) {
            runCatching { updateMediaDisplayName(pending.first, pending.second) }
                .onFailure { Toast.makeText(context, it.localizedMessage ?: "Rename failed.", Toast.LENGTH_LONG).show() }
        } else if (pending != null) {
            Toast.makeText(context, "Rename was not approved.", Toast.LENGTH_SHORT).show()
        }
    }

    fun requestRename(item: MediaItem, newName: String) {
        try {
            MediaNamePolicy.requireValidDisplayName(newName)
            if (newName == item.name) return
            val collection = if (item.kind == MediaKind.VIDEO) {
                MediaStore.Video.Media.EXTERNAL_CONTENT_URI
            } else {
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI
            }
            val collision = context.contentResolver.query(
                collection,
                arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME),
                "${MediaStore.MediaColumns.RELATIVE_PATH} = ?",
                arrayOf(item.relativePath.orEmpty()),
                null
            )?.use { cursor ->
                val idColumn = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
                val nameColumn = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.DISPLAY_NAME)
                var found = false
                while (cursor.moveToNext()) {
                    if (cursor.getLong(idColumn) != item.id &&
                        cursor.getString(nameColumn).equals(newName, ignoreCase = true)
                    ) {
                        found = true
                        break
                    }
                }
                found
            } ?: false
            if (collision) throw IllegalArgumentException("A file with that name already exists in this folder.")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                pendingRename = item to newName
                val request = MediaStore.createWriteRequest(context.contentResolver, listOf(item.uri))
                renameApproval.launch(IntentSenderRequest.Builder(request.intentSender).build())
            } else {
                try {
                    updateMediaDisplayName(item, newName)
                } catch (error: RecoverableSecurityException) {
                    pendingRename = item to newName
                    renameApproval.launch(IntentSenderRequest.Builder(error.userAction.actionIntent.intentSender).build())
                }
            }
        } catch (error: Exception) {
            pendingRename = null
            Toast.makeText(context, error.localizedMessage ?: "Rename failed.", Toast.LENGTH_LONG).show()
        }
    }

    val deleteApproval = rememberLauncherForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            if (pendingMoveDelete) Toast.makeText(context, "Move completed.", Toast.LENGTH_SHORT).show()
            pendingMoveDelete = false
            openedMedia = null
            refresh()
        } else if (pendingMoveDelete) {
            pendingMoveDelete = false
            Toast.makeText(context, "Copy created; original kept because deletion was not approved.", Toast.LENGTH_LONG).show()
        }
    }

    val destinationFolderPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null) {
            val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            runCatching { context.contentResolver.takePersistableUriPermission(uri, flags) }
                .onSuccess {
                    destinationTreeUri = uri.toString()
                    context.getSharedPreferences("my_media_local", Context.MODE_PRIVATE)
                        .edit().putString("destination_tree_uri", uri.toString()).apply()
                    Toast.makeText(context, "Destination folder saved.", Toast.LENGTH_SHORT).show()
                }
                .onFailure {
                    Toast.makeText(context, "Android did not grant persistent folder access.", Toast.LENGTH_LONG).show()
                }
        }
    }

    fun requestDelete(item: MediaItem) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val request = MediaStore.createDeleteRequest(context.contentResolver, listOf(item.uri))
                deleteApproval.launch(IntentSenderRequest.Builder(request.intentSender).build())
            } else {
                val deleted = context.contentResolver.delete(item.uri, null, null)
                if (deleted > 0) {
                    if (pendingMoveDelete) Toast.makeText(context, "Move completed.", Toast.LENGTH_SHORT).show()
                    pendingMoveDelete = false
                    openedMedia = null
                    refresh()
                } else {
                    val wasMove = pendingMoveDelete
                    pendingMoveDelete = false
                    Toast.makeText(
                        context,
                        if (wasMove) "Copy created; original kept because Android did not delete it." else "The file was not deleted.",
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
        } catch (error: RecoverableSecurityException) {
            deleteApproval.launch(
                IntentSenderRequest.Builder(error.userAction.actionIntent.intentSender).build()
            )
        } catch (error: SecurityException) {
            if (pendingMoveDelete) {
                pendingMoveDelete = false
                Toast.makeText(context, "Copy created; original kept because deletion was denied.", Toast.LENGTH_LONG).show()
            } else Toast.makeText(context, "Android denied permission to delete this file.", Toast.LENGTH_LONG).show()
        } catch (error: Exception) {
            if (pendingMoveDelete) {
                pendingMoveDelete = false
                Toast.makeText(context, "Copy created; original kept because deletion failed.", Toast.LENGTH_LONG).show()
            } else Toast.makeText(context, "Delete failed: ${error.localizedMessage ?: "unknown error"}", Toast.LENGTH_LONG).show()
        }
    }

    val permissions = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        granted = hasMediaPermission(context)
    }

    LaunchedEffect(granted) {
        if (granted) {
            refresh()
            val periodicIndex = PeriodicWorkRequestBuilder<MediaIndexWorker>(12, TimeUnit.HOURS).build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                "my-media-local-index",
                ExistingPeriodicWorkPolicy.KEEP,
                periodicIndex
            )
        }
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                granted = hasMediaPermission(context)
                refresh()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    MaterialTheme(
        colorScheme = darkColorScheme(
            background = Ink,
            surface = Panel,
            primary = Accent,
            onBackground = Paper,
            onSurface = Paper
        )
    ) {
        ModalNavigationDrawer(
            drawerState = drawerState,
            scrimColor = Color.Black.copy(alpha = 0.48f),
            drawerContent = {
                ModalDrawerSheet(
                    drawerContainerColor = Color(0xE61B1D22),
                    modifier = Modifier.width(292.dp)
                ) {
                    Column(Modifier.fillMaxWidth().padding(18.dp)) {
                        Text("MY MEDIA", color = Accent, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                        Text("Your library", color = Paper, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(24.dp))
                        TextButton(onClick = { showSettings = false; scope.launch { drawerState.close() } }, modifier = Modifier.fillMaxWidth()) {
                            Text("Gallery", color = Paper, modifier = Modifier.fillMaxWidth())
                        }
                        TextButton(onClick = { showSettings = true; scope.launch { drawerState.close() } }, modifier = Modifier.fillMaxWidth()) {
                            Text("Settings", color = Paper, modifier = Modifier.fillMaxWidth())
                        }
                        TextButton(onClick = { showAbout = true; scope.launch { drawerState.close() } }, modifier = Modifier.fillMaxWidth()) {
                            Text("About My Media", color = Paper, modifier = Modifier.fillMaxWidth())
                        }
                    }
                }
            }
        ) {
        if (showHelp) {
            HelpPage(onBack = { showHelp = false })
        } else if (showSettings) {
            SettingsPage(
                previewEnabled = previewEnabled,
                onPreviewEnabledChange = { enabled ->
                    previewEnabled = enabled
                    context.getSharedPreferences("my_media_local", Context.MODE_PRIVATE)
                        .edit().putBoolean("press_preview_enabled", enabled).apply()
                },
                onOpenHelp = { showHelp = true },
                destinationFolderName = destinationTreeUri?.let { raw ->
                    runCatching { androidx.documentfile.provider.DocumentFile.fromTreeUri(context, Uri.parse(raw))?.name }.getOrNull()
                },
                onChooseDestination = { destinationFolderPicker.launch(destinationTreeUri?.let(Uri::parse)) },
                localIndexStats = localIndexStats,
                onIndexNow = { refresh(forceFullScan = true) },
                onRetryFailed = { retryFailedEmbeddings() },
                onRefreshStats = { refreshIndexStats() },
                onClearDestination = {
                    destinationTreeUri?.let { raw ->
                        runCatching {
                            context.contentResolver.releasePersistableUriPermission(
                                Uri.parse(raw),
                                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                            )
                        }
                    }
                    destinationTreeUri = null
                    context.getSharedPreferences("my_media_local", Context.MODE_PRIVATE).edit().remove("destination_tree_uri").apply()
                },
                onBack = { showSettings = false }
            )
        } else Column(
            Modifier.fillMaxSize().background(Ink).windowInsetsPadding(WindowInsets.safeDrawing).padding(horizontal = 16.dp)
        ) {
            Spacer(Modifier.height(18.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { scope.launch { drawerState.open() } }) {
                    Icon(Icons.Default.Menu, contentDescription = "Open menu", tint = Paper)
                }
                Box(
                    Modifier.size(42.dp).background(Accent, RoundedCornerShape(12.dp)),
                    contentAlignment = Alignment.Center
                ) {
                    Text("MM", color = Ink, fontWeight = FontWeight.Black)
                }
                Spacer(Modifier.width(12.dp))
                Column {
                    Text("My Media", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                    Text("YOUR LIBRARY · ON THIS DEVICE", style = MaterialTheme.typography.labelSmall, color = Color.LightGray)
                }
                Spacer(Modifier.weight(1f))
            }
            Spacer(Modifier.height(22.dp))
            OutlinedTextField(
                value = query,
                onValueChange = {
                    query = it
                    visualSearchRequestToken += 1
                    visualResults = null
                    visualSearchError = null
                },
                modifier = Modifier.fillMaxWidth(),
                placeholder = { Text(if (visualSearchMode) "Describe what you're looking for" else "Search filenames") },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = Accent,
                    unfocusedBorderColor = Color(0xFF41434A),
                    focusedTextColor = Paper,
                    unfocusedTextColor = Paper,
                    cursorColor = Accent
                )
            )
            Spacer(Modifier.height(8.dp))
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilterChip(
                    selected = !visualSearchMode,
                    onClick = {
                        visualSearchMode = false
                        visualSearchRequestToken += 1
                        visualResults = null
                        visualSearchError = null
                    },
                    label = { Text("Filename") }
                )
                FilterChip(
                    selected = visualSearchMode,
                    onClick = {
                        visualSearchMode = true
                        visualSearchRequestToken += 1
                        visualResults = null
                        visualSearchError = null
                    },
                    label = { Text("Visual") }
                )
                if (visualSearchMode) {
                    TextButton(
                        onClick = { runVisualSearch() },
                        enabled = query.isNotBlank() && !isVisualSearching
                    ) {
                        if (isVisualSearching) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                color = Accent,
                                strokeWidth = 2.dp
                            )
                            Spacer(Modifier.width(6.dp))
                        }
                        Text(if (isVisualSearching) "Searching" else "Search contents", color = Accent)
                    }
                }
            }
            if (visualSearchError != null) {
                Text(visualSearchError!!, color = Color(0xFFFF8A80), style = MaterialTheme.typography.bodySmall)
            } else if (visualSearchMode && query.isNotBlank() && visualResults == null && !isVisualSearching) {
                Text("Enter a description, then tap Search contents. Results include only media already indexed.", color = Color.LightGray, style = MaterialTheme.typography.bodySmall)
            } else if (visualSearchMode && visualResults != null) {
                val resultCount = visualResults!!.size
                val statusText = when {
                    resultCount > 0 -> "$resultCount visual matches"
                    localIndexStats.indexedEmbeddingCount == 0 -> "No visual embeddings are ready. Open Settings and tap Index now."
                    else -> "No close visual matches. Try a broader description."
                }
                Text(statusText, color = Color.LightGray, style = MaterialTheme.typography.bodySmall)
            }
            Spacer(Modifier.height(10.dp))
            Row(
                Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                listOf("All", "Photos", "Videos", "GIFs", "Favorites").forEach { filter ->
                    FilterChip(
                        selected = selectedFilter == filter,
                        onClick = { selectedFilter = filter },
                        label = { Text(filter) }
                    )
                }
            }
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("Pictures", "Albums", "Folders").forEach { tab ->
                    TextButton(onClick = { selectedTab = tab; if (tab == "Albums") openedAlbum = null; if (tab == "Folders") openedFolderPath = null }) {
                        Icon(
                            if (tab == "Pictures") Icons.Default.Collections else Icons.Default.Folder,
                            contentDescription = null,
                            tint = if (selectedTab == tab) Accent else Color.Gray
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(tab, color = if (selectedTab == tab) Accent else Color.Gray)
                    }
                }
                Spacer(Modifier.weight(1f))
                Box {
                    TextButton(onClick = { showSortMenu = true }) {
                        Text("Sort: $selectedSort", color = Accent)
                    }
                    DropdownMenu(expanded = showSortMenu, onDismissRequest = { showSortMenu = false }) {
                        listOf("Newest", "Oldest", "Name").forEach { sort ->
                            DropdownMenuItem(
                                text = { Text(sort) },
                                onClick = { selectedSort = sort; showSortMenu = false }
                            )
                        }
                    }
                }
                Text("${media.size} ITEMS", color = Color.Gray, style = MaterialTheme.typography.labelSmall)
            }
            mediaLoadError?.let { message ->
                Text(
                    message,
                    color = Color(0xFFFFCC80),
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(bottom = 8.dp)
                )
            }

            if (!granted) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("Your library is waiting", style = MaterialTheme.typography.titleLarge)
                        Spacer(Modifier.height(8.dp))
                        Text("Allow access to photos and videos stored on this device.", color = Color.LightGray)
                        Spacer(Modifier.height(16.dp))
                        Button(onClick = { permissions.launch(requiredPermissions()) }) {
                            Text("Allow media access")
                        }
                    }
                }
            } else {
                val accessibleUris = remember(media) {
                    media.mapTo(HashSet()) { it.uri.toString() }
                }
                val searchSource = if (visualSearchMode && query.isNotBlank()) {
                    MediaSearchResultPolicy.onlyCurrentlyAccessible(visualResults.orEmpty(), accessibleUris) { it.uri.toString() }
                } else media
                val filtered = searchSource.filter { item ->
                    val typeMatch = when (selectedFilter) {
                        "Photos" -> item.kind == MediaKind.PHOTO
                        "Videos" -> item.kind == MediaKind.VIDEO
                        "GIFs" -> item.kind == MediaKind.GIF
                        "Favorites" -> item.uri.toString() in favorites
                        else -> true
                    }
                    val queryMatch = visualSearchMode || query.isBlank() || item.name.contains(query, ignoreCase = true)
                    typeMatch && queryMatch
                }.let { list ->
                    if (visualSearchMode && query.isNotBlank()) list else when (selectedSort) {
                        "Oldest" -> list.sortedBy { it.dateAdded }
                        "Name" -> list.sortedBy { it.name.lowercase(Locale.ROOT) }
                        else -> list.sortedByDescending { it.dateAdded }
                    }
                }
                if (selectedTab == "Folders") {
                    val currentPath = openedFolderPath.orEmpty()
                    val normalizedPaths = filtered.mapNotNull { item ->
                        item.relativePath?.trim('/')?.takeIf { it.isNotBlank() }
                    }
                    val prefix = if (currentPath.isBlank()) "" else "$currentPath/"
                    val childFolders = normalizedPaths.mapNotNull { path ->
                        if (!path.startsWith(prefix)) return@mapNotNull null
                        val remainder = path.removePrefix(prefix)
                        val next = remainder.substringBefore('/')
                        if (next.isBlank()) null else "$prefix$next"
                    }.distinct().sortedBy { it.substringAfterLast('/').lowercase(Locale.ROOT) }
                    val folderFiles = filtered.filter {
                        (it.relativePath?.trim('/') ?: "") == currentPath
                    }
                    if (currentPath.isNotBlank()) {
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                            IconButton(onClick = {
                                openedFolderPath = currentPath.substringBeforeLast('/', "").ifBlank { null }
                            }) {
                                Icon(Icons.Default.ArrowBack, contentDescription = "Back to folders", tint = Paper)
                            }
                            Text(currentPath.substringAfterLast('/'), color = Paper, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                            Spacer(Modifier.weight(1f))
                            Text("${folderFiles.size} ITEMS", color = Color.Gray, style = MaterialTheme.typography.labelSmall)
                        }
                        Text(currentPath, color = Color.Gray, style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(start = 12.dp, bottom = 8.dp))
                    } else {
                        Text("DEVICE FOLDERS", color = Color.Gray, style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(start = 8.dp, bottom = 8.dp))
                    }
                    if (childFolders.isEmpty() && folderFiles.isEmpty()) {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Text("No folders or media here.", color = Color.Gray)
                        }
                    } else {
                        if (childFolders.isNotEmpty()) {
                            LazyVerticalGrid(
                                columns = GridCells.Fixed(2),
                                contentPadding = PaddingValues(bottom = 8.dp),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                                modifier = Modifier.heightIn(max = 220.dp)
                            ) {
                                items(childFolders, key = { it }) { path ->
                                    val label = path.substringAfterLast('/')
                                    val count = filtered.count { it.relativePath?.trim('/')?.startsWith(path) == true }
                                    Column(
                                        Modifier.fillMaxWidth()
                                            .background(Panel, RoundedCornerShape(14.dp))
                                            .clickable { openedFolderPath = path }
                                            .padding(12.dp)
                                    ) {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Icon(Icons.Default.Folder, contentDescription = null, tint = Accent)
                                            Spacer(Modifier.width(8.dp))
                                            Text(label, fontWeight = FontWeight.SemiBold, maxLines = 1)
                                        }
                                        Text("$count items", color = Color.Gray, style = MaterialTheme.typography.labelSmall)
                                    }
                                }
                            }
                        }
                        if (folderFiles.isNotEmpty()) {
                            Text("FILES", color = Color.Gray, style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(start = 8.dp, top = 8.dp, bottom = 6.dp))
                            LazyVerticalGrid(
                                columns = GridCells.Adaptive(minSize = 112.dp),
                                contentPadding = PaddingValues(bottom = 24.dp),
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                items(folderFiles, key = { it.uri.toString() }) { item ->
                                    MediaThumbnail(
                                        item = item,
                                        isPreviewing = previewItem?.uri == item.uri,
                                        previewPlayer = previewPlayer,
                                        onClick = { previewItem = null; openedMedia = item },

                                        isFavorite = item.uri.toString() in favorites,

                                        onToggleFavorite = {

                                            val key = item.uri.toString()

                                            val updated = favorites.toMutableSet().apply { if (!add(key)) remove(key) }

                                            favorites = updated

                                            context.getSharedPreferences("my_media_local", Context.MODE_PRIVATE).edit().putStringSet("favorites", updated).apply()

                                        },
                                        onLongPress = {
                                            if (previewEnabled && item.kind != MediaKind.PHOTO) previewItem = item
                                        }
                                    )
                                }
                            }
                        }
                    }
                } else if (selectedTab == "Albums") {
                    if (openedAlbum != null) {
                        val albumItems = filtered.filter { it.albumKey() == openedAlbum?.first }
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                            IconButton(onClick = { openedAlbum = null }) {
                                Icon(Icons.Default.ArrowBack, contentDescription = "Back to albums", tint = Paper)
                            }
                            Text(openedAlbum?.second.orEmpty(), color = Paper, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                            Spacer(Modifier.weight(1f))
                            Text("${albumItems.size} ITEMS", color = Color.Gray, style = MaterialTheme.typography.labelSmall)
                        }
                        if (albumItems.isEmpty()) {
                            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                Text("No matching files in this album.", color = Color.Gray)
                            }
                        } else {
                            LazyVerticalGrid(
                                columns = GridCells.Adaptive(minSize = 112.dp),
                                contentPadding = PaddingValues(bottom = 24.dp),
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                items(albumItems, key = { it.uri.toString() }) { item ->
                                    MediaThumbnail(
                                        item = item,
                                        isPreviewing = previewItem?.uri == item.uri,
                                        previewPlayer = previewPlayer,
                                        onClick = { previewItem = null; openedMedia = item },

                                        isFavorite = item.uri.toString() in favorites,

                                        onToggleFavorite = {

                                            val key = item.uri.toString()

                                            val updated = favorites.toMutableSet().apply { if (!add(key)) remove(key) }

                                            favorites = updated

                                            context.getSharedPreferences("my_media_local", Context.MODE_PRIVATE).edit().putStringSet("favorites", updated).apply()

                                        },
                                        onLongPress = {
                                            if (previewEnabled && item.kind != MediaKind.PHOTO) previewItem = item
                                        }
                                    )
                                }
                            }
                        }
                    } else {
                        val albums = filtered.groupBy { it.albumKey() }
                            .map { (key, items) -> Triple(key, items.first().albumDisplayName(), items) }
                            .sortedBy { it.second.lowercase() }
                        LazyVerticalGrid(
                            columns = GridCells.Fixed(2),
                            contentPadding = PaddingValues(bottom = 24.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            items(albums, key = { it.first }) { (key, name, albumMedia) ->
                                Column(
                                    Modifier.fillMaxWidth()
                                        .background(Panel, RoundedCornerShape(14.dp))
                                        .clickable { openedAlbum = key to name }
                                        .padding(12.dp)
                                ) {
                                    Text(name, fontWeight = FontWeight.SemiBold)
                                    Text("${albumMedia.size} items", color = Color.Gray, style = MaterialTheme.typography.labelSmall)
                                }
                            }
                        }
                    }
                } else if (filtered.isEmpty()) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        if (isLoadingMedia && media.isEmpty()) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                CircularProgressIndicator(color = Accent)
                                Text("Loading your media library…", color = Color.Gray)
                            }
                        } else {
                            Text(if (media.isEmpty()) "No media found on this device." else "No matching files.", color = Color.Gray)
                        }
                    }
                } else {
                    LazyVerticalGrid(
                        columns = GridCells.Adaptive(minSize = 112.dp),
                        contentPadding = PaddingValues(bottom = 24.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        items(filtered, key = { it.uri.toString() }) { item ->
                            MediaThumbnail(
                                item = item,
                                isPreviewing = previewItem?.uri == item.uri,
                                previewPlayer = previewPlayer,
                                onClick = { previewItem = null; openedMedia = item },

                                isFavorite = item.uri.toString() in favorites,

                                onToggleFavorite = {

                                    val key = item.uri.toString()

                                    val updated = favorites.toMutableSet().apply { if (!add(key)) remove(key) }

                                    favorites = updated

                                    context.getSharedPreferences("my_media_local", Context.MODE_PRIVATE).edit().putStringSet("favorites", updated).apply()

                                },
                                onLongPress = {
                                    if (previewEnabled && item.kind != MediaKind.PHOTO) previewItem = item
                                }
                            )
                        }
                    }
                }
            }
            openedMedia?.let { item ->
                MediaViewerDialog(
                    item = item,
                    onDismiss = { openedMedia = null },
                    onDelete = { showDeleteConfirmation = true },
                    onRename = { renameText = item.name; showRenameDialog = true },
                    onCopy = { fileOperationMode = "Copy" },
                    onMove = { fileOperationMode = "Move" },
                    hasDestinationFolder = destinationTreeUri != null,
                    onShare = {
                        val shareIntent = Intent(Intent.ACTION_SEND).apply {
                            type = item.mimeType.ifBlank { "*/*" }
                            putExtra(Intent.EXTRA_STREAM, item.uri)
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }
                        context.startActivity(Intent.createChooser(shareIntent, "Share media"))
                    },
                    isFavorite = item.uri.toString() in favorites,
                    onToggleFavorite = {
                        val key = item.uri.toString()
                        val updated = favorites.toMutableSet().apply {
                            if (!add(key)) remove(key)
                        }
                        favorites = updated
                        context.getSharedPreferences("my_media_local", Context.MODE_PRIVATE)
                            .edit().putStringSet("favorites", updated).apply()
                    },
                    onOpenExternal = {
                        val viewIntent = Intent(Intent.ACTION_VIEW).apply {
                            setDataAndType(item.uri, item.mimeType.ifBlank { "*/*" })
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }
                        context.startActivity(viewIntent)
                    }
                )
            }
            if (showRenameDialog && openedMedia != null) {
                AlertDialog(
                    onDismissRequest = { showRenameDialog = false },
                    title = { Text("Rename file") },
                    text = {
                        OutlinedTextField(
                            value = renameText,
                            onValueChange = { renameText = it },
                            singleLine = true,
                            label = { Text("File name") }
                        )
                    },
                    confirmButton = {
                        TextButton(onClick = {
                            val item = openedMedia
                            showRenameDialog = false
                            if (item != null) requestRename(item, renameText.trim())
                        }) { Text("Rename") }
                    },
                    dismissButton = { TextButton(onClick = { showRenameDialog = false }) { Text("Cancel") } },
                    containerColor = Panel,
                    titleContentColor = Paper,
                    textContentColor = Paper
                )
            }
            if (fileOperationMode != null && openedMedia != null) {
                AlertDialog(
                    onDismissRequest = { if (!fileOperationBusy) fileOperationMode = null },
                    title = { Text("${fileOperationMode} this file?") },
                    text = {
                        Text(if (fileOperationMode == "Move") "My Media will copy this file to the selected folder first, then ask Android to delete the original. If deletion is denied, both copies will remain." else "My Media will create a copy in the selected folder. Existing files will never be overwritten.")
                    },
                    confirmButton = {
                        TextButton(enabled = !fileOperationBusy, onClick = {
                            val item = openedMedia
                            val tree = destinationTreeUri?.let(Uri::parse)
                            val mode = fileOperationMode
                            if (item != null && tree != null && mode != null) {
                                fileOperationBusy = true
                                scope.launch {
                                    val copied = withContext(Dispatchers.IO) {
                                        runCatching {
                                            SafMediaOperations.copyToTree(context, item.uri, item.name, item.mimeType, tree)
                                        }
                                    }
                                    fileOperationBusy = false
                                    fileOperationMode = null
                                    copied.onSuccess {
                                        Toast.makeText(context, "Copied to selected folder.", Toast.LENGTH_SHORT).show()
                                        if (mode == "Move") {
                                            pendingMoveDelete = true
                                            requestDelete(item)
                                        }
                                    }.onFailure { error ->
                                        Toast.makeText(context, error.localizedMessage ?: "File operation failed.", Toast.LENGTH_LONG).show()
                                    }
                                }
                            }
                        }) { Text(if (fileOperationBusy) "Working…" else fileOperationMode ?: "Continue") }
                    },
                    dismissButton = {
                        TextButton(enabled = !fileOperationBusy, onClick = { fileOperationMode = null }) { Text("Cancel") }
                    },
                    containerColor = Panel,
                    titleContentColor = Paper,
                    textContentColor = Paper
                )
            }
            if (showDeleteConfirmation && openedMedia != null) {
                AlertDialog(
                    onDismissRequest = { showDeleteConfirmation = false },
                    title = { Text("Delete this file?") },
                    text = { Text("\"" + openedMedia?.name + "\" will be deleted from this device. Android may ask you to approve the deletion.") },
                    confirmButton = {
                        TextButton(onClick = {
                            showDeleteConfirmation = false
                            openedMedia?.let(::requestDelete)
                        }) { Text("Delete", color = Color(0xFFFF7777)) }
                    },
                    dismissButton = {
                        TextButton(onClick = { showDeleteConfirmation = false }) { Text("Cancel") }
                    },
                    containerColor = Panel,
                    titleContentColor = Paper,
                    textContentColor = Paper
                )
            }
            if (showAbout) {
                AlertDialog(
                    onDismissRequest = { showAbout = false },
                    title = { Text("About My Media") },
                    text = {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("Developer", color = Color.LightGray, style = MaterialTheme.typography.labelMedium)
                            Text("Ragnarok", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                            Text("Private media gallery. Your library and visual search are designed to stay on this device.")
                            Text("Version ${BuildConfig.VERSION_NAME}", color = Color.Gray, style = MaterialTheme.typography.labelSmall)
                        }
                    },
                    confirmButton = {
                        TextButton(onClick = { showAbout = false }) { Text("Close") }
                    },
                    containerColor = Panel,
                    titleContentColor = Paper,
                    textContentColor = Paper
                )
            }
        }
        }
    }
}

@Composable
private fun SettingsPage(
    previewEnabled: Boolean,
    onPreviewEnabledChange: (Boolean) -> Unit,
    onOpenHelp: () -> Unit,
    destinationFolderName: String?,
    onChooseDestination: () -> Unit,
    onClearDestination: () -> Unit,
    localIndexStats: MediaIndexStats,
    onIndexNow: () -> Unit,
    onRetryFailed: () -> Unit,
    onRefreshStats: () -> Unit,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val workInfos by WorkManager.getInstance(context)
        .getWorkInfosForUniqueWorkFlow(MediaEmbeddingWorker.UNIQUE_WORK_NAME)
        .collectAsState(initial = emptyList())
    val isIndexing = workInfos.any {
        it.state == WorkInfo.State.ENQUEUED ||
            it.state == WorkInfo.State.RUNNING ||
            it.state == WorkInfo.State.BLOCKED
    }
    val runningWork = workInfos.firstOrNull { it.state == WorkInfo.State.RUNNING }
    val batchCompleted = runningWork?.progress?.getInt("processed", 0) ?: 0
    val batchSize = runningWork?.progress?.getInt("batch_size", 0) ?: 0
    var wasIndexing by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { onRefreshStats() }
    LaunchedEffect(isIndexing) {
        if (wasIndexing && !isIndexing) onRefreshStats()
        wasIndexing = isIndexing
    }
    Column(
        Modifier.fillMaxSize().background(Ink).windowInsetsPadding(WindowInsets.safeDrawing).padding(horizontal = 20.dp)
    ) {
        Spacer(Modifier.height(12.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.Default.ArrowBack, contentDescription = "Back", tint = Paper) }
            Text("Settings", color = Paper, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.height(20.dp))
        Text("PLAYBACK", color = Accent, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(8.dp))
        Row(
            Modifier.fillMaxWidth().background(Panel, RoundedCornerShape(14.dp)).padding(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text("Press-and-preview", color = Paper, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(4.dp))
                Text(
                    "Touch and hold a GIF or video in the grid to start a preview. Playback continues when you release. Starting another preview stops the previous one.",
                    color = Color.LightGray,
                    style = MaterialTheme.typography.bodySmall
                )
            }
            Switch(checked = previewEnabled, onCheckedChange = onPreviewEnabledChange)
        }
        Spacer(Modifier.height(20.dp))
        Text("LOCAL INDEX", color = Accent, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(8.dp))
        Column(Modifier.fillMaxWidth().background(Panel, RoundedCornerShape(14.dp)).padding(16.dp)) {
            Text("${localIndexStats.mediaCount} media records", color = Paper, fontWeight = FontWeight.SemiBold)
            Text("${localIndexStats.indexedEmbeddingCount} visual embeddings ready", color = Color.LightGray, style = MaterialTheme.typography.bodySmall)
            Text("${localIndexStats.awaitingEmbeddingCount} awaiting visual embeddings", color = Color.LightGray, style = MaterialTheme.typography.bodySmall)
            Text("${localIndexStats.failedEmbeddingCount} items skipped by the embedding engine", color = Color.LightGray, style = MaterialTheme.typography.bodySmall)
            Text(if (localIndexStats.lastScanAt > 0L) "Last scan: " + SimpleDateFormat("MMM d, yyyy h:mm a", Locale.getDefault()).format(Date(localIndexStats.lastScanAt)) else "No completed local scan yet.", color = Color.LightGray, style = MaterialTheme.typography.bodySmall)
            Text(if (isIndexing) "Visual indexing is queued or running." else "Visual indexing is idle.", color = if (isIndexing) Accent else Color.LightGray, style = MaterialTheme.typography.bodySmall)
            if (isIndexing) {
                if (batchSize > 0) {
                    LinearProgressIndicator(
                        progress = (batchCompleted.toFloat() / batchSize).coerceIn(0f, 1f),
                        modifier = Modifier.fillMaxWidth(),
                        color = Accent
                    )
                    Text("Current batch: $batchCompleted of $batchSize", color = Color.LightGray, style = MaterialTheme.typography.bodySmall)
                } else {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = Accent)
                }
            }
            Text("Metadata and normalized visual embeddings are stored locally. Use Visual mode in the gallery search bar to search indexed photos and sampled video/GIF frames. The bundled image and text models run on this device; media and search queries are not uploaded.", color = Color.LightGray, style = MaterialTheme.typography.bodySmall)
            TextButton(onClick = onIndexNow) { Text("Index now", color = Accent) }
            if (localIndexStats.failedEmbeddingCount > 0) {
                TextButton(onClick = onRetryFailed) { Text("Retry skipped items", color = Accent) }
            }
        }
        Spacer(Modifier.height(20.dp))
        Text("FILE OPERATIONS", color = Accent, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(8.dp))
        Column(Modifier.fillMaxWidth().background(Panel, RoundedCornerShape(14.dp)).padding(16.dp)) {
            Text("Destination folder", color = Paper, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(4.dp))
            Text(destinationFolderName ?: "No destination selected", color = Color.LightGray, style = MaterialTheme.typography.bodySmall)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = onChooseDestination) { Text(if (destinationFolderName == null) "Choose folder" else "Change folder", color = Accent) }
                if (destinationFolderName != null) TextButton(onClick = onClearDestination) { Text("Remove access", color = Color(0xFFFF9999)) }
            }
            Text("Copy creates a separate file. Move copies first and only deletes the original after Android approves it. Name collisions are rejected; files are never silently overwritten.", color = Color.LightGray, style = MaterialTheme.typography.bodySmall)
        }
        Spacer(Modifier.height(18.dp))
        TextButton(onClick = onOpenHelp) { Text("Help & how to use My Media", color = Accent) }
    }
}

@Composable
private fun HelpPage(onBack: () -> Unit) {
    Column(
        Modifier.fillMaxSize().background(Ink).windowInsetsPadding(WindowInsets.safeDrawing).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp)
    ) {
        Spacer(Modifier.height(12.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.Default.ArrowBack, contentDescription = "Back", tint = Paper) }
            Text("Help", color = Paper, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.height(12.dp))
        Text("YOUR LIBRARY", color = Accent, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
        Text("My Media reads photos, videos, and GIFs already stored on this device. It displays the original files; it does not import or duplicate them.", color = Paper)
        Spacer(Modifier.height(16.dp))
        Text("ACCESS AND PRIVACY", color = Accent, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
        Text("Allow photo and video access when Android asks. On newer Android versions you can grant access to selected media only; the gallery can show only items Android makes available. You can change these permissions later in Android Settings. The app is designed to work locally and does not need internet access.", color = Paper)
        Spacer(Modifier.height(16.dp))
        Text("PICTURES, ALBUMS, AND FOLDERS", color = Accent, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
        Text("Pictures shows the media list. Albums groups items using Android's folder/album metadata. Folders lets you move through folders that contain indexed media. This is not an unrestricted file manager and empty folders are not currently listed.", color = Paper)
        Spacer(Modifier.height(16.dp))
        Text("SEARCH AND FILTERS", color = Accent, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
        Text("Filename mode searches names. Visual mode compares your description against locally indexed photos, three sampled video frames (near the beginning, middle, and end), and up to three GIF frames (the initial frame and bounded samples near 100 ms and 250 ms). GIF sampling does not cover the entire animation, so content appearing later may still be missed. If animated decoding is unavailable, the first decodable frame is used. Results are ranked by similarity and may miss small objects or complex relationships. The first visual search may take longer while the bundled model is loaded. Tap Index now in Settings to perform a full library reconciliation and queue missing visual embeddings. Routine app-open refreshes and the 12-hour background check use MediaStore generation checkpoints on Android 11+ when the device has one external media volume. A full background reconciliation runs weekly to remove records for deleted files. Android 10 and devices with multiple external volumes use the safe full-scan fallback. Embedding work runs in small batches when battery is not low. Files the decoder cannot process are skipped; Settings lets you retry them. When Android grants access to selected media only, the catalog does not delete unseen records.", color = Paper)
        Spacer(Modifier.height(16.dp))
        Text("VIEW, SHARE, AND FAVORITES", color = Accent, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
        Text("Tap an item to open it. Tap the star at the top-right of any thumbnail to add or remove it from Favorites; a filled gold star means it is saved. The same star control is available in the full-screen viewer. Favorites are stored on this device and can be shown with the Favorites filter. Photos display in the viewer; videos and GIFs play in the app. Use Share to send the original file through Android's Sharesheet. Available destinations depend on apps installed on your device.", color = Paper)
        Spacer(Modifier.height(16.dp))
        Text("PRESS-AND-PREVIEW", color = Accent, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
        Text("When enabled in Settings, touch and hold a video or GIF in the grid to preview it. Video preview repeats. Starting another preview stops the previous one. Turn the setting off to disable this gesture.", color = Paper)
        Spacer(Modifier.height(16.dp))
        Text("FILE MANAGEMENT", color = Accent, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
        Text("Delete is available from the item viewer and always requires an in-app confirmation. Rename checks for a same-name file in the same media folder and asks Android for write approval when required. Choose a destination folder in Settings to enable Copy and Move. Copy refuses same-name destination entries (including case-only differences), streams the original, reopens the destination, and verifies the byte count and SHA-256 before reporting success. If copying or verification fails, My Media asks the destination provider to remove the incomplete file; some providers may refuse cleanup, and the error will say so. Move is copy-first: Android is asked to delete the original only after the copy passes verification. If deletion is denied or fails, the original is kept and the verified copy remains.", color = Paper)
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun MediaViewerDialog(
    item: MediaItem,
    onDismiss: () -> Unit,
    onShare: () -> Unit,
    onDelete: () -> Unit,
    onRename: () -> Unit,
    onCopy: () -> Unit,
    onMove: () -> Unit,
    hasDestinationFolder: Boolean,
    isFavorite: Boolean,
    onToggleFavorite: () -> Unit,
    onOpenExternal: () -> Unit
) {
    androidx.compose.ui.window.Dialog(
        onDismissRequest = onDismiss,
        properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Column(
            Modifier.fillMaxSize().background(Ink).windowInsetsPadding(WindowInsets.safeDrawing).padding(12.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Default.Close, contentDescription = "Close", tint = Paper)
                }
                Column(Modifier.weight(1f)) {
                    Text(item.name, color = Paper, maxLines = 1)
                    Text(item.mimeType, color = Color.Gray, style = MaterialTheme.typography.labelSmall)
                }
                TextButton(onClick = onToggleFavorite) {
                    Text(if (isFavorite) "★ Saved" else "☆ Save", color = Accent)
                }
                IconButton(onClick = onShare) {
                    Icon(Icons.Default.Share, contentDescription = "Share", tint = Accent)
                }
                TextButton(onClick = onRename) { Text("Rename", color = Accent) }
                TextButton(onClick = onDelete) { Text("Delete", color = Color(0xFFFF7777)) }
            }
            if (hasDestinationFolder) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = onCopy) { Text("Copy to folder", color = Accent) }
                    TextButton(onClick = onMove) { Text("Move to folder", color = Accent) }
                }
            }
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                when (item.kind) {
                    MediaKind.PHOTO -> AndroidView(
                        factory = { context ->
                            ImageView(context).apply {
                                scaleType = ImageView.ScaleType.FIT_CENTER
                                setImageURI(item.uri)
                            }
                        },
                        update = { view ->
                            if (view.tag != item.uri) {
                                view.tag = item.uri
                                view.setImageURI(item.uri)
                            }
                        },
                        modifier = Modifier.fillMaxSize()
                    )
                    MediaKind.VIDEO -> InAppVideoPlayer(item = item)
                    MediaKind.GIF -> InAppGifPlayer(item = item)
                }
            }
        }
    }
}

@Composable
private fun InAppVideoPlayer(item: MediaItem) {
    val context = LocalContext.current
    val player = remember(item.uri) {
        ExoPlayer.Builder(context).build().apply {
            setMediaItem(PlayerMediaItem.fromUri(item.uri))
            prepare()
            playWhenReady = true
        }
    }
    DisposableEffect(player) {
        onDispose {
            player.pause()
            player.release()
        }
    }
    val mediaPlayer = player
    AndroidView(
        factory = { viewContext ->
            PlayerView(viewContext).apply {
                useController = true
                this.player = mediaPlayer
            }
        },
        update = { view -> view.player = mediaPlayer },
        modifier = Modifier.fillMaxSize()
    )
}

@Composable
private fun InAppGifPlayer(item: MediaItem) {
    val context = LocalContext.current
    var drawable by remember(item.uri) { mutableStateOf<AnimatedImageDrawable?>(null) }
    AndroidView(
        factory = { viewContext ->
            ImageView(viewContext).apply {
                tag = item.uri
                scaleType = ImageView.ScaleType.FIT_CENTER
                val decoded = runCatching {
                    val source = ImageDecoder.createSource(viewContext.contentResolver, item.uri)
                    ImageDecoder.decodeDrawable(source) as? AnimatedImageDrawable
                }.getOrNull()
                drawable = decoded
                setImageDrawable(decoded)
                decoded?.start()
            }
        },
        update = { view ->
            if (view.tag != item.uri) {
                view.tag = item.uri
                drawable?.stop()
                val decoded = runCatching {
                    val source = ImageDecoder.createSource(context.contentResolver, item.uri)
                    ImageDecoder.decodeDrawable(source) as? AnimatedImageDrawable
                }.getOrNull()
                drawable = decoded
                view.setImageDrawable(decoded)
                decoded?.start()
            }
        },
        modifier = Modifier.fillMaxSize()
    )
    DisposableEffect(item.uri) {
        onDispose {
            drawable?.stop()
            drawable = null
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MediaThumbnail(
    item: MediaItem,
    isPreviewing: Boolean,
    previewPlayer: ExoPlayer,
    onClick: () -> Unit,
    onLongPress: () -> Unit,
    isFavorite: Boolean,
    onToggleFavorite: () -> Unit
) {
    val gifPreviewDrawable = remember { mutableStateOf<AnimatedImageDrawable?>(null) }
    DisposableEffect(item.uri, isPreviewing) {
        onDispose {
            gifPreviewDrawable.value?.stop()
            gifPreviewDrawable.value = null
        }
    }
    Box(
        Modifier.aspectRatio(1f)
            .background(Panel, RoundedCornerShape(4.dp))
            .combinedClickable(onClick = onClick, onLongClick = onLongPress),
        contentAlignment = Alignment.Center
    ) {
        if (isPreviewing && item.kind == MediaKind.VIDEO) {
            AndroidView(
                factory = { context ->
                    PlayerView(context).apply {
                        useController = false
                        player = previewPlayer
                    }
                },
                update = { it.player = previewPlayer },
                modifier = Modifier.fillMaxSize()
            )
        } else if (isPreviewing && item.kind == MediaKind.GIF) {
            AndroidView(
                factory = { context ->
                    ImageView(context).apply {
                        scaleType = ImageView.ScaleType.CENTER_CROP
                        runCatching {
                            val source = ImageDecoder.createSource(context.contentResolver, item.uri)
                            val drawable = ImageDecoder.decodeDrawable(source) as? AnimatedImageDrawable
                            gifPreviewDrawable.value = drawable
                            setImageDrawable(drawable)
                            drawable?.start()
                        }.onFailure { setImageURI(item.uri) }
                    }
                },
                modifier = Modifier.fillMaxSize()
            )
        } else {
            LocalMediaThumbnail(item = item)
        }
        Box(
            Modifier.align(Alignment.TopEnd).padding(4.dp)
                .background(Color.Black.copy(alpha = .68f), RoundedCornerShape(20.dp))
                .size(30.dp).clickable(onClick = onToggleFavorite),
            contentAlignment = Alignment.Center
        ) {
            Text(
                if (isFavorite) "★" else "☆",
                color = if (isFavorite) Color(0xFFFFD54F) else Color.White,
                style = MaterialTheme.typography.titleMedium
            )
        }
        if (item.kind != MediaKind.PHOTO && !isPreviewing) {
            Text(
                if (item.kind == MediaKind.VIDEO) "VIDEO" else "GIF",
                modifier = Modifier.align(Alignment.BottomEnd).padding(5.dp)
                    .background(Color.Black.copy(alpha = .72f), RoundedCornerShape(4.dp)).padding(horizontal = 6.dp, vertical = 3.dp),
                color = Color.White,
                style = MaterialTheme.typography.labelSmall
            )
        }
    }
}

@Composable
private fun LocalMediaThumbnail(item: MediaItem) {
    val context = LocalContext.current
    var bitmap by remember(item.uri) { mutableStateOf<android.graphics.Bitmap?>(null) }
    LaunchedEffect(item.uri) {
        bitmap = withContext(Dispatchers.IO) {
            runCatching {
                context.contentResolver.loadThumbnail(item.uri, Size(512, 512), null)
            }.getOrNull()
        }
    }
    if (bitmap != null) {
        Image(
            bitmap = bitmap!!.asImageBitmap(),
            contentDescription = item.name,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize()
        )
    } else {
        Box(Modifier.fillMaxSize().background(Panel))
    }
}

private fun hasMediaPermission(context: Context): Boolean {
    if (Build.VERSION.SDK_INT >= 33) {
        val images = ContextCompat.checkSelfPermission(context, Manifest.permission.READ_MEDIA_IMAGES) == PackageManager.PERMISSION_GRANTED
        val videos = ContextCompat.checkSelfPermission(context, Manifest.permission.READ_MEDIA_VIDEO) == PackageManager.PERMISSION_GRANTED
        val selected = Build.VERSION.SDK_INT >= 34 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED) == PackageManager.PERMISSION_GRANTED
        return images || videos || selected
    }
    return ContextCompat.checkSelfPermission(context, Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
}

private fun requiredPermissions(): Array<String> = when {
    Build.VERSION.SDK_INT >= 34 -> arrayOf(
        Manifest.permission.READ_MEDIA_IMAGES,
        Manifest.permission.READ_MEDIA_VIDEO,
        Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED
    )
    Build.VERSION.SDK_INT >= 33 -> arrayOf(
        Manifest.permission.READ_MEDIA_IMAGES,
        Manifest.permission.READ_MEDIA_VIDEO
    )
    else -> arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
}
