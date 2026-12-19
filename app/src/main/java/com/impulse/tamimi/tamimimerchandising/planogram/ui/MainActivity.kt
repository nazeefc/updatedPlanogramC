package com.impulse.tamimi.tamimimerchandising.planogram.ui

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.Composable
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.impulse.tamimi.tamimimerchandising.planogram.ui.detail.DisplayDetailScreen
import com.impulse.tamimi.tamimimerchandising.planogram.ui.displays.DisplayListScreen
import com.impulse.tamimi.tamimimerchandising.planogram.ui.result.ComparisonResultScreen
import com.impulse.tamimi.tamimimerchandising.planogram.ui.theme.PlanogramTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContent {
            PlanogramTheme {
                PlanogramApp()
            }
        }
    }
}

private object Routes {
    const val DISPLAYS = "displays"
    const val DISPLAY_DETAIL = "displays/{displayId}"
    const val COMPARISON_RESULT = "displays/{displayId}/result"
    fun displayDetail(displayId: String) = "displays/$displayId"
    fun comparisonResult(displayId: String) = "displays/$displayId/result"
}

@Composable
private fun PlanogramApp() {
    val navController = rememberNavController()
    NavHost(navController = navController, startDestination = Routes.DISPLAYS) {
        composable(Routes.DISPLAYS) {
            DisplayListScreen(
                onDisplayClick = { id -> navController.navigate(Routes.displayDetail(id)) }
            )
        }
        composable(
            route = Routes.DISPLAY_DETAIL,
            arguments = listOf(navArgument("displayId") { type = NavType.StringType })
        ) {
            DisplayDetailScreen(
                onBack = { navController.popBackStack() },
                onCompare = { id -> navController.navigate(Routes.comparisonResult(id)) }
            )
        }
        composable(
            route = Routes.COMPARISON_RESULT,
            arguments = listOf(navArgument("displayId") { type = NavType.StringType })
        ) {
            ComparisonResultScreen(onBack = { navController.popBackStack() })
        }
    }
}
