package io.app.enclose.wear

import android.text.format.DateFormat
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.wear.compose.foundation.requestFocusOnHierarchyActive
import androidx.wear.compose.foundation.rotary.RotaryScrollableDefaults
import androidx.wear.compose.foundation.rotary.rotaryScrollable
import androidx.wear.compose.material3.AppScaffold
import androidx.wear.compose.material3.Button
import androidx.wear.compose.material3.ButtonDefaults
import androidx.wear.compose.material3.ColorScheme
import androidx.wear.compose.material3.CompactButton
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.ScreenScaffold
import androidx.wear.compose.material3.Text
import io.app.enclose.watchlink.WatchClaims
import io.app.enclose.watchlink.WatchFormat
import io.app.enclose.watchlink.WatchLink
import io.app.enclose.watchlink.WatchMap
import io.app.enclose.watchlink.WatchStatus
import io.app.enclose.watchlink.WatchStatus.Phase
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Date

/** The icon's palette: neon violet on near-black. See play/icon.svg. */
private val Violet = Color(0xFFAE4FF8)
private val Magenta = Color(0xFFDD59F8)
private val Body = Color(0xFF190F1F)

@Composable
fun EncloseWearTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = ColorScheme(
            primary = Violet,
            onPrimary = Body,
            primaryContainer = Violet,
            onPrimaryContainer = Body,
            tertiary = Magenta,
            background = Color.Black,
        ),
        content = content,
    )
}

/**
 * One screen that follows the phone: start, the walk, the closed loop. The
 * phone is the authority on every figure here; the watch only counts the clock
 * up between updates.
 */
@Composable
fun WalkScreen(
    state: LinkState,
    phoneApp: PhoneApp,
    map: WatchMap?,
    claims: WatchClaims?,
    link: PhoneLink,
) {
    AppScaffold {
        val walking = (state as? LinkState.Known)?.status?.takeIf { it.phase == Phase.WALKING }
        if (walking != null) {
            // A map left over from the previous walk would draw its path under
            // this one until the phone's next map arrives; the start time says
            // which walk a map belongs to.
            WalkingMap(
                status = walking,
                map = map?.takeIf { it.startedAtEpochMs == walking.startedAtEpochMs },
                claims = claims,
                link = link,
            )
            return@AppScaffold
        }
        // Scrolls, because the text follows the system font size and the
        // longest of these screens (a title, three lines, a button and its
        // answer) is taller than a small watch at the largest one. Shorter
        // than the screen it sits centred, as it did when it couldn't scroll.
        val scroll = rememberScrollState()
        ScreenScaffold(scrollState = scroll) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    // The crown goes to whatever is focused, so this asks for it
                    // while the screen is showing. Has to come before the
                    // rotaryScrollable it focuses.
                    .requestFocusOnHierarchyActive()
                    .rotaryScrollable(
                        behavior = RotaryScrollableDefaults.behavior(scroll),
                        focusRequester = remember { FocusRequester() },
                    )
                    .verticalScroll(scroll)
                    .padding(roundSafeInset()),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                when (state) {
                    LinkState.Waiting -> NoPhone(phoneApp, link)
                    LinkState.Unreadable -> Message(
                        title = stringResource(R.string.watch_update_title),
                        body = stringResource(R.string.watch_update_body),
                    )
                    is LinkState.Known -> when (state.status.phase) {
                        Phase.IDLE -> Idle(link)
                        Phase.WALKING -> Unit // drawn above, full-screen
                        Phase.CLOSED -> Closed(state.status, link)
                    }
                }
            }
        }
    }
}

/**
 * How far in from each edge a rectangle has to sit to lie wholly inside a
 * round screen: (1 − 1/√2) / 2 of its width. Anything laid out inside it can
 * grow with the system font size, wrap onto more lines and still not lose a
 * corner to the curve — which a fixed dp padding only manages at the font size
 * and the watch it was tuned on.
 */
@Composable
private fun roundSafeInset(): Dp {
    val config = LocalConfiguration.current
    return if (config.isScreenRound) (config.screenWidthDp * ROUND_SAFE_FRACTION).dp else SQUARE_INSET
}

private const val ROUND_SAFE_FRACTION = 0.1465f
private val SQUARE_INSET = 12.dp

/** The most of the screen the walking strip may cover before it scrolls instead. */
private const val STRIP_MAX_HEIGHT_FRACTION = 0.8f

/** Side margin for the strip's top two lines, which sit clear of the curve. */
private val STRIP_UPPER_MARGIN = 12.dp

/**
 * Nothing heard from the phone yet. What's missing decides what to offer: the
 * watch app does nothing without the phone's, so each case has to lead
 * somewhere — installing it, connecting the phone, or opening it once.
 */
@Composable
private fun NoPhone(phoneApp: PhoneApp, link: PhoneLink) {
    val appName = stringResource(R.string.app_name)
    when (phoneApp) {
        PhoneApp.MISSING -> {
            Message(title = appName, body = stringResource(R.string.watch_install_body))
            Spacer(Modifier.height(8.dp))
            OpenOnPhoneButton(label = stringResource(R.string.watch_install_on_phone), uri = link.storeUri, link = link)
        }
        PhoneApp.NOT_CONNECTED -> Message(title = appName, body = stringResource(R.string.watch_not_connected_body))
        PhoneApp.INSTALLED, PhoneApp.UNKNOWN -> {
            Message(title = appName, body = stringResource(R.string.watch_no_phone_body))
            Spacer(Modifier.height(8.dp))
            OpenOnPhoneButton(label = stringResource(R.string.watch_open_on_phone), uri = WatchLink.OPEN_URI, link = link)
        }
    }
}

@Composable
private fun Idle(link: PhoneLink) {
    Text(stringResource(R.string.app_name), style = MaterialTheme.typography.titleMedium, color = Violet)
    Spacer(Modifier.height(10.dp))
    OpenOnPhoneButton(label = stringResource(R.string.watch_start_walk), uri = WatchLink.START_URI, link = link)
    Spacer(Modifier.height(6.dp))
    Text(
        // Said up front so the phone lighting up in a pocket isn't a surprise:
        // Android only lets the walk start there.
        stringResource(R.string.watch_starts_on_phone),
        style = MaterialTheme.typography.bodySmall,
        textAlign = TextAlign.Center,
    )
}

/**
 * The walk: the live map, full-screen, with the figures in a strip across the
 * lower part of the circle — the widest band a round screen has below the
 * clock — and Stop & claim there once stopping would claim. Until then the
 * strip says what the walk needs next, with End beneath it.
 */
@Composable
private fun WalkingMap(status: WatchStatus, map: WatchMap?, claims: WatchClaims?, link: PhoneLink) {
    // The clock is counted here, not sent: a status per second would keep the
    // Bluetooth link awake for a number the watch can work out itself.
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            now = System.currentTimeMillis()
            delay(1_000)
        }
    }
    val elapsed = status.startedAtEpochMs?.let { WatchFormat.elapsed(now - it) } ?: "--:--"

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        WalkMap(
            map = map,
            claims = claims,
            readyToClose = status.readyToClose,
            modifier = Modifier.fillMaxSize(),
        )
        // The strip grows upward with the system font size: a hint that wraps
        // to three lines pushes the figures up, never the button off the
        // bottom. The hint and the buttons are inset to the square the circle
        // holds, so whatever ends up lowest keeps its corners; the two lines
        // above them sit where the circle is wider and take a narrower
        // margin, or the figures wrap on a small watch. Past
        // STRIP_MAX_HEIGHT_FRACTION of the screen it scrolls rather than
        // climbing over the clock — from the bottom (reverseScrolling), so
        // what scrolls out of sight is never the button.
        val inset = roundSafeInset()
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .heightIn(max = (LocalConfiguration.current.screenHeightDp * STRIP_MAX_HEIGHT_FRACTION).dp)
                .background(Brush.verticalGradient(listOf(Color.Transparent, Scrim, Scrim)))
                .verticalScroll(rememberScrollState(), reverseScrolling = true)
                .padding(top = 14.dp, bottom = inset),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            // OpenStreetMap's data, OpenFreeMap's tiles: the licence asks for
            // this to be visible, and MapLibre's own button needs a corner.
            // At the top of the strip, where the circle is widest — along the
            // bottom edge it was the first thing the curve cut at a larger
            // font size.
            Text(
                stringResource(R.string.watch_osm_attribution),
                style = MaterialTheme.typography.labelSmall,
                color = Color.White.copy(alpha = 0.55f),
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(horizontal = STRIP_UPPER_MARGIN),
            )
            Text(
                stringResource(
                    R.string.watch_walk_figures,
                    elapsed,
                    LocalResources.current.formatDistance(status.distanceMeters),
                ),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(horizontal = STRIP_UPPER_MARGIN),
            )
            Column(
                modifier = Modifier.padding(horizontal = inset),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                if (status.readyToClose) {
                    Spacer(Modifier.height(4.dp))
                    StopButton(link)
                } else {
                    Text(
                        walkingHint(status),
                        style = MaterialTheme.typography.bodySmall,
                        textAlign = TextAlign.Center,
                        // A doubtful stretch is still being recorded, so only a phone
                        // that isn't recording at all is an error.
                        color = if (status.notRecording) MaterialTheme.colorScheme.error
                        else Color.Unspecified,
                    )
                    if (status.canStopFromWatch) EndButton(link)
                }
            }
        }
    }
}

/** Behind the strip, so the figures read over a busy map. */
private val Scrim = Color(0xD9000000)

/** One line on what the walk needs next, most urgent first. */
@Composable
private fun walkingHint(status: WatchStatus): String = when {
    status.notRecording -> stringResource(R.string.watch_hint_not_recording)
    status.doubtful -> status.loopClosedAtEpochMs
        ?.let {
            stringResource(
                R.string.watch_hint_doubtful_after_loop,
                DateFormat.getTimeFormat(LocalContext.current).format(Date(it)),
            )
        }
        ?: stringResource(R.string.watch_hint_doubtful)
    status.startedAtEpochMs == null -> stringResource(R.string.watch_hint_finding_gps)
    status.readyToClose -> stringResource(R.string.watch_hint_ready)
    status.canCloseLoop -> status.toStartMeters
        ?.let {
            stringResource(
                R.string.watch_hint_head_back_distance,
                LocalResources.current.formatDistance(it),
            )
        }
        ?: stringResource(R.string.watch_hint_head_back)
    else -> stringResource(R.string.watch_hint_keep_walking)
}

@Composable
private fun StopButton(link: PhoneLink) {
    val scope = rememberCoroutineScope()
    var sending by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    Button(
        onClick = {
            sending = true
            failed = false
            scope.launch {
                failed = !link.requestStop()
                sending = false
            }
        },
        enabled = !sending,
        modifier = Modifier.fillMaxWidth(),
        colors = ButtonDefaults.buttonColors(containerColor = Magenta, contentColor = Body),
        label = {
            Text(stringResource(if (sending) R.string.watch_stopping else R.string.watch_stop_claim))
        },
    )
    if (failed) {
        Text(
            stringResource(R.string.watch_phone_unreachable),
            style = MaterialTheme.typography.bodySmall,
            textAlign = TextAlign.Center,
            color = MaterialTheme.colorScheme.error,
        )
    }
}

/**
 * Stop away from the start. The phone claims the loop that closed earlier, or
 * keeps the walk without a claim, so nothing is lost — but the walk is over, so
 * it takes a second tap: a sleeve brushing a wrist shouldn't end an hour's walk.
 */
@Composable
private fun EndButton(link: PhoneLink) {
    val scope = rememberCoroutineScope()
    var armed by remember { mutableStateOf(false) }
    var sending by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    LaunchedEffect(armed) {
        if (armed) {
            delay(END_ARMED_MS)
            armed = false
        }
    }
    CompactButton(
        onClick = {
            if (!armed) {
                armed = true
                failed = false
            } else {
                armed = false
                sending = true
                scope.launch {
                    failed = !link.requestStop()
                    sending = false
                }
            }
        },
        enabled = !sending,
        label = {
            Text(
                stringResource(
                    when {
                        sending -> R.string.watch_stopping
                        armed -> R.string.watch_tap_again_to_end
                        else -> R.string.watch_end_walk
                    },
                ),
            )
        },
    )
    if (failed) {
        Text(
            stringResource(R.string.watch_phone_unreachable),
            style = MaterialTheme.typography.bodySmall,
            textAlign = TextAlign.Center,
            color = MaterialTheme.colorScheme.error,
        )
    }
}

/** How long End waits for its second tap. */
private const val END_ARMED_MS = 3_000L

@Composable
private fun Closed(status: WatchStatus, link: PhoneLink) {
    Text(stringResource(R.string.watch_loop_closed), style = MaterialTheme.typography.titleMedium, color = Magenta)
    status.closedAreaSqMeters?.let {
        Text(LocalResources.current.formatArea(it), style = MaterialTheme.typography.displaySmall)
    }
    Spacer(Modifier.height(4.dp))
    Text(
        stringResource(R.string.watch_claim_on_phone),
        style = MaterialTheme.typography.bodySmall,
        textAlign = TextAlign.Center,
    )
    Spacer(Modifier.height(8.dp))
    // OPEN, never START: the phone is waiting on this claim, and a start link
    // would begin a new walk on top of it.
    OpenOnPhoneButton(label = stringResource(R.string.watch_open_on_phone), uri = WatchLink.OPEN_URI, link = link)
}

@Composable
private fun OpenOnPhoneButton(label: String, uri: String, link: PhoneLink) {
    var result by remember { mutableStateOf<Boolean?>(null) }
    Button(
        onClick = {
            result = null
            link.openOnPhone(uri) { result = it }
        },
        modifier = Modifier.fillMaxWidth(),
        label = { Text(label) },
    )
    when (result) {
        true -> Text(
            stringResource(R.string.watch_check_phone),
            style = MaterialTheme.typography.bodySmall,
            textAlign = TextAlign.Center,
        )
        false -> Text(
            stringResource(R.string.watch_phone_unreachable),
            style = MaterialTheme.typography.bodySmall,
            textAlign = TextAlign.Center,
            color = MaterialTheme.colorScheme.error,
        )
        null -> Unit
    }
}

@Composable
private fun Message(title: String, body: String) {
    Text(title, style = MaterialTheme.typography.titleMedium, color = Violet)
    Spacer(Modifier.height(4.dp))
    Text(body, style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center)
}
