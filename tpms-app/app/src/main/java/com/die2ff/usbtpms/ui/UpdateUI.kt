package com.die2ff.usbtpms.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.die2ff.usbtpms.R
import com.die2ff.usbtpms.TpmsManager
import com.die2ff.usbtpms.update.ReleaseParser
import com.die2ff.usbtpms.update.UpdateInfo
import com.die2ff.usbtpms.update.UpdateManager
import com.die2ff.usbtpms.update.UpdateState

private val Surface1    = Color(0xFF161A24)
private val Surface2    = Color(0xFF1E2330)
private val Surface3    = Color(0xFF252A3A)
private val Accent      = Color(0xFF4A90FF)
private val AccentGreen = Color(0xFF00E676)
private val Muted       = Color(0xFF9999AA)
private val ErrorRed    = Color(0xFFFF5555)

@Composable
private fun sizeText(info: UpdateInfo): String =
    if (info.apkSize > 0) stringResource(R.string.update_size, info.apkSize / 1_048_576f) else ""

/** Update prompt shown on top of every screen. Never covers an active tyre alarm. */
@Composable
fun UpdateDialogHost() {
    val context = LocalContext.current
    val visible by UpdateManager.dialogVisible.collectAsState()
    val state by UpdateManager.state.collectAsState()
    val activeAlarms by TpmsManager.activeAlarms.collectAsState()

    if (!visible) return
    val info = state.updateInfo ?: return
    val busy = state is UpdateState.Downloading || state is UpdateState.Installing
    // An update prompt must never hide a tyre warning; it re-appears once the alarm clears.
    if (activeAlarms.isNotEmpty() && !busy) return

    Dialog(
        onDismissRequest = { if (!busy) UpdateManager.dismissDialog() },
        properties = DialogProperties(usePlatformDefaultWidth = false, dismissOnClickOutside = !busy)
    ) {
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = Surface1,
            modifier = Modifier.fillMaxWidth(0.9f).widthIn(max = 600.dp)
        ) {
            Column(modifier = Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(R.string.update_available), color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.ExtraBold)
                Text(
                    stringResource(R.string.update_versions, UpdateManager.installedVersionName, info.versionName, sizeText(info)),
                    color = Accent, fontSize = 14.sp, fontWeight = FontWeight.Bold
                )
                val notes = remember(info.notes) { ReleaseParser.plainNotes(info.notes) }
                if (notes.isNotEmpty()) {
                    Box(
                        modifier = Modifier.fillMaxWidth().heightIn(max = 170.dp)
                            .background(Surface2, RoundedCornerShape(10.dp))
                            .verticalScroll(rememberScrollState()).padding(10.dp)
                    ) {
                        Text(notes, color = Color(0xFFCCCCDD), fontSize = 13.sp)
                    }
                }

                when (val s = state) {
                    is UpdateState.Downloading -> {
                        if (s.progress >= 0f) {
                            LinearProgressIndicator(progress = { s.progress }, color = AccentGreen,
                                trackColor = Color(0x33FFFFFF), modifier = Modifier.fillMaxWidth())
                            Text(stringResource(R.string.downloading_progress, (s.progress * 100).toInt()), color = Muted, fontSize = 13.sp)
                        } else {
                            LinearProgressIndicator(color = AccentGreen, trackColor = Color(0x33FFFFFF),
                                modifier = Modifier.fillMaxWidth())
                            Text(stringResource(R.string.downloading), color = Muted, fontSize = 13.sp)
                        }
                    }
                    is UpdateState.Installing -> {
                        LinearProgressIndicator(color = AccentGreen, trackColor = Color(0x33FFFFFF),
                            modifier = Modifier.fillMaxWidth())
                        Text(stringResource(R.string.install_confirm), color = Muted, fontSize = 13.sp)
                    }
                    is UpdateState.NeedsInstallPermission ->
                        Text(stringResource(R.string.needs_install_permission),
                            color = Color(0xFFFFD600), fontSize = 13.sp)
                    is UpdateState.Failed ->
                        Text(s.message, color = ErrorRed, fontSize = 13.sp)
                    else ->
                        Text(stringResource(R.string.update_pauses), color = Muted, fontSize = 13.sp)
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    when (state) {
                        is UpdateState.Downloading ->
                            DialogButton(stringResource(R.string.btn_cancel), primary = false) { UpdateManager.cancelDownload() }
                        is UpdateState.Installing ->
                            DialogButton(stringResource(R.string.btn_hide), primary = false) { UpdateManager.dismissDialog() }
                        is UpdateState.NeedsInstallPermission -> {
                            DialogButton(stringResource(R.string.btn_later), primary = false) { UpdateManager.dismissDialog() }
                            DialogButton(stringResource(R.string.btn_allow), primary = true) { UpdateManager.openInstallPermissionSettings(context) }
                        }
                        is UpdateState.Failed -> {
                            DialogButton(stringResource(R.string.btn_release_page), primary = false) { UpdateManager.openReleasePage(context) }
                            DialogButton(stringResource(R.string.btn_later), primary = false) { UpdateManager.dismissDialog() }
                            DialogButton(stringResource(R.string.btn_retry), primary = true) { UpdateManager.startUpdate(context) }
                        }
                        else -> {
                            DialogButton(stringResource(R.string.btn_skip_version), primary = false) { UpdateManager.skipVersion() }
                            DialogButton(stringResource(R.string.btn_later), primary = false) { UpdateManager.dismissDialog() }
                            DialogButton(stringResource(R.string.btn_update_now), primary = true) { UpdateManager.startUpdate(context) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DialogButton(text: String, primary: Boolean, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        colors = ButtonDefaults.buttonColors(containerColor = if (primary) Color(0xFF2E7D32) else Surface3),
        shape = RoundedCornerShape(10.dp),
        modifier = Modifier.height(44.dp)
    ) { Text(text, color = Color.White, fontSize = 14.sp, fontWeight = if (primary) FontWeight.Bold else FontWeight.Normal) }
}

/** "App Updates" card for the Settings screen. */
@Composable
fun UpdateSettingsCard() {
    val context = LocalContext.current
    val state by UpdateManager.state.collectAsState()
    val autoCheck by UpdateManager.autoCheck.collectAsState()

    val (statusText, statusColor) = when (val s = state) {
        is UpdateState.Idle -> stringResource(R.string.update_status_idle) to Muted
        is UpdateState.Checking -> stringResource(R.string.update_status_checking) to Muted
        is UpdateState.UpToDate -> stringResource(R.string.update_status_uptodate) to AccentGreen
        is UpdateState.Available -> stringResource(R.string.update_status_available, s.info.versionName) to Color(0xFFFFD600)
        is UpdateState.Downloading ->
            (if (s.progress >= 0f) stringResource(R.string.update_status_downloading_pct, s.info.versionName, (s.progress * 100).toInt())
             else stringResource(R.string.update_status_downloading, s.info.versionName)) to Accent
        is UpdateState.NeedsInstallPermission -> stringResource(R.string.update_status_needs_permission) to Color(0xFFFFD600)
        is UpdateState.Installing -> stringResource(R.string.update_status_installing, s.info.versionName) to Accent
        is UpdateState.Failed -> s.message to ErrorRed
    }

    Column(
        modifier = Modifier.fillMaxWidth().background(Surface1, RoundedCornerShape(12.dp)).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.weight(1f)) {
                Text(stringResource(R.string.installed_version), color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                Text(stringResource(R.string.version_with_build, UpdateManager.installedVersionName, UpdateManager.installedVersionCode),
                    color = Accent, fontSize = 12.sp, fontWeight = FontWeight.Bold)
            }
            Text(stringResource(R.string.auto_check), color = Muted, fontSize = 12.sp)
            Spacer(modifier = Modifier.width(6.dp))
            Switch(checked = autoCheck, onCheckedChange = { UpdateManager.setAutoCheck(it) },
                colors = SwitchDefaults.colors(checkedThumbColor = AccentGreen, checkedTrackColor = AccentGreen.copy(alpha = 0.4f)))
        }
        Text(statusText, color = statusColor, fontSize = 12.sp, maxLines = 3)
        val hasUpdate = state.updateInfo != null
        val busy = state is UpdateState.Checking
        Button(
            onClick = { if (hasUpdate) UpdateManager.showDialog() else UpdateManager.checkNow(context) },
            enabled = !busy,
            colors = ButtonDefaults.buttonColors(containerColor = if (hasUpdate) Color(0xFF2E7D32) else Surface3),
            shape = RoundedCornerShape(8.dp),
            modifier = Modifier.fillMaxWidth().height(36.dp),
            contentPadding = PaddingValues(0.dp)
        ) {
            Text(stringResource(if (hasUpdate) R.string.btn_show_update else R.string.btn_check_updates),
                color = Color.White, fontSize = 13.sp)
        }
    }
}
