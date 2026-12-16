package com.die2ff.usbtpms.ui

import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.die2ff.usbtpms.BuildConfig
import com.die2ff.usbtpms.R
import com.die2ff.usbtpms.log.LogEntry
import com.die2ff.usbtpms.log.TpmsLog
import java.net.URLEncoder

private val Surface0 = Color(0xFF0B0D14)
private val Surface1 = Color(0xFF161A24)
private val Surface2 = Color(0xFF1E2330)
private val Surface3 = Color(0xFF252A3A)
private val Accent = Color(0xFF4A90FF)

private val ISSUE_URL = "https://github.com/diegofer2gh/USB-TPMS/issues/new"

/**
 * On-screen diagnostic log with share and "open GitHub issue" actions.
 *
 * The log is what makes a fleeting alarm debuggable: every received frame, every alarm
 * transition (with pressure/temperature/status at that moment), pairing/ID operations,
 * sensor scans and USB events end up here.
 */
@Composable
fun LogUI(onBack: () -> Unit) {
    val context = LocalContext.current
    val entries by TpmsLog.entries.collectAsState()
    var showOnlyWarnings by remember { mutableStateOf(false) }
    var autoScroll by remember { mutableStateOf(true) }
    val listState = rememberLazyListState()

    val visible = remember(entries, showOnlyWarnings) {
        if (showOnlyWarnings) entries.filter { it.level != 'D' && it.level != 'I' }
        else entries
    }

    LaunchedEffect(visible.size, autoScroll) {
        if (autoScroll && visible.isNotEmpty()) {
            listState.scrollToItem(visible.size - 1)
        }
    }

    val shareLog: () -> Unit = {
        try {
            val file = TpmsLog.exportForSharing(context)
            val intent = TpmsLog.shareIntent(context, file)
            ContextCompat.startActivity(context, Intent.createChooser(intent, context.getString(R.string.log_share_chooser)), null)
        } catch (e: Exception) {
            Toast.makeText(context, e.message ?: "share failed", Toast.LENGTH_LONG).show()
        }
    }

    val openIssue: () -> Unit = {
        try {
            val report = TpmsLog.buildReport()
            // The GitHub "new issue" form cannot receive file attachments by URL, so a
            // compact excerpt goes into the body and the full log is offered for sharing.
            val excerpt = report.lineSequence().toList().takeLast(120).joinToString("\n").take(3500)
            val title = context.getString(R.string.log_issue_title, BuildConfig.VERSION_NAME)
            val body = context.getString(R.string.log_issue_body, excerpt)
            val url = "$ISSUE_URL?title=${URLEncoder.encode(title, "UTF-8")}" +
                      "&labels=${URLEncoder.encode("bug", "UTF-8")}" +
                      "&body=${URLEncoder.encode(body, "UTF-8")}"
            ContextCompat.startActivity(context, Intent(Intent.ACTION_VIEW, Uri.parse(url)), null)
        } catch (e: Exception) {
            Toast.makeText(context, e.message ?: "could not open browser", Toast.LENGTH_LONG).show()
        }
    }

    Box(
        modifier = Modifier.fillMaxSize().background(Surface0)
            .windowInsetsPadding(WindowInsets.safeDrawing).padding(12.dp)
    ) {
        Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.log_title), color = Color.White, fontSize = 24.sp,
                    fontWeight = FontWeight.ExtraBold, modifier = Modifier.weight(1f))
                Text(stringResource(R.string.log_lines, visible.size), color = Color(0xFF8899AA), fontSize = 14.sp)
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                Button(
                    onClick = shareLog,
                    colors = ButtonDefaults.buttonColors(containerColor = Accent.copy(alpha = 0.25f)),
                    shape = RoundedCornerShape(10.dp),
                    contentPadding = PaddingValues(horizontal = 10.dp),
                    modifier = Modifier.weight(1f).height(50.dp)
                ) { Text(stringResource(R.string.log_share), color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold) }
                Button(
                    onClick = openIssue,
                    colors = ButtonDefaults.buttonColors(containerColor = Surface3),
                    shape = RoundedCornerShape(10.dp),
                    contentPadding = PaddingValues(horizontal = 10.dp),
                    modifier = Modifier.weight(1f).height(50.dp)
                ) { Text(stringResource(R.string.log_issue), color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold) }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()) {
                FilterChip(
                    selected = showOnlyWarnings,
                    onClick = { showOnlyWarnings = !showOnlyWarnings },
                    label = { Text(stringResource(R.string.log_only_alarms), fontSize = 14.sp) },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = Accent.copy(alpha = 0.3f),
                        containerColor = Surface2
                    )
                )
                FilterChip(
                    selected = autoScroll,
                    onClick = { autoScroll = !autoScroll },
                    label = { Text(stringResource(R.string.log_autoscroll), fontSize = 14.sp) },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = Accent.copy(alpha = 0.3f),
                        containerColor = Surface2
                    )
                )
                Spacer(Modifier.weight(1f))
                TextButton(onClick = { TpmsLog.clear() }) {
                    Text(stringResource(R.string.log_clear), color = Color(0xFFFF8A80), fontSize = 14.sp)
                }
            }

            LazyColumn(
                state = listState,
                modifier = Modifier.weight(1f).fillMaxWidth()
                    .background(Surface1, RoundedCornerShape(10.dp)).padding(8.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                itemsIndexed(visible) { _, entry -> LogLine(entry) }
            }

            Button(
                onClick = onBack,
                colors = ButtonDefaults.buttonColors(containerColor = Surface2),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth().height(52.dp)
            ) { Text(stringResource(R.string.return_to_dashboard), color = Color.White, fontSize = 17.sp) }
        }
    }
}

@Composable
private fun LogLine(entry: LogEntry) {
    val color = when (entry.level) {
        'E' -> Color(0xFFFF6B6B)
        'W' -> Color(0xFFFFC048)
        'I' -> Color(0xFFB8C6D9)
        else -> Color(0xFF7A8899)
    }
    Text(
        text = entry.format(),
        color = color,
        fontSize = 11.sp,
        fontFamily = FontFamily.Monospace,
        lineHeight = 14.sp
    )
}
