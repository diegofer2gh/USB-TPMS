package com.die2ff.usbtpms.ui

import androidx.compose.animation.animateColor
import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.LaunchedEffect
import kotlinx.coroutines.delay
import androidx.compose.ui.unit.sp
import com.die2ff.usbtpms.R
import com.die2ff.usbtpms.TireData
import com.die2ff.usbtpms.TpmsManager
import com.die2ff.usbtpms.TpmsState
import com.die2ff.usbtpms.i18n.TireNames
import com.die2ff.usbtpms.i18n.tireLabel

// Dashboard palette, taken from the reference layout: flat near-black background,
// teal-tinted cards with a luminous blue border, no elevation or shadows.
private val DashBg      = Color(0xFF1C1D22)
private val CardFill    = Color(0xFF1A2833)
private val CardBorder  = Color(0xFF3E667F)
private val ChipBg      = Color(0xFF25262A)
private val Accent      = Color(0xFF27A5EF)  // wheels / highlights (reference blue)
private val AccentGreen = Color(0xFF00E676)

/**
 * Below this height the fixed car diagram + 2x2 grid + action bar no longer fit on the
 * small landscape screens used by Android head units, so the content is allowed to
 * scroll instead of being clipped at the bottom.
 */
private val CompactDashboardHeight = 560.dp

@Composable
fun TpmsDashboard(
    state: TpmsState,
    onPairingClick: () -> Unit,
    onSettingsClick: () -> Unit,
    onLogClick: () -> Unit = {}
) {
    val useBar          by TpmsManager.useBar.collectAsState()
    val lowPressurePsi  by TpmsManager.lowPressurePsi.collectAsState()
    val highPressurePsi by TpmsManager.highPressurePsi.collectAsState()
    val highTempC       by TpmsManager.highTempC.collectAsState()
    val isConnected     by TpmsManager.isConnected.collectAsState()
    val activeAlarms    by TpmsManager.activeAlarms.collectAsState()
    val spareEnabled    by TpmsManager.spareEnabled.collectAsState()
    val offlineMinutes  by TpmsManager.offlineAlarmMinutes.collectAsState()
    var snoozeTireName by remember { mutableStateOf<String?>(null) }

    var currentTime by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { delay(1000); currentTime = System.currentTimeMillis() } }

    // "Moving" only when at least two wheels were heard from recently. lastUpdatedMs is
    // re-broadcast by the receiver and is always ~now, so it cannot be used here.
    val checkActive: (TireData?) -> Boolean = { data ->
        data != null && (currentTime - data.lastHeardMs) < 120_000L
    }
    val isVehicleMoving = checkActive(state.frontLeft) || checkActive(state.frontRight) ||
                          checkActive(state.rearLeft) || checkActive(state.rearRight)

    Box(
        modifier = Modifier.fillMaxSize()
            .background(DashBg)
            .windowInsetsPadding(WindowInsets.safeDrawing)
            .padding(horizontal = 12.dp, vertical = 8.dp)
    ) {
        // Decide from the height we are actually given, not from the reported screen size:
        // head units and multi-window setups often lie about screenHeightDp.
        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val isCompact = maxHeight < CompactDashboardHeight
            // On a compact screen the whole content scrolls; otherwise the tyre grid stretches
            // to fill the available height so the cards keep their full size.
            val contentModifier = if (isCompact) {
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
            } else {
                Modifier.fillMaxSize()
            }
            Column(modifier = contentModifier, horizontalAlignment = Alignment.CenterHorizontally) {
            Row(verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 10.dp)) {
                Text(text = stringResource(R.string.dashboard_title),
                    color = Color.White, fontSize = 24.sp, fontWeight = FontWeight.ExtraBold,
                    letterSpacing = 0.5.sp, modifier = Modifier.weight(1f))
                val pillColor = if (isConnected) AccentGreen else Color(0xFFFFD600)
                val pillText  = stringResource(if (isConnected) R.string.usb_connected else R.string.usb_waiting)
                val pillT = rememberInfiniteTransition(label = "pill")
                val pillAlpha by pillT.animateFloat(
                    initialValue = if (isConnected) 0.14f else 0.10f,
                    targetValue  = if (isConnected) 0.14f else 0.26f,
                    animationSpec = infiniteRepeatable(tween(900), RepeatMode.Reverse), label = "pa")
                Surface(shape = RoundedCornerShape(20.dp), color = pillColor.copy(alpha = pillAlpha),
                    border = androidx.compose.foundation.BorderStroke(1.dp, pillColor.copy(alpha = 0.75f))) {
                    Text(pillText, color = pillColor, fontSize = 14.sp, fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp))
                }
            }
            Box(modifier = if (isCompact) Modifier.fillMaxWidth().height(340.dp)
                           else Modifier.weight(1f).fillMaxWidth()) {
                // Car silhouette with the four wheels tinted from the live tyre state.
                CarDiagram(state = state, currentTime = currentTime, offlineMinutes = offlineMinutes,
                    modifier = Modifier.width(124.dp).fillMaxHeight(0.86f).align(Alignment.Center))
                Row(modifier = Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Column(modifier = Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        TireCard(TireNames.FRONT_LEFT,  state.frontLeft,  useBar, lowPressurePsi, highPressurePsi, highTempC, isVehicleMoving, currentTime, activeAlarms[TireNames.FRONT_LEFT],  { if (it) snoozeTireName = TireNames.FRONT_LEFT  }, Modifier.weight(1f).fillMaxWidth())
                        TireCard(TireNames.REAR_LEFT,   state.rearLeft,   useBar, lowPressurePsi, highPressurePsi, highTempC, isVehicleMoving, currentTime, activeAlarms[TireNames.REAR_LEFT],   { if (it) snoozeTireName = TireNames.REAR_LEFT   }, Modifier.weight(1f).fillMaxWidth())
                    }
                    Spacer(modifier = Modifier.width(128.dp))
                    Column(modifier = Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        TireCard(TireNames.FRONT_RIGHT, state.frontRight, useBar, lowPressurePsi, highPressurePsi, highTempC, isVehicleMoving, currentTime, activeAlarms[TireNames.FRONT_RIGHT], { if (it) snoozeTireName = TireNames.FRONT_RIGHT }, Modifier.weight(1f).fillMaxWidth())
                        TireCard(TireNames.REAR_RIGHT,  state.rearRight,  useBar, lowPressurePsi, highPressurePsi, highTempC, isVehicleMoving, currentTime, activeAlarms[TireNames.REAR_RIGHT],  { if (it) snoozeTireName = TireNames.REAR_RIGHT  }, Modifier.weight(1f).fillMaxWidth())
                    }
                }
            }
            // Optional fifth (spare) tyre. Only rendered when the user enables it in Settings.
            if (spareEnabled) {
                Row(modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                    horizontalArrangement = Arrangement.Center) {
                    TireCard(TireNames.SPARE, state.spare, useBar, lowPressurePsi, highPressurePsi, highTempC,
                        isVehicleMoving = false, currentTime = currentTime,
                        alarmKey = activeAlarms[TireNames.SPARE],
                        onClick = { if (it) snoozeTireName = TireNames.SPARE },
                        modifier = Modifier.fillMaxWidth(0.72f).height(128.dp))
                }
            }
            Row(modifier = Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(onClick = onPairingClick, colors = ButtonDefaults.buttonColors(containerColor = ChipBg),
                    shape = RoundedCornerShape(24.dp),
                    border = androidx.compose.foundation.BorderStroke(1.dp, CardBorder.copy(alpha = 0.5f)),
                    modifier = Modifier.height(52.dp).weight(1f)) {
                    Text(stringResource(R.string.action_id_study), color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                }
                Button(onClick = onSettingsClick, colors = ButtonDefaults.buttonColors(containerColor = ChipBg),
                    shape = RoundedCornerShape(24.dp),
                    border = androidx.compose.foundation.BorderStroke(1.dp, CardBorder.copy(alpha = 0.5f)),
                    modifier = Modifier.height(52.dp).weight(1f)) {
                    Text(stringResource(R.string.action_settings), color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                }
                Button(onClick = onLogClick, colors = ButtonDefaults.buttonColors(containerColor = ChipBg),
                    shape = RoundedCornerShape(24.dp),
                    border = androidx.compose.foundation.BorderStroke(1.dp, CardBorder.copy(alpha = 0.5f)),
                    modifier = Modifier.height(52.dp).weight(0.7f)) {
                    Text(stringResource(R.string.action_log), color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                }
            }
            }
        }
    }
    snoozeTireName?.let { SnoozeBottomSheet(tireName = it, onDismiss = { snoozeTireName = null }) }
}

/**
 * Colour of a wheel in the car diagram, following the dashboard rules:
 *  - green: the sensor is reporting normally;
 *  - orange: no data is being received (or the sensor battery is low);
 *  - red: there is a pressure / leak / temperature problem.
 */
fun wheelStateColor(
    data: TireData?,
    alarmKey: String?,
    newDataMs: Long,
    offlineMinutes: Int
): Color {
    if (data == null) return Color(0xFFFF9800)
    val pressureProblem = alarmKey != null && (
        alarmKey.endsWith(":Low") || alarmKey.endsWith(":High") ||
        alarmKey.endsWith(":FastLeak") || alarmKey.endsWith(":SlowLeak") ||
        alarmKey.endsWith(":Temp")
    )
    if (pressureProblem) return Color(0xFFFF3B30)
    if (data.isLowBattery) return Color(0xFFFF9800)
    val limitMs = if (offlineMinutes > 0) offlineMinutes * 60_000L else Long.MAX_VALUE
    if (newDataMs - data.lastHeardMs > limitMs) return Color(0xFFFF9800)
    return AccentGreen
}

/**
 * Car silhouette with its wheels painted from the live tyre state.
 *
 * It is shared by the dashboard (no highlight, no spare wheel) and by the pairing screen,
 * which highlights the position being paired. [highlightPositionCode] overrides the colour
 * of that wheel, and [highlightAlpha] lets the caller pulse it.
 */
@Composable
fun CarDiagram(
    state: TpmsState,
    currentTime: Long,
    offlineMinutes: Int,
    modifier: Modifier = Modifier,
    highlightPositionCode: Int? = null,
    highlightColor: Color = Accent,
    highlightAlpha: Float = 1f,
    showSpare: Boolean = false
) {
    val activeAlarms = TpmsManager.activeAlarms.collectAsState().value
    val wheelColors = mapOf(
        0x00 to wheelStateColor(state.frontLeft,  activeAlarms[TireNames.FRONT_LEFT],  currentTime, offlineMinutes),
        0x01 to wheelStateColor(state.frontRight, activeAlarms[TireNames.FRONT_RIGHT], currentTime, offlineMinutes),
        0x10 to wheelStateColor(state.rearLeft,   activeAlarms[TireNames.REAR_LEFT],   currentTime, offlineMinutes),
        0x11 to wheelStateColor(state.rearRight,  activeAlarms[TireNames.REAR_RIGHT],  currentTime, offlineMinutes),
        0x05 to wheelStateColor(state.spare,      activeAlarms[TireNames.SPARE],      currentTime, offlineMinutes)
    )
    // Wheel centres in fraction-of-size coordinates, matching the body drawn below.
    val wheelPositions = listOf(
        0x00 to Pair(0.15f, 0.28f),
        0x01 to Pair(0.85f, 0.28f),
        0x10 to Pair(0.15f, 0.72f),
        0x11 to Pair(0.85f, 0.72f),
        0x05 to Pair(0.50f, 0.87f)
    )
    val bodyColor = Color(0xFF2A2D35)
    val outline   = Color(0xFF454A57)

    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        fun x(f: Float) = w * f
        fun y(f: Float) = h * f
        val bodyStroke = (w * 0.035f).coerceAtLeast(2f)

        // Body
        val body = androidx.compose.ui.graphics.Path().apply {
            moveTo(x(0.22f), y(0.20f))
            cubicTo(x(0.22f), y(0.10f), x(0.36f), y(0.05f), x(0.5f), y(0.05f))
            cubicTo(x(0.64f), y(0.05f), x(0.78f), y(0.10f), x(0.78f), y(0.20f))
            lineTo(x(0.78f), y(0.80f))
            cubicTo(x(0.78f), y(0.90f), x(0.64f), y(0.95f), x(0.5f), y(0.95f))
            cubicTo(x(0.36f), y(0.95f), x(0.22f), y(0.90f), x(0.22f), y(0.80f))
            close()
        }
        drawPath(body, color = bodyColor)
        drawPath(body, color = outline, style = androidx.compose.ui.graphics.drawscope.Stroke(bodyStroke))

        // Windscreen and rear window
        val wind = androidx.compose.ui.graphics.Path().apply {
            moveTo(x(0.32f), y(0.33f))
            quadraticBezierTo(x(0.5f), y(0.27f), x(0.68f), y(0.33f))
            lineTo(x(0.62f), y(0.44f))
            quadraticBezierTo(x(0.5f), y(0.46f), x(0.38f), y(0.44f))
            close()
        }
        drawPath(wind, color = Color(0xFF333845))
        val rear = androidx.compose.ui.graphics.Path().apply {
            moveTo(x(0.32f), y(0.68f))
            quadraticBezierTo(x(0.5f), y(0.64f), x(0.68f), y(0.68f))
            lineTo(x(0.62f), y(0.78f))
            quadraticBezierTo(x(0.5f), y(0.80f), x(0.38f), y(0.78f))
            close()
        }
        drawPath(rear, color = Color(0xFF333845))

        // Wheels: thick rounded bars sticking out of the body, coloured by state.
        val wheelW = w * 0.13f
        val wheelH = h * 0.13f
        val wheelCorner = androidx.compose.ui.geometry.CornerRadius(wheelW * 0.35f, wheelH * 0.35f)
        val innerCorner = androidx.compose.ui.geometry.CornerRadius(wheelW * 0.2f, wheelH * 0.2f)

        fun wheel(cx: Float, cy: Float, color: Color, scale: Float, haloAlpha: Float) {
            val cw = wheelW * scale
            val ch = wheelH * scale
            if (haloAlpha > 0f) {
                drawCircle(
                    color = color.copy(alpha = haloAlpha * 0.35f),
                    radius = cw * 1.15f,
                    center = androidx.compose.ui.geometry.Offset(x(cx), y(cy))
                )
            }
            drawRoundRect(
                color = color,
                topLeft = androidx.compose.ui.geometry.Offset(x(cx) - cw * 0.5f, y(cy) - ch * 0.5f),
                size = androidx.compose.ui.geometry.Size(cw, ch),
                cornerRadius = wheelCorner
            )
            // subtle inner dark line so the wheel reads as a tyre
            drawRoundRect(
                color = Color(0x33000000),
                topLeft = androidx.compose.ui.geometry.Offset(x(cx) - cw * 0.5f, y(cy) - ch * 0.1667f),
                size = androidx.compose.ui.geometry.Size(cw, ch * 0.3333f),
                cornerRadius = innerCorner
            )
        }

        wheelPositions.forEach { (code, pos) ->
            if (code == 0x05 && !showSpare) return@forEach
            val isHighlighted = code == highlightPositionCode
            val color = if (isHighlighted) highlightColor else wheelColors.getValue(code)
            wheel(
                cx = pos.first,
                cy = pos.second,
                color = color,
                scale = if (code == 0x05) 0.78f else 1f,
                haloAlpha = if (isHighlighted) highlightAlpha else 0f
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SnoozeBottomSheet(tireName: String, onDismiss: () -> Unit) {
    val sheetState = rememberModalBottomSheetState()
    val label = tireLabel(tireName)
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState, containerColor = ChipBg,
        dragHandle = { Box(Modifier.padding(vertical = 8.dp).width(40.dp).height(4.dp).background(Color(0x55FFFFFF), RoundedCornerShape(2.dp))) }
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(stringResource(R.string.snooze_title, label), color = Color.White, fontSize = 21.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(bottom = 4.dp))
            Text(stringResource(R.string.snooze_subtitle), color = Color(0xFF9999BB), fontSize = 16.sp)
            Spacer(modifier = Modifier.height(4.dp))
            val keys = listOf("$tireName:Low", "$tireName:High", "$tireName:Temp", "$tireName:Batt", "$tireName:SlowLeak", "$tireName:Offline")
            val isCurrentlySnoozed = keys.any { (TpmsManager.snoozedAlarms[it] ?: 0L) > System.currentTimeMillis() }

            if (isCurrentlySnoozed) {
                Button(onClick = { TpmsManager.unSnoozeTireAlarms(tireName); onDismiss() },
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2E7D32)), shape = RoundedCornerShape(12.dp),
                    border = androidx.compose.foundation.BorderStroke(1.dp, AccentGreen),
                    modifier = Modifier.fillMaxWidth().height(56.dp)) {
                    Text(stringResource(R.string.snooze_unsnooze), color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                }
            }

            listOf(
                Triple(stringResource(R.string.snooze_10_min), 10 * 60_000L, AccentGreen.copy(alpha = 0.18f)),
                Triple(stringResource(R.string.snooze_30_min), 30 * 60_000L, Accent.copy(alpha = 0.18f)),
                Triple(stringResource(R.string.snooze_until_restart), Long.MAX_VALUE, Color(0xFFFF8C00).copy(alpha = 0.18f))
            ).forEach { (buttonLabel, duration, bg) ->
                Button(onClick = { TpmsManager.snoozeTireAlarms(tireName, duration); onDismiss() },
                    colors = ButtonDefaults.buttonColors(containerColor = bg), shape = RoundedCornerShape(12.dp),
                    border = androidx.compose.foundation.BorderStroke(1.dp, Color(0x33FFFFFF)),
                    modifier = Modifier.fillMaxWidth().height(56.dp)) {
                    Text(buttonLabel, color = Color.White, fontSize = 17.sp)
                }
            }
            TextButton(onClick = onDismiss, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.close), color = Color(0xFF9999AA), fontSize = 17.sp)
            }
        }
    }
}

fun Modifier.coloredShadow(color: Color, borderRadius: Dp = 16.dp, blurRadius: Dp = 14.dp, spread: Dp = 4.dp): Modifier =
    this.drawBehind {
        drawIntoCanvas {
            val paint = Paint()
            val fp = paint.asFrameworkPaint()
            val s = spread.toPx()
            if (blurRadius != 0.dp) fp.maskFilter = android.graphics.BlurMaskFilter(blurRadius.toPx(), android.graphics.BlurMaskFilter.Blur.NORMAL)
            fp.color = color.toArgb()
            it.drawRoundRect(-s, -s, size.width + s, size.height + s, borderRadius.toPx(), borderRadius.toPx(), paint)
        }
    }

fun tempColor(tempC: Int): Color = when {
    tempC >= 70 -> Color(0xFFFF3333)  // red   - danger
    tempC >= 61 -> Color(0xFFFF7700)  // orange - hot
    tempC >= 50 -> Color(0xFFFFCC00)  // amber  - warm
    tempC >= 35 -> Color(0xFF66DDFF)  // cyan   - moderate
    else        -> Color(0xFF4488FF)  // blue   - cold
}

fun trendArrow(trend: Int): String = when (trend) { 1 -> " ▲"; -1 -> " ▼"; else -> "" }

/**
 * Formats the moment of the last fresh measurement. Shows only the time when it happened
 * today, and adds the day/month for older readings so a silent sensor is easy to spot.
 */
fun measuredAtText(timestampMs: Long, nowMs: Long): String {
    val then = java.util.Calendar.getInstance().apply { timeInMillis = timestampMs }
    val now = java.util.Calendar.getInstance().apply { timeInMillis = nowMs }
    val sameDay = then.get(java.util.Calendar.YEAR) == now.get(java.util.Calendar.YEAR) &&
                  then.get(java.util.Calendar.DAY_OF_YEAR) == now.get(java.util.Calendar.DAY_OF_YEAR)
    val pattern = if (sameDay) "HH:mm:ss" else "dd/MM HH:mm"
    return java.text.SimpleDateFormat(pattern, java.util.Locale.getDefault()).format(then.time)
}

@Composable
fun TireCard(
    title: String, data: TireData?, useBar: Boolean,
    lowPsi: Float, highPsi: Float, highTmp: Int,
    isVehicleMoving: Boolean, currentTime: Long,
    alarmKey: String?,
    onClick: (isAlert: Boolean) -> Unit, modifier: Modifier = Modifier
) {
    val offlineMinutes = TpmsManager.offlineAlarmMinutes.collectAsState().value
    val offlineSound = TpmsManager.offlineAlarmSound.collectAsState().value
    val isAlert = alarmKey != null
    // A silent sensor shown as a quiet notice (default) is not an emergency: it is painted
    // amber, without the red pulsing glow, so it never looks like a tyre losing pressure.
    val isSilentNotice = alarmKey?.endsWith(":Offline") == true && !offlineSound
    // Only the alarm that is actually active counts: a Fast Leak (never snoozable) must not
    // look "snoozed" just because the tyre's other warnings were silenced.
    val maxSnoozeUntil = alarmKey?.let { TpmsManager.snoozedAlarms[it] } ?: 0L
    val isSnoozed = isAlert && maxSnoozeUntil > currentTime
    val minutesLeft = if (maxSnoozeUntil == Long.MAX_VALUE) -1
                      else ((maxSnoozeUntil - currentTime + 59999L) / 60000L).toInt().coerceAtLeast(0)
    // Stale = the sensor itself has been silent for a while (not the receiver's re-broadcast).
    val silentCutoffMs = if (offlineMinutes > 0) offlineMinutes * 60_000L else 300_000L
    val isStale = data != null && (currentTime - data.lastHeardMs) > silentCutoffMs
    val trend = TpmsManager.getTrend(title)
    val inf = rememberInfiniteTransition(label = "pulse")
    val pulseBg by inf.animateColor(
        initialValue = if (isSnoozed || isSilentNotice) Color(0xCC5A4A10) else Color(0xCC5A1010),
        targetValue  = if (isSnoozed || isSilentNotice) Color(0xCC8E7A15) else Color(0xCC8A1515),
        animationSpec = infiniteRepeatable(tween(750, easing = LinearEasing), RepeatMode.Reverse), label = "bg")
    val pulseGlow by inf.animateColor(
        initialValue = if (isSnoozed || isSilentNotice) Color(0xFFFFD600) else Color(0xFFE53935),
        targetValue  = if (isSnoozed || isSilentNotice) Color(0x55FFD600) else Color(0x55E53935),
        animationSpec = infiniteRepeatable(tween(750, easing = LinearEasing), RepeatMode.Reverse), label = "glow")
    val breathAlpha by inf.animateFloat(
        initialValue = 0.3f, targetValue = 0.7f,
        animationSpec = infiniteRepeatable(tween(1200, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "br")
    val cardBg = when {
        isAlert && !isSilentNotice -> pulseBg
        isAlert                     -> Color(0xFF2E2413)   // quiet amber notice
        else                        -> CardFill
    }
    val borderColor = when {
        isAlert && !isSilentNotice -> pulseGlow
        isAlert                     -> Color(0xFFFFB300)
        isStale                     -> Color(0x99FF9800)
        else                        -> CardBorder
    }
    val pressColor  = when {
        isAlert && (isSnoozed || isSilentNotice) -> Color(0xFFFFC44D)
        isAlert                                  -> Color(0xFFFF6B6B)
        else                                     -> Color.White
    }
    val glowMod = if (isAlert && !isSnoozed && !isSilentNotice) modifier.coloredShadow(pulseGlow) else modifier
    Card(modifier = glowMod, colors = CardDefaults.cardColors(containerColor = cardBg),
        shape = RoundedCornerShape(14.dp),
        border = androidx.compose.foundation.BorderStroke(1.5.dp, borderColor),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
        onClick = { onClick(isAlert) }
    ) {
        BoxWithConstraints(modifier = Modifier.fillMaxSize().padding(horizontal = 10.dp, vertical = 8.dp)) {
            // The spare tyre is drawn as a short, wide card, where the full vertical stack used
            // by the four wheel cards does not fit and its readings were clipped by the card
            // bounds. Wide-but-short cards switch to a two-column layout instead.
            val isShortCard = maxHeight < 150.dp && maxWidth >= maxHeight * 2.2f
            if (data == null) {
                Column(modifier = Modifier.fillMaxSize(),
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.SpaceEvenly) {
                    Text("⟳", color = Accent.copy(alpha = breathAlpha), fontSize = if (isShortCard) 24.sp else 30.sp, fontWeight = FontWeight.Bold)
                    Text(stringResource(R.string.searching), color = Color(0xFF555577).copy(alpha = breathAlpha),
                        fontSize = if (isShortCard) 13.sp else 15.sp, textAlign = TextAlign.Center)
                }
            } else {
                val pressStr = if (useBar) stringResource(R.string.pressure_bar, data.pressurePsi / 14.5038) + trendArrow(trend)
                               else stringResource(R.string.pressure_psi, data.pressurePsi) + trendArrow(trend)
                val useFahrenheit by TpmsManager.useFahrenheit.collectAsState()
                val tempStr = if (useFahrenheit) stringResource(R.string.temp_fahrenheit, Math.round(data.temperatureC * 9f / 5f + 32f))
                              else stringResource(R.string.temp_celsius, data.temperatureC)
                val statusLabel = when {
                    isStale                            -> stringResource(R.string.status_signal_lost)
                    alarmKey?.endsWith(":Low") == true -> stringResource(R.string.status_low_pressure)
                    alarmKey?.endsWith(":High") == true -> stringResource(R.string.status_high_pressure)
                    alarmKey?.endsWith(":Temp") == true -> stringResource(R.string.status_hot)
                    alarmKey?.endsWith(":FastLeak") == true -> stringResource(R.string.status_fast_leak)
                    alarmKey?.endsWith(":SlowLeak") == true -> stringResource(R.string.status_slow_leak)
                    alarmKey?.endsWith(":Batt") == true -> stringResource(R.string.status_low_battery)
                    else                               -> stringResource(R.string.status_normal)
                }
                val statusColor = when {
                    isStale                           -> Color(0xFFFF8C00)
                    isAlert && !isSnoozed && !isSilentNotice -> Color(0xFFFF5555)
                    isSnoozed || isSilentNotice       -> Color(0xFFFFD600)
                    else                              -> AccentGreen
                }

                // Sensor state heuristics & age indicator (diagnostic dot).
                // Uses "last heard" (receiver saw the sensor awake) rather than the re-broadcast
                // timestamp, so a parked car repeating the same readings is not "offline". The
                // offline cut-off is the user-configured silent-sensor threshold.
                val ageSec = ((currentTime - data.lastHeardMs) / 1000L).toInt()
                val offlineSec = offlineMinutes * 60
                val offlineConfigured = offlineMinutes > 0
                val diagLabel = when {
                    offlineConfigured && ageSec > offlineSec -> stringResource(R.string.diag_offline)
                    isVehicleMoving && ageSec >= 80 -> stringResource(R.string.diag_signal_drop)
                    ageSec >= 80 -> stringResource(R.string.diag_idle)
                    else -> stringResource(R.string.diag_running)
                }
                val diagColor = when {
                    offlineConfigured && ageSec > offlineSec -> Color(0xFF888899)
                    isVehicleMoving && ageSec >= 80 -> Color(0xFFFF3333)
                    ageSec >= 80 -> Color(0xFFFFAA00)
                    else -> AccentGreen
                }
                val isBlinking = isVehicleMoving && ageSec >= 80 && !(offlineConfigured && ageSec > offlineSec)

                val blinkingAlpha by inf.animateFloat(
                    initialValue = 0.3f, targetValue = 1f,
                    animationSpec = infiniteRepeatable(tween(500), RepeatMode.Reverse), label = "blinkAlpha"
                )
                val finalAlpha = if (isBlinking) blinkingAlpha else 1f

                val ageText = when {
                    ageSec < 5   -> stringResource(R.string.age_live)
                    ageSec < 60  -> stringResource(R.string.age_seconds, ageSec)
                    else         -> stringResource(R.string.age_minutes, ageSec / 60)
                }                // Absolute time of the last measurement, so it is obvious at a glance
                // whether a tyre is reporting late (or not at all).
                val measuredColor = when {
                    isStale        -> Color(0xFFFF8C00)
                    ageSec >= 80   -> Color(0xFFFFAA00)
                    else           -> Color(0x99FFFFFF)
                }
                val measuredText = stringResource(R.string.last_update_time, measuredAtText(data.lastReportMs, currentTime))
                val snoozeText = if (minutesLeft < 0) stringResource(R.string.snooze_restart)
                                 else stringResource(R.string.snooze_minutes, minutesLeft)

                if (isShortCard) {
                    Row(modifier = Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
                        Column(modifier = Modifier.weight(1f).fillMaxHeight(),
                            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.SpaceEvenly) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
                                Text(tireLabel(title), color = if (isStale) Color(0xFF777788) else Color(0xFFEEEEFF),
                                    fontSize = 15.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center, maxLines = 1)
                                if (isStale) { Spacer(Modifier.width(4.dp)); Text("⚠", color = Color(0xFFFF8C00), fontSize = 14.sp) }
                            }
                            Text(pressStr, color = if (isStale) pressColor.copy(alpha = 0.6f) else pressColor,
                                fontSize = 27.sp, fontWeight = FontWeight.Black, textAlign = TextAlign.Center, maxLines = 1)
                            Text(tempStr,
                                color = if (isStale) tempColor(data.temperatureC).copy(alpha = 0.5f) else tempColor(data.temperatureC),
                                fontSize = 18.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center, maxLines = 1)
                        }
                        Column(modifier = Modifier.weight(1f).fillMaxHeight(),
                            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.SpaceEvenly) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                                Text(statusLabel, color = statusColor, fontSize = 15.sp, fontWeight = FontWeight.ExtraBold,
                                    textAlign = TextAlign.Center, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(if (data.isLowBattery) "🪫" else "🔋", fontSize = 15.sp)
                            }
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                                Text("●", color = diagColor.copy(alpha = finalAlpha), fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                Text(diagLabel, color = diagColor.copy(alpha = finalAlpha), fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text("($ageText)", color = Color(0x99FFFFFF), fontSize = 11.sp, maxLines = 1)
                            }
                            if (isSnoozed) {
                                Text(snoozeText, color = Color(0xFFFFD600), fontSize = 11.sp, fontWeight = FontWeight.Bold,
                                    textAlign = TextAlign.Center, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            Text(measuredText, color = measuredColor, fontSize = 11.sp, fontWeight = FontWeight.Medium,
                                textAlign = TextAlign.Center, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                } else {
                    Column(modifier = Modifier.fillMaxSize(),
                        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.SpaceEvenly) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
                            Text(tireLabel(title), color = if (isStale) Color(0xFF777788) else Color(0xFFEEEEFF),
                                fontSize = 17.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
                            if (isStale) { Spacer(Modifier.width(4.dp)); Text("⚠", color = Color(0xFFFF8C00), fontSize = 16.sp) }
                        }
                        Text(pressStr, color = if (isStale) pressColor.copy(alpha = 0.6f) else pressColor,
                            fontSize = 32.sp, fontWeight = FontWeight.Black, textAlign = TextAlign.Center)
                        Text(tempStr,
                            color = if (isStale) tempColor(data.temperatureC).copy(alpha = 0.5f) else tempColor(data.temperatureC),
                            fontSize = 22.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(statusLabel, color = statusColor, fontSize = 19.sp, fontWeight = FontWeight.ExtraBold, textAlign = TextAlign.Center)
                            Text(if (data.isLowBattery) "🪫" else "🔋", fontSize = 19.sp)
                        }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(
                                text = "●",
                                color = diagColor.copy(alpha = finalAlpha),
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = diagLabel,
                                color = diagColor.copy(alpha = finalAlpha),
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Spacer(modifier = Modifier.width(2.dp))
                            Text(
                                text = "($ageText)",
                                color = Color(0x99FFFFFF),
                                fontSize = 13.sp
                            )
                        }
                        if (isSnoozed) {
                            Text(snoozeText, color = Color(0xFFFFD600), fontSize = 13.sp,
                                fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
                        }
                        Text(
                            text = measuredText,
                            color = measuredColor,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            textAlign = TextAlign.Center
                        )
                    }
                }
            }
        }
    }
}
