package net.nilgiri.imclient

import android.Manifest
import android.content.Context
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay
import net.nilgiri.imclient.data.local.CharacterPreferences
import net.nilgiri.imclient.data.local.PlaySwitch
import net.nilgiri.imclient.push.PushNotifications
import net.nilgiri.imclient.raid.RaidActivity
import net.nilgiri.imclient.session.ImSessionManager
import net.nilgiri.imclient.session.Screen
import net.nilgiri.imclient.ui.screens.CharacterCreateScreen
import net.nilgiri.imclient.ui.screens.LAUNCH_SPLASH_FADE_MS
import net.nilgiri.imclient.ui.screens.LAUNCH_SPLASH_MS
import net.nilgiri.imclient.ui.screens.LaunchSplash
import net.nilgiri.imclient.ui.screens.LoginScreen
import net.nilgiri.imclient.ui.screens.TranscriptScreen
import net.nilgiri.imclient.ui.theme.NilgiriImTheme

/**
 * Root view. Like iOS `RootView`, the screen follows session state rather
 * than a navigation stack: the transcript while a bearer is held, character
 * creation while it is open, otherwise login. The outage alert (OK / Retry)
 * sits above every screen.
 */
@Composable
fun NilgiriImApp(
    session: ImSessionManager,
    showLaunchSplash: Boolean = false,
    onLightSystemBars: (Boolean) -> Unit = {},
) {
    val state by session.state.collectAsStateWithLifecycle()

    // Port of iOS `CharacterPreferenceScope`: the left-card switches belong to
    // the character on screen. An empty name (login, a picker with nobody
    // chosen) keeps the previous character in scope instead of the defaults.
    val context = LocalContext.current
    val phone = LocalConfiguration.current.smallestScreenWidthDp < 600
    val preferences = remember { CharacterPreferences(context) }
    val lastScope = remember { arrayOfNulls<String>(1) }
    val named = state.character?.trim()?.takeIf { it.isNotEmpty() }
    val scope = named ?: lastScope[0]
    SideEffect { if (named != null) lastScope[0] = named }
    // A server copy adopted for this character (iOS PR #189) reloads the switches.
    val appliedPrefs by session.prefsSync.applied.collectAsStateWithLifecycle()
    val appliedHere = appliedPrefs.serial.takeIf { appliedPrefs.characterKey == scope?.trim()?.lowercase() }
    var settings by remember(scope?.lowercase(), phone, appliedHere) { mutableStateOf(preferences.load(scope, phone)) }
    val onSettingChange: (PlaySwitch, Boolean) -> Unit = { switch, value ->
        settings = preferences.set(scope, settings, switch, value)
        session.prefsSync.noteSettingsEdited(scope)
    }

    NotificationPermissionRequest(signedIn = state.signedIn)

    val pendingRaid = state.pendingRaidLaunch
    LaunchedEffect(pendingRaid) {
        val launch = pendingRaid ?: return@LaunchedEffect
        session.consumePendingRaidLaunch()
        context.startActivity(RaidActivity.liveIntent(context, launch))
    }

    // Launch cover only (iOS PR #183): session restore already started in
    // MainActivity and is not gated on it. MainActivity passes true only on a
    // cold launch of the process, so returning from the background, tapping
    // the launcher icon again, or rotating never shows it again.
    var showSplash by rememberSaveable { mutableStateOf(showLaunchSplash) }
    LaunchedEffect(Unit) {
        if (showSplash) {
            delay(LAUNCH_SPLASH_MS)
            showSplash = false
        }
    }
    LaunchedEffect(showSplash) { onLightSystemBars(showSplash) }

    NilgiriImTheme(matrix = settings.matrixMode) {
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = MaterialTheme.colorScheme.background,
        ) {
            when (state.screen) {
                Screen.Login -> LoginScreen(state = state, session = session)
                Screen.Create -> CharacterCreateScreen(state = state, session = session)
                Screen.Transcript -> TranscriptScreen(
                    state = state,
                    session = session,
                    settings = settings,
                    onSettingChange = onSettingChange,
                    launchSplashVisible = showSplash,
                )
            }
        }

        AnimatedVisibility(
            visible = showSplash,
            enter = EnterTransition.None,
            exit = fadeOut(tween(LAUNCH_SPLASH_FADE_MS, easing = LinearOutSlowInEasing)),
        ) {
            LaunchSplash()
        }

        val notice = state.notice
        if (notice != null) {
            AlertDialog(
                onDismissRequest = { session.dismissNotice() },
                title = { Text("Character deleted") },
                text = { Text(notice) },
                confirmButton = {
                    TextButton(onClick = { session.dismissNotice() }) { Text("OK") }
                },
            )
        }

        // iOS PR #220: version notice after login or creation. OK only.
        val updateMessage = state.updateMessage
        if (updateMessage != null) {
            AlertDialog(
                onDismissRequest = { session.acknowledgeUpdateMessage() },
                title = { Text(updateMessage) },
                confirmButton = {
                    TextButton(onClick = { session.acknowledgeUpdateMessage() }) { Text("OK") }
                },
            )
        }

        val outage = state.outage
        if (outage != null) {
            AlertDialog(
                onDismissRequest = { session.acknowledgeOutage() },
                title = { Text(outage.message) },
                confirmButton = {
                    TextButton(onClick = { session.retryOutage() }) { Text("Retry") }
                },
                dismissButton = {
                    TextButton(onClick = { session.acknowledgeOutage() }) { Text("OK") }
                },
            )
        }
    }
}

/**
 * Asks for POST_NOTIFICATIONS (Android 13+) the first time someone is
 * signed in, like iOS asking after login. Asked once per install: after a
 * denial the app does not ask again; the system settings can turn it on.
 */
@Composable
private fun NotificationPermissionRequest(signedIn: Boolean) {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
    val context = LocalContext.current
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    LaunchedEffect(signedIn) {
        if (!signedIn || !PushNotifications.needsPermission(context)) return@LaunchedEffect
        val prefs = context.getSharedPreferences(PERMISSION_PREFS, Context.MODE_PRIVATE)
        if (prefs.getBoolean(PERMISSION_ASKED_KEY, false)) return@LaunchedEffect
        prefs.edit().putBoolean(PERMISSION_ASKED_KEY, true).apply()
        launcher.launch(Manifest.permission.POST_NOTIFICATIONS)
    }
}

private const val PERMISSION_PREFS = "net.nilgiri.imclient.push"
private const val PERMISSION_ASKED_KEY = "im.notificationPermissionAsked"
