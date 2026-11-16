package com.abufaisal.nutday.navigation

import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.fillMaxSize
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import com.abufaisal.nutday.ui.about.AboutScreen
import com.abufaisal.nutday.ui.about.LicensesScreen
import com.abufaisal.nutday.ui.capture.CaptureScreen
import com.abufaisal.nutday.ui.editor.EditorScreen
import com.abufaisal.nutday.ui.export.ExportScreen
import com.abufaisal.nutday.ui.export.ResultDestination
import com.abufaisal.nutday.ui.home.HomeScreen
import com.abufaisal.nutday.ui.settings.SettingsScreen
import com.abufaisal.nutday.ui.theme.NutDayTheme
import com.abufaisal.nutday.domain.model.ThemeMode

@Composable
fun NutDayNavHost(modifier: Modifier = Modifier) {
    val navController = rememberNavController()
    NavHost(
        navController = navController,
        startDestination = HomeRoute,
        modifier = modifier.fillMaxSize(),
        enterTransition = { fadeIn(tween(220)) },
        exitTransition = { fadeOut(tween(160)) },
        popEnterTransition = { fadeIn(tween(180)) },
        popExitTransition = { fadeOut(tween(160)) },
    ) {
        composable<HomeRoute> {
            HomeScreen(
                onNewStory = { navController.navigate(CaptureRoute) { launchSingleTop = true } },
                onOpenProject = { navController.navigate(EditorRoute(it)) { launchSingleTop = true } },
                onOpenSettings = { navController.navigate(SettingsRoute) { launchSingleTop = true } },
            )
        }
        composable<CaptureRoute> {
            NutDayTheme(themeMode = ThemeMode.DARK, dynamicColor = false) {
                CaptureScreen(
                    onOpenEditor = { projectId ->
                        navController.navigate(EditorRoute(projectId)) {
                            popUpTo<CaptureRoute> { inclusive = true }
                        }
                    },
                    onClose = { navController.popBackStack() },
                )
            }
        }
        composable<EditorRoute> {
            EditorScreen(
                onBack = { navController.popBackStack() },
                onExport = { projectId ->
                    navController.navigate(ExportRoute(projectId)) { launchSingleTop = true }
                },
            )
        }
        composable<ExportRoute> { backStackEntry ->
            val route = backStackEntry.toRoute<ExportRoute>()
            ExportScreen(
                onOpenResult = { projectId, _ ->
                    navController.navigate(ResultRoute(projectId)) {
                        popUpTo<ExportRoute> { inclusive = true }
                    }
                },
                onBack = { navController.popBackStack() },
            )
        }
        composable<ResultRoute> {
            ResultDestination(
                onBackToEditor = { navController.popBackStack() },
            )
        }
        composable<SettingsRoute> {
            SettingsScreen(
                onBack = { navController.popBackStack() },
                onAbout = { navController.navigate(AboutRoute) { launchSingleTop = true } },
            )
        }
        composable<AboutRoute> {
            AboutScreen(
                onBack = { navController.popBackStack() },
                onLicenses = { navController.navigate(LicensesRoute) { launchSingleTop = true } },
            )
        }
        composable<LicensesRoute> {
            LicensesScreen(onBack = { navController.popBackStack() })
        }
    }
}
