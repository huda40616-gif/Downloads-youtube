package com.example

import android.app.DownloadManager
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import com.example.ui.components.Ter
import com.example.ui.components.TerBackground
import com.example.ui.components.TerLogo
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.example.model.TermuxLaunchResult
import com.example.termux.TermuxRunner
import com.example.ui.MainViewModel
import com.example.ui.screens.HomeScreen
import com.example.ui.screens.OutputScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.theme.TermuxTubeTheme

private const val ROUTE_HOME = "home"
private const val ROUTE_SETTINGS = "settings"
private const val ROUTE_OUTPUT = "output"

private data class NavDestination(
  val route: String,
  val labelRes: Int,
  val selectedIcon: ImageVector,
  val unselectedIcon: ImageVector,
  val testTag: String,
)

private val TopDestinations =
  listOf(
    NavDestination(
      route = ROUTE_HOME,
      labelRes = R.string.nav_home,
      selectedIcon = Icons.Rounded.Home,
      unselectedIcon = Icons.Outlined.Home,
      testTag = "nav_home",
    ),
    NavDestination(
      route = ROUTE_SETTINGS,
      labelRes = R.string.nav_settings,
      selectedIcon = Icons.Rounded.Settings,
      unselectedIcon = Icons.Outlined.Settings,
      testTag = "nav_settings",
    ),
    NavDestination(
      route = ROUTE_OUTPUT,
      labelRes = R.string.nav_output,
      selectedIcon = Icons.Rounded.Folder,
      unselectedIcon = Icons.Outlined.Folder,
      testTag = "nav_output",
    ),
  )

class MainActivity : ComponentActivity() {
  private val viewModel: MainViewModel by viewModels()

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    enableEdgeToEdge(
      statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
      navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
    )
    handleShareIntent(intent)
    setContent {
      TermuxTubeTheme {
        TermuxTubeApp(viewModel = viewModel)
      }
    }
  }

  override fun onNewIntent(intent: Intent) {
    super.onNewIntent(intent)
    setIntent(intent)
    handleShareIntent(intent)
  }

  override fun onResume() {
    super.onResume()
    viewModel.refreshTermuxStatus()
  }

  private fun handleShareIntent(intent: Intent?) {
    if (intent?.action == Intent.ACTION_SEND && intent.type == "text/plain") {
      val sharedText = intent.getStringExtra(Intent.EXTRA_TEXT).orEmpty()
      if (sharedText.isNotBlank()) {
        viewModel.onSharedTextReceived(sharedText)
      }
    }
  }
}

@Composable
private fun TermuxTubeApp(viewModel: MainViewModel) {
  val context = LocalContext.current
  val clipboard = LocalClipboardManager.current
  val navController = rememberNavController()
  val snackbarHostState = remember { SnackbarHostState() }

  val homeState by viewModel.homeState.collectAsStateWithLifecycle()
  val settings by viewModel.settings.collectAsStateWithLifecycle()
  val jobHistory by viewModel.jobHistory.collectAsStateWithLifecycle()
  val metadata by viewModel.metadata.collectAsStateWithLifecycle()
  val modelCheckState by viewModel.modelCheckState.collectAsStateWithLifecycle()
  val aiShared by viewModel.aiShared.collectAsStateWithLifecycle()

  val permissionLauncher =
    rememberLauncherForActivityResult(
      contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
      viewModel.refreshTermuxStatus()
      if (granted) {
        viewModel.notifyMessage("Izin Termux RUN_COMMAND aktif.")
      } else {
        viewModel.notifyMessage("Izin RUN_COMMAND ditolak. Buka Info Aplikasi untuk mengaktifkan.")
      }
    }

  var showTermuxMissingDialog by remember { mutableStateOf(false) }

  LaunchedEffect(homeState.lastResult) {
    val result = homeState.lastResult
    if (result is TermuxLaunchResult.Error && result.requiresTermuxInstall) {
      showTermuxMissingDialog = true
    }
  }

  val openFDroid: () -> Unit = {
    if (!TermuxRunner.openFDroidTermux(context)) {
      viewModel.notifyMessage("Tidak dapat membuka browser. Kunjungi f-droid.org/packages/com.termux/")
    }
  }

  if (showTermuxMissingDialog) {
    AlertDialog(
      onDismissRequest = { showTermuxMissingDialog = false },
      containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
      title = { Text("Termux Belum Terpasang") },
      text = {
        Text(
          "TermuxTube membutuhkan aplikasi Termux versi F-Droid (com.termux). Di sanalah transkrip Arab diambil, diterjemahkan jadi subtitle Indonesia, lalu digabungkan ke filmnya."
        )
      },
      confirmButton = {
        Button(
          onClick = {
            showTermuxMissingDialog = false
            openFDroid()
          },
          colors =
            ButtonDefaults.buttonColors(
              containerColor = MaterialTheme.colorScheme.primary,
              contentColor = MaterialTheme.colorScheme.onPrimary,
            ),
          modifier = Modifier.testTag("dialog_open_fdroid_button"),
        ) {
          Text(stringResource(id = R.string.action_install_fdroid))
        }
      },
      dismissButton = {
        TextButton(onClick = { showTermuxMissingDialog = false }) {
          Text("Tutup")
        }
      },
    )
  }

  LaunchedEffect(Unit) {
    viewModel.snackbarMessage.collect { msg ->
      snackbarHostState.showSnackbar(msg)
    }
  }

  val navBackStackEntry by navController.currentBackStackEntryAsState()
  val currentRoute = navBackStackEntry?.destination?.route ?: ROUTE_HOME

  val navigateTo: (String) -> Unit = { route ->
    navController.navigate(route) {
      popUpTo(navController.graph.findStartDestination().id) { saveState = true }
      launchSingleTop = true
      restoreState = true
    }
  }

  val copyText: (String, String) -> Unit = { text, toast ->
    clipboard.setText(AnnotatedString(text))
    viewModel.notifyMessage(toast)
  }

  BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
    // Tab A9+ 5G: landscape rel kiri ramping, portrait navigasi bawah
    // mengambang. Lebar saja tidak cukup, karena portrait tablet pun lebar.
    val useRail = maxWidth > maxHeight && maxWidth >= 700.dp
    TerBackground()

    Scaffold(
      containerColor = Color.Transparent,
      contentWindowInsets = WindowInsets.safeDrawing,
      snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
      bottomBar = {
        if (!useRail) {
          Box(Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.navigationBars)
                .padding(horizontal = 20.dp, vertical = 12.dp),
              contentAlignment = Alignment.Center) {
            Row(
              Modifier.widthIn(max = 520.dp).fillMaxWidth()
                .clip(RoundedCornerShape(32.dp)).background(Ter.Card)
                .border(1.dp, Ter.Border, RoundedCornerShape(32.dp)).padding(6.dp),
              horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
              TopDestinations.forEach { dest ->
                val selected = currentRoute == dest.route
                Column(
                  Modifier.weight(1f).heightIn(min = 64.dp).clip(RoundedCornerShape(26.dp))
                    .then(if (selected) Modifier.background(Ter.Gradient) else Modifier)
                    .clickable { navigateTo(dest.route) }.testTag(dest.testTag)
                    .padding(vertical = 8.dp),
                  horizontalAlignment = Alignment.CenterHorizontally,
                  verticalArrangement = Arrangement.Center,
                ) {
                  Icon(if (selected) dest.selectedIcon else dest.unselectedIcon,
                    contentDescription = stringResource(id = dest.labelRes),
                    tint = if (selected) Ter.OnGradient else Ter.Muted)
                  Text(stringResource(id = dest.labelRes),
                    style = MaterialTheme.typography.labelMedium,
                    color = if (selected) Ter.OnGradient else Ter.Muted)
                }
              }
            }
          }
        }
      },
    ) { innerPadding ->
      Row(modifier = Modifier.fillMaxSize()) {
        if (useRail) {
          NavigationRail(
            containerColor = Ter.Card,
            modifier = Modifier.windowInsetsPadding(WindowInsets.safeDrawing),
            header = { TerLogo(Modifier.size(56.dp).padding(vertical = 4.dp)) },
          ) {
            TopDestinations.forEach { dest ->
              val selected = currentRoute == dest.route
              NavigationRailItem(
                selected = selected,
                onClick = { navigateTo(dest.route) },
                icon = {
                  Icon(
                    imageVector = if (selected) dest.selectedIcon else dest.unselectedIcon,
                    contentDescription = stringResource(id = dest.labelRes),
                  )
                },
                label = { Text(text = stringResource(id = dest.labelRes)) },
                colors =
                  NavigationRailItemDefaults.colors(
                    selectedIconColor = Ter.OnGradient,
                    selectedTextColor = Ter.Lime,
                    indicatorColor = Ter.Lime,
                    unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant,
                  ),
                modifier = Modifier.testTag(dest.testTag),
              )
            }
          }
        }

        Box(modifier = Modifier.weight(1f).fillMaxSize()) {
          NavHost(
            navController = navController,
            startDestination = ROUTE_HOME,
            modifier = Modifier.fillMaxSize(),
          ) {
            composable(ROUTE_HOME) {
              HomeScreen(
                state = homeState,
                settings = settings,
                metadata = metadata,
                onUrlChange = viewModel::onUrlChange,
                onPasteUrl = viewModel::onPasteUrl,
                onClearUrl = viewModel::clearUrl,
                onSelectMode = viewModel::selectMode,
                aiShared = aiShared,
                onReadAiSwitch = viewModel::readAiSwitch,
                onOpenTerIntegrasi = viewModel::openTerIntegrasi,
                onSelectSubLang = viewModel::selectSubLang,
                onSelectSubtitleStyle = viewModel::selectSubtitleStyle,
                onSelectOutputMode = viewModel::selectOutputMode,
                onSelectMaxHeight = viewModel::selectMaxHeight,
                onDismissActiveJob = viewModel::dismissActiveJob,
                onToggleSafeGuides = viewModel::toggleSafeAreaGuides,
                onToggleBackground = viewModel::toggleRunInBackground,
                onToggleMetadata = viewModel::toggleWantMetadata,
                onMoveToSd = viewModel::moveResultToSd,
                onSelectMetadataTitle = viewModel::selectMetadataTitle,
                onRegenerateMetadata = viewModel::regenerateMetadata,
                onResendMetadata = viewModel::resendMetadata,
                onDismissMetadataFailure = viewModel::dismissMetadataFailure,
                onNotice = viewModel::notifyMessage,
                onStartProcess = viewModel::startAutomation,
                onSetupDependencies = viewModel::runSetupDependencies,
                onDeployScripts = viewModel::deployBackendScripts,
                onRequestTermuxPermission = {
                  permissionLauncher.launch(TermuxRunner.PERMISSION_RUN_COMMAND)
                },
                onOpenFDroid = openFDroid,
                onOpenSettings = { navigateTo(ROUTE_SETTINGS) },
                onCopyText = copyText,
                jobHistory = jobHistory,
                contentPadding = innerPadding,
              )
            }

            composable(ROUTE_SETTINGS) {
              SettingsScreen(
                settings = settings,
                termuxStatus = homeState.termuxStatus,
                onSaveSettings = viewModel::saveSettings,
                onSaveAndSyncBashrc = viewModel::saveAndSyncToBashrc,
                onCheckFont = viewModel::checkSubtitleFont,
                modelCheckState = modelCheckState,
                onCheckGeminiModels = viewModel::checkGeminiModels,
                aiShared = aiShared,
                onReadAiSwitch = viewModel::readAiSwitch,
                onOpenTerIntegrasi = viewModel::openTerIntegrasi,
                onSaveGeminiModel = viewModel::saveGeminiModel,
                onRequestPermission = {
                  permissionLauncher.launch(TermuxRunner.PERMISSION_RUN_COMMAND)
                },
                onOpenAppInfo = { TermuxRunner.openAppSettings(context) },
                onOpenTermux = {
                  if (!TermuxRunner.openTermuxApp(context)) {
                    viewModel.notifyMessage("Aplikasi Termux belum terpasang.")
                  }
                },
                onCopyText = copyText,
                contentPadding = innerPadding,
              )
            }

            composable(ROUTE_OUTPUT) {
              OutputScreen(
                jobHistory = jobHistory,
                onOpenDownloads = {
                  try {
                    val intent =
                      Intent(DownloadManager.ACTION_VIEW_DOWNLOADS).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                      }
                    context.startActivity(intent)
                  } catch (_: Exception) {
                    viewModel.notifyMessage("Tidak ada aplikasi manajer file untuk membuka Download.")
                  }
                },
                onCleanTempFolder = viewModel::cleanTempFolder,
                onMoveToSd = viewModel::moveResultToSd,
                onResendResult = { record -> viewModel.resendResult(record); navigateTo(ROUTE_HOME) },
                onDeployScripts = viewModel::deployBackendScripts,
                onRerunJob = { record ->
                  viewModel.rerunJob(record)
                  navigateTo(ROUTE_HOME)
                },
                onClearHistory = viewModel::clearJobHistory,
                onCopyText = copyText,
                contentPadding = innerPadding,
              )
            }
          }
        }
      }
    }
  }
}
