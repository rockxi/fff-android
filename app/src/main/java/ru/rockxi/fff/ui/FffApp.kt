package ru.rockxi.fff.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.*
import androidx.compose.animation.core.Animatable
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.unit.dp
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.animation.core.LinearEasing
import kotlin.math.abs
import kotlin.math.roundToInt
import androidx.compose.animation.core.tween
import androidx.compose.ui.Modifier
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import ru.rockxi.fff.navigation.Destination
import ru.rockxi.fff.ui.finance.FinanceScreen
import ru.rockxi.fff.ui.harness.HarnessScreen
import ru.rockxi.fff.ui.remote.RemoteScreen
import ru.rockxi.fff.data.gym.GymDatabase
import ru.rockxi.fff.data.gym.GymRepository
import ru.rockxi.fff.ui.gym.GymScreen
import ru.rockxi.fff.ui.gym.GymViewModel
import ru.rockxi.fff.ui.gym.RepositoryGymStore
import ru.rockxi.fff.data.calories.CalorieDatabase
import ru.rockxi.fff.data.calories.CalorieRepository
import ru.rockxi.fff.ui.calories.CalorieScreen
import ru.rockxi.fff.ui.calories.CalorieViewModel
import ru.rockxi.fff.ui.calories.RepositoryCalorieStore

@Composable
fun FffApp() {
    val navController = rememberNavController()
    val context = LocalContext.current
    var origin by remember { mutableStateOf<Offset?>(null) }
    var dockX by rememberSaveable { mutableFloatStateOf(0f) }
    var dockY by rememberSaveable { mutableFloatStateOf(0f) }
    var closing by remember { mutableStateOf(false) }
    var awaitingLauncher by remember { mutableStateOf(false) }
    var progress by remember { mutableStateOf(Animatable(1f)) }
    val close: () -> Unit = {
        if (!closing) {
            origin = Offset(dockX, dockY)
            closing = true
        }
    }
    val layer = rememberGraphicsLayer()
    LaunchedEffect(origin, closing) {
        if (origin != null) {
            val target = if (closing) 0f else 1f
            val duration = (500 * abs(target - progress.value)).roundToInt()
            progress.animateTo(target, tween(duration, easing = LinearEasing))
            if (closing) {
                awaitingLauncher = navController.popBackStack()
            }
            if (!awaitingLauncher) {
                origin = null
                closing = false
            }
        }
    }
    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        if (origin != null) LauncherScreen { _, _ -> }
        NavHost(navController = navController, startDestination = Destination.Launcher.route,
            modifier = Modifier.drawWithContent {
                // Keep the dock visible while Navigation retires the outgoing frame.
                if (awaitingLauncher) return@drawWithContent
                val anchor = origin
                if (anchor == null) { drawContent(); return@drawWithContent }
                layer.record { this@drawWithContent.drawContent() }
                val p = progress.value
                val icon = 32.dp.toPx()
                val extent = genieExtent(p, 0)
                val height = icon + (size.height - icon) * extent
                val top = (anchor.y - icon / 2) * (1 - extent)
                // Warp horizontal texture strips, rotating the demo's funnel toward the dock.
                for (i in 0 until 96) {
                    val u = (i + .5f) / 96f
                    val spread = genieSpread(p, u).coerceIn(0f, 1f)
                    val width = icon + (size.width - icon) * spread
                    val left = (anchor.x - icon / 2) * (1 - spread)
                    clipRect(left, top + height * i / 96, left + width, top + height * (i + 1) / 96) {
                        translate(left, top) {
                            scale(width / size.width, height / size.height, Offset.Zero) { drawLayer(layer) }
                        }
                    }
                }
            },
            enterTransition = { EnterTransition.None }, exitTransition = { ExitTransition.None },
            popEnterTransition = { EnterTransition.None }, popExitTransition = { ExitTransition.None }) {
            composable(Destination.Launcher.route) {
                val transitionSettled = transition.currentState == androidx.compose.animation.EnterExitState.Visible &&
                    transition.targetState == androidx.compose.animation.EnterExitState.Visible
                LaunchedEffect(awaitingLauncher, transitionSettled) {
                    if (awaitingLauncher && transitionSettled) {
                        awaitingLauncher = false
                        origin = null
                        closing = false
                    }
                }
                LauncherScreen { destination, center ->
                    if (origin == null) {
                        dockX = center.x
                        dockY = center.y
                        progress = Animatable(0f)
                        origin = center
                        navController.navigate(destination.route) { launchSingleTop = true }
                    }
                }
            }
            composable(Destination.Finance.route) {
                BackHandler(onBack = close)
                FinanceScreen(onBack = close)
            }
            composable(Destination.RemoteControl.route) {
                BackHandler(onBack = close)
                RemoteScreen(onBack = close)
            }
            composable(Destination.Harness.route) {
                BackHandler(onBack = close)
                HarnessScreen(onBack = close)
            }
            composable(Destination.Gym.route) {
                BackHandler(onBack = close)
                val model: GymViewModel = viewModel(
                    factory = GymViewModel.factory(
                        RepositoryGymStore(GymRepository(GymDatabase.get(context))),
                    ),
                )
                GymScreen(viewModel = model, onBack = close)
            }
            composable(Destination.Calories.route) {
                BackHandler(onBack = close)
                val model: CalorieViewModel = viewModel(
                    factory = CalorieViewModel.factory(
                        RepositoryCalorieStore(CalorieRepository(CalorieDatabase.get(context))),
                        externalClient = ru.rockxi.fff.data.calories.HttpCalorieCatalogClient(),
                        tokenProvider = { ru.rockxi.fff.data.harness.KeystoreHarnessTokenStore(context).load() },
                    ),
                )
                CalorieScreen(viewModel = model, onBack = close)
            }
        }
    }
}
