package com.fiber.mymeals

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Inventory2
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.RestaurantMenu
import androidx.compose.material.icons.filled.ShoppingCart
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import com.fiber.mymeals.data.model.MealRecord
import com.fiber.mymeals.ui.screens.GroceryListScreen
import com.fiber.mymeals.ui.screens.HealthTrackerScreen
import com.fiber.mymeals.ui.screens.LogMealScreen
import com.fiber.mymeals.ui.screens.ProfileSettingsScreen
import com.fiber.mymeals.ui.screens.PantryScreen
import com.fiber.mymeals.ui.screens.MealIdeaScreen
import com.fiber.mymeals.ui.theme.MyMealsTheme
import com.fiber.mymeals.ui.viewmodel.AuthViewModel
import com.fiber.mymeals.ui.viewmodel.MealHealthViewModel
import com.fiber.mymeals.ui.viewmodel.PlanViewModel
import com.fiber.mymeals.ui.viewmodel.PantryViewModel

enum class NavDestination(val label: String, val icon: ImageVector) {
    WEEKLY_PLAN("Ideas", Icons.Default.DateRange),
    GROCERY("Grocery", Icons.Default.ShoppingCart),
    PANTRY("Pantry", Icons.Default.Inventory2),
    LOG_MEAL("Meals", Icons.Default.RestaurantMenu),
    HEALTH("Health", Icons.Default.Favorite),
    PROFILE("Persona", Icons.Default.Person)
}

class MainActivity : ComponentActivity() {

    private val planViewModel: PlanViewModel by viewModels()
    private val pantryViewModel: PantryViewModel by viewModels()
    private val mealHealthViewModel: MealHealthViewModel by viewModels()
    private val authViewModel: AuthViewModel by viewModels()

    override fun onResume() {
        super.onResume()
        planViewModel.refreshIfNewWeek()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            MyMealsTheme {
                val authState by authViewModel.authState.collectAsState()
                val purchaseRevision by planViewModel.purchaseRevision.collectAsState()
                var currentDestination by remember { mutableStateOf(NavDestination.WEEKLY_PLAN) }
                var mealToTrackHealth by remember { mutableStateOf<MealRecord?>(null) }

                LaunchedEffect(purchaseRevision) {
                    if (purchaseRevision > 0) pantryViewModel.refresh()
                }

                LaunchedEffect(authState.idToken, authState.isSignedIn) {
                    if (!authState.isSignedIn) mealHealthViewModel.clearPersona()
                    val token = if (authState.isSignedIn) authState.idToken else null
                    planViewModel.updateGoogleIdToken(token)
                    pantryViewModel.updateIdToken(if (authState.isSignedIn) authState.idToken else null)
                    if (token != null) {
                        mealHealthViewModel.refresh(token)
                    }
                }

                if (!authState.isSignedIn) {
                    com.fiber.mymeals.ui.screens.SignInScreen(
                        authViewModel = authViewModel
                    )
                } else {
                    Scaffold(
                        modifier = Modifier.fillMaxSize(),
                        bottomBar = {
                            NavigationBar {
                                NavDestination.entries.forEach { destination ->
                                    NavigationBarItem(
                                        selected = currentDestination == destination,
                                        onClick = { currentDestination = destination },
                                        icon = { Icon(destination.icon, contentDescription = destination.label) },
                                        label = { Text(destination.label) }
                                    )
                                }
                            }
                        }
                    ) { innerPadding ->
                    when (currentDestination) {
                        NavDestination.WEEKLY_PLAN -> {
                            MealIdeaScreen(
                                viewModel = planViewModel,
                                mealViewModel = mealHealthViewModel,
                                onPantry = { currentDestination = NavDestination.PANTRY },
                                onGroceries = { currentDestination = NavDestination.GROCERY },
                                modifier = Modifier.padding(innerPadding)
                            )
                        }
                        NavDestination.GROCERY -> {
                            GroceryListScreen(
                                viewModel = planViewModel,
                                onMealsPlanned = { currentDestination = NavDestination.WEEKLY_PLAN },
                                modifier = Modifier.padding(innerPadding)
                            )
                        }
                        NavDestination.PANTRY -> {
                            PantryScreen(
                                viewModel = pantryViewModel,
                                modifier = Modifier.padding(innerPadding)
                            )
                        }
                        NavDestination.LOG_MEAL -> {
                            LogMealScreen(
                                viewModel = mealHealthViewModel,
                                onLogHealthForMeal = { meal ->
                                    mealToTrackHealth = meal
                                    currentDestination = NavDestination.HEALTH
                                },
                                modifier = Modifier.padding(innerPadding)
                            )
                        }
                        NavDestination.HEALTH -> {
                            HealthTrackerScreen(
                                viewModel = mealHealthViewModel,
                                preselectedMeal = mealToTrackHealth,
                                onClearPreselectedMeal = { mealToTrackHealth = null },
                                modifier = Modifier.padding(innerPadding)
                            )
                        }
                        NavDestination.PROFILE -> {
                            ProfileSettingsScreen(
                                authViewModel = authViewModel,
                                mealHealthViewModel = mealHealthViewModel,
                                modifier = Modifier.padding(innerPadding)
                            )
                        }
                    }
                }
            }
        }
    }
}
}
