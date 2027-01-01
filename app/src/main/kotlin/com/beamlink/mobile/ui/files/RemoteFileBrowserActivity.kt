package com.beamlink.mobile.ui.files

import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.beamlink.mobile.BeamLinkApplication
import com.beamlink.mobile.R
import com.beamlink.mobile.ui.components.AppleChevron
import com.beamlink.mobile.ui.components.AppleListDivider
import com.beamlink.mobile.ui.theme.AppleTheme
import com.beamlink.mobile.ui.theme.BeamLinkTheme
import com.beamlink.protocol.model.RemoteFileEntry
import com.beamlink.realtime.engine.SyncEvent

class RemoteFileBrowserActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val graph = (application as BeamLinkApplication).appGraph

        setContent {
            BeamLinkTheme {
                RemoteFileBrowserScreen(
                    graph = graph,
                    onBack = { finish() }
                )
            }
        }
    }
}

@Composable
private fun RemoteFileBrowserScreen(
    graph: com.beamlink.mobile.AppGraph,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val c = AppleTheme.colors
    var currentPath by remember { mutableStateOf("") }
    var entries by remember { mutableStateOf<List<RemoteFileEntry>>(emptyList()) }
    var errorMsg by remember { mutableStateOf<String?>(null) }
    var isLoading by remember { mutableStateOf(true) }
    var searchQuery by remember { mutableStateOf("") }
    var isGridView by remember { mutableStateOf(false) }

    val filteredEntries = remember(entries, searchQuery) {
        val q = searchQuery.trim().lowercase()
        if (q.isEmpty()) entries
        else {
            val tokens = q.split(Regex("\\s+")).filter { it.isNotEmpty() }
            entries.filter { entry ->
                val lower = entry.name.lowercase()
                tokens.all { lower.contains(it) }
            }.sortedWith(
                compareByDescending<RemoteFileEntry> { it.name.lowercase().startsWith(q) }
                    .thenByDescending { it.isDir }
                    .thenBy { it.name.lowercase() }
            )
        }
    }

    fun requestFolder(path: String) {
        isLoading = true
        errorMsg = null
        currentPath = path
        searchQuery = ""
        graph.withMac(onOffline = {
            isLoading = false
            errorMsg = graph.macOfflineMessage
        }) {
            graph.engine.sendFileListRequest(path)
        }
    }

    fun navigateUpOneLevel() {
        if (currentPath.isEmpty()) {
            onBack()
        } else {
            requestFolder(parentMacPath(currentPath))
        }
    }

    BackHandler(enabled = currentPath.isNotEmpty()) {
        navigateUpOneLevel()
    }

    LaunchedEffect(Unit) {
        requestFolder("")
        graph.engine.events.collect { event ->
            if (event is SyncEvent.FileListReceived) {
                isLoading = false
                currentPath = event.payload.path.removePrefix("__REQUEST_PERM__:")
                entries = event.payload.entries
                errorMsg = event.payload.error
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(c.background)
            .statusBarsPadding()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(c.card)
                    .clickable {
                        if (currentPath.isEmpty()) {
                            onBack()
                        } else {
                            requestFolder("")
                        }
                    },
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_sax_arrow_left_2),
                    contentDescription = "Back",
                    tint = c.label,
                    modifier = Modifier.size(18.dp)
                )
            }

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Mac Files",
                    color = c.label,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = if (currentPath.isEmpty()) "Home folders" else currentPath.substringAfterLast('/'),
                    color = c.secondaryLabel,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(c.card)
                    .clickable { isGridView = !isGridView },
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = if (isGridView) "≡" else "⊞",
                    color = c.label,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Medium
                )
            }

            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(c.card)
                    .clickable { requestFolder(currentPath) },
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_sax_refresh),
                    contentDescription = "Refresh",
                    tint = c.label,
                    modifier = Modifier.size(17.dp)
                )
            }
        }

        MacBreadcrumbBar(
            currentPath = currentPath,
            onSelectPath = { target ->
                if (target != currentPath) requestFolder(target)
            }
        )

        if (entries.isNotEmpty() || searchQuery.isNotEmpty()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 16.dp, end = 16.dp, bottom = 10.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(c.card)
                    .padding(horizontal = 12.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Box(modifier = Modifier.weight(1f)) {
                    if (searchQuery.isEmpty()) {
                        Text("Search this folder...", color = c.tertiaryLabel, fontSize = 14.sp)
                    }
                    BasicTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        singleLine = true,
                        cursorBrush = SolidColor(c.blue),
                        textStyle = TextStyle(color = c.label, fontSize = 14.sp),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                if (searchQuery.isNotEmpty()) {
                    Text(
                        text = "Clear",
                        color = c.blue,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.clickable { searchQuery = "" }
                    )
                }
            }
        }

        when {
            isLoading -> MacFilesLoadingSkeleton()
            isPermissionError(errorMsg) -> {
                val raw = errorMsg.orEmpty()
                val isPrompt = raw.startsWith("__PERMISSION_PROMPT__:")
                val folderName = when {
                    raw.startsWith("__PERMISSION_PROMPT__:") || raw.startsWith("__PERMISSION_DENIED__:") ->
                        raw.substringAfter(":", "folder").ifBlank { "folder" }
                    else -> currentPath.substringAfterLast('/').ifBlank { "folder" }
                }
                MacPermissionPromptCard(
                    folderName = folderName,
                    isDenied = !isPrompt,
                    onRetry = {
                        isLoading = true
                        errorMsg = null
                        graph.withMac(onOffline = {
                            isLoading = false
                            errorMsg = graph.macOfflineMessage
                        }) {
                            Toast.makeText(
                                context,
                                "Opening permission settings on your Mac...",
                                Toast.LENGTH_SHORT
                            ).show()
                            graph.engine.sendFileListRequest("__REQUEST_PERM__:$currentPath")
                        }
                    }
                )
            }
            errorMsg != null -> Box(
                Modifier.fillMaxSize().padding(24.dp),
                contentAlignment = Alignment.Center
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        text = errorMsg ?: "",
                        color = c.secondaryLabel,
                        fontSize = 14.sp
                    )
                    Box(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(c.blue)
                            .clickable { requestFolder(currentPath) }
                            .padding(horizontal = 20.dp, vertical = 10.dp)
                    ) {
                        Text(
                            text = "Retry",
                            color = Color.White,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }
            filteredEntries.isEmpty() -> Box(
                Modifier.fillMaxSize().padding(24.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = if (searchQuery.isEmpty()) "This folder is empty." else "No matches for “$searchQuery”.",
                    color = c.secondaryLabel,
                    fontSize = 14.sp
                )
            }
            isGridView -> LazyVerticalGrid(
                columns = GridCells.Adaptive(minSize = 104.dp),
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                gridItems(filteredEntries, key = { it.path }) { entry ->
                    Column(
                        modifier = Modifier
                            .clip(RoundedCornerShape(12.dp))
                            .background(c.card)
                            .clickable {
                                if (entry.isDir) {
                                    requestFolder(entry.path)
                                } else {
                                    graph.withMac {
                                        graph.engine.sendFileDownloadRequest(entry.path)
                                        Toast.makeText(
                                            context,
                                            "Downloading ${entry.name}...",
                                            Toast.LENGTH_SHORT
                                        ).show()
                                    }
                                }
                            }
                            .padding(12.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            painter = painterResource(
                                if (entry.isDir) R.drawable.ic_sax_folder_open else R.drawable.ic_sax_document_upload
                            ),
                            contentDescription = null,
                            tint = if (entry.isDir) c.blue else c.secondaryLabel,
                            modifier = Modifier.size(28.dp)
                        )
                        Text(
                            text = entry.name,
                            color = c.label,
                            fontSize = 12.sp,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            textAlign = TextAlign.Center
                        )
                        if (!entry.isDir) {
                            Text(
                                text = formatFileSize(entry.sizeBytes),
                                color = c.secondaryLabel,
                                fontSize = 10.sp
                            )
                        }
                    }
                }
            }
            else -> LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 16.dp)
            ) {
                items(filteredEntries, key = { it.path }) { entry ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(c.card)
                            .clickable {
                                if (entry.isDir) {
                                    requestFolder(entry.path)
                                } else {
                                    graph.withMac {
                                        graph.engine.sendFileDownloadRequest(entry.path)
                                        Toast.makeText(
                                            context,
                                            "Downloading ${entry.name}...",
                                            Toast.LENGTH_SHORT
                                        ).show()
                                    }
                                }
                            }
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Icon(
                            painter = painterResource(
                                if (entry.isDir) R.drawable.ic_sax_folder_open else R.drawable.ic_sax_document_upload
                            ),
                            contentDescription = null,
                            tint = if (entry.isDir) c.blue else c.secondaryLabel,
                            modifier = Modifier.size(20.dp)
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = entry.name,
                                color = c.label,
                                fontSize = 15.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            if (!entry.isDir) {
                                Text(
                                    text = formatFileSize(entry.sizeBytes),
                                    color = c.secondaryLabel,
                                    fontSize = 12.sp
                                )
                            }
                        }
                        if (entry.isDir) {
                            AppleChevron()
                        } else {
                            Text(
                                text = "Get",
                                color = c.blue,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                    AppleListDivider(startIndent = 46.dp)
                }
                item { Spacer(Modifier.height(24.dp)) }
            }
        }
    }
}

private data class MacBreadcrumb(val label: String, val path: String)

private fun parentMacPath(path: String): String {
    val parent = path.substringBeforeLast('/', "")
    return if (parent.count { it == '/' } <= 2) "" else parent
}

private fun buildMacBreadcrumbs(currentPath: String): List<MacBreadcrumb> {
    val crumbs = mutableListOf(MacBreadcrumb("Home", ""))
    val cleanPath = currentPath.removePrefix("__REQUEST_PERM__:")
    if (cleanPath.isBlank()) return crumbs
    val trimmed = cleanPath.trimEnd('/')
    val parts = trimmed.split('/').filter { it.isNotEmpty() }
    // Paths on macOS look like /Users/<username>/Downloads/Sub/...
    val homePrefixCount = if (parts.size >= 2 && parts[0] == "Users") 2 else 0
    var acc = if (homePrefixCount > 0) "/" + parts.take(homePrefixCount).joinToString("/") else ""
    for (i in homePrefixCount until parts.size) {
        acc += "/${parts[i]}"
        crumbs.add(MacBreadcrumb(parts[i], acc))
    }
    return crumbs
}

@Composable
private fun MacBreadcrumbBar(
    currentPath: String,
    onSelectPath: (String) -> Unit
) {
    val c = AppleTheme.colors
    val crumbs = remember(currentPath) { buildMacBreadcrumbs(currentPath) }
    val scrollState = rememberScrollState()
    LaunchedEffect(currentPath) {
        scrollState.animateScrollTo(scrollState.maxValue)
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(scrollState)
            .padding(start = 16.dp, end = 16.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        crumbs.forEachIndexed { index, crumb ->
            val isLast = index == crumbs.lastIndex
            if (index > 0) {
                Text(
                    text = "›",
                    color = c.tertiaryLabel,
                    fontSize = 14.sp,
                    modifier = Modifier.padding(horizontal = 2.dp)
                )
            }
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .background(if (isLast) c.blue.copy(alpha = 0.14f) else c.card)
                    .clickable(enabled = !isLast) { onSelectPath(crumb.path) }
                    .padding(horizontal = 10.dp, vertical = 5.dp)
            ) {
                Text(
                    text = crumb.label,
                    color = if (isLast) c.blue else c.secondaryLabel,
                    fontSize = 12.sp,
                    fontWeight = if (isLast) FontWeight.SemiBold else FontWeight.Medium,
                    maxLines = 1
                )
            }
        }
    }
}

@Composable
private fun MacFilesLoadingSkeleton() {
    val c = AppleTheme.colors
    val infinite = rememberInfiniteTransition(label = "skeletonPulse")
    val pulse by infinite.animateFloat(
        initialValue = 0.35f,
        targetValue = 0.72f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 850),
            repeatMode = RepeatMode.Reverse
        ),
        label = "skeletonAlpha"
    )
    val widths = listOf(0.58f, 0.42f, 0.66f, 0.50f, 0.72f, 0.38f, 0.60f, 0.46f)
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp)
    ) {
        widths.forEachIndexed { index, widthFraction ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(c.card)
                    .padding(horizontal = 14.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(22.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(c.separator.copy(alpha = pulse))
                )
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(widthFraction)
                            .height(13.dp)
                            .clip(RoundedCornerShape(4.dp))
                            .background(c.separator.copy(alpha = pulse))
                    )
                    if (index % 2 == 1) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(0.22f)
                                .height(10.dp)
                                .clip(RoundedCornerShape(4.dp))
                                .background(c.separator.copy(alpha = pulse * 0.75f))
                        )
                    }
                }
                Box(
                    modifier = Modifier
                        .width(24.dp)
                        .height(10.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(c.separator.copy(alpha = pulse * 0.7f))
                )
            }
            AppleListDivider(startIndent = 48.dp)
        }
    }
}

@Composable
private fun MacPermissionPromptCard(
    folderName: String,
    isDenied: Boolean,
    onRetry: () -> Unit
) {
    val c = AppleTheme.colors
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 24.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(28.dp))
                .background(Color(0xFF1A1A1C))
                .border(0.75.dp, Color.White.copy(alpha = 0.08f), RoundedCornerShape(28.dp))
                .padding(horizontal = 22.dp, vertical = 22.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Box(modifier = Modifier.size(64.dp)) {
                    Icon(
                        painter = painterResource(R.drawable.ic_sax_folder_open),
                        contentDescription = null,
                        tint = Color(0xFF5FC3F7),
                        modifier = Modifier
                            .size(54.dp)
                            .align(Alignment.CenterStart)
                    )
                    Box(
                        modifier = Modifier
                            .size(24.dp)
                            .offset(x = 34.dp, y = 32.dp)
                            .clip(RoundedCornerShape(7.dp))
                            .background(Color(0xFF0A84FF)),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "!",
                            color = Color.White,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
                Box(
                    modifier = Modifier
                        .size(28.dp)
                        .clip(CircleShape)
                        .background(Color(0xFF2C2C2E)),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "?",
                        color = Color.White.copy(alpha = 0.85f),
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Medium
                    )
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = "“BeamLink” would like to access files in your $folderName folder.",
                    color = Color.White,
                    fontSize = 16.sp,
                    lineHeight = 22.sp,
                    fontWeight = FontWeight.Bold
                )
                    Text(
                        text = if (isDenied) {
                            "Access was denied on your Mac. Open System Settings › Privacy & Security › Files and Folders, turn on $folderName for BeamLink, then tap Request Permission."
                        } else {
                            "Look at your Mac screen and click Allow in the popup to view this folder."
                        },
                        color = Color(0xFFAEAEB2),
                        fontSize = 13.sp,
                        lineHeight = 18.sp
                    )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(40.dp)
                        .clip(CircleShape)
                        .background(Color(0xFF2C2C2E)),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "Don’t Allow",
                        color = Color.White.copy(alpha = 0.55f),
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium
                    )
                }
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(40.dp)
                        .clip(CircleShape)
                        .background(if (isDenied) c.blue else Color(0xFF3A3A3C))
                        .clickable { onRetry() },
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = if (isDenied) "Request Permission" else "Allow on Mac",
                        color = Color.White,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1
                    )
                }
            }
        }
    }
}

private fun isPermissionError(errorMsg: String?): Boolean {
    if (errorMsg.isNullOrBlank()) return false
    val lower = errorMsg.lowercase()
    return errorMsg.startsWith("__PERMISSION_PROMPT__:") ||
        errorMsg.startsWith("__PERMISSION_DENIED__:") ||
        lower.contains("don't have permission") ||
        lower.contains("don’t have permission") ||
        lower.contains("no permission") ||
        lower.contains("permission denied") ||
        lower.contains("operation not permitted") ||
        lower.contains("access denied")
}

private fun formatFileSize(bytes: Long): String = when {
    bytes >= 1_048_576L -> String.format(java.util.Locale.US, "%.1f MB", bytes / 1_048_576.0)
    bytes >= 1024L -> String.format(java.util.Locale.US, "%.1f KB", bytes / 1024.0)
    else -> "$bytes B"
}
