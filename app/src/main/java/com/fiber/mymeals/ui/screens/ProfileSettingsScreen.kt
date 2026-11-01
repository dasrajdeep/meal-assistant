package com.fiber.mymeals.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import coil.compose.AsyncImage
import com.fiber.mymeals.ui.viewmodel.AuthState
import com.fiber.mymeals.ui.viewmodel.AuthViewModel
import com.fiber.mymeals.ui.viewmodel.MealHealthViewModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProfileSettingsScreen(
    authViewModel: AuthViewModel,
    mealHealthViewModel: MealHealthViewModel,
    modifier: Modifier = Modifier
) {
    val authState by authViewModel.authState.collectAsState()
    val profile by mealHealthViewModel.profile.collectAsState()
    val context = LocalContext.current

    LaunchedEffect(Unit) {
        mealHealthViewModel.refresh()
    }

    var selectedGoal by remember { mutableStateOf(profile?.primaryGoal ?: "Low Sugar Diet") }
    var nativeCuisine by remember { mutableStateOf(profile?.nativeCuisine ?: "") }
    var stapleFoods by remember { mutableStateOf(profile?.stapleFoods ?: "") }
    var breakfastPreferences by remember { mutableStateOf(profile?.breakfastPreferences ?: "") }
    var typicalIngredients by remember { mutableStateOf(profile?.typicalIngredients ?: "") }
    var preferredRecipeSources by remember { mutableStateOf(profile?.preferredRecipeSources ?: "") }
    var customNotes by remember { mutableStateOf(profile?.customNotes ?: "") }
    var dailyCalories by remember { mutableStateOf(profile?.dailyCalorieTarget?.toString() ?: "2200") }
    var venueSearchArea by remember { mutableStateOf(profile?.venueSearchArea ?: "") }

    LaunchedEffect(profile) {
        profile?.let {
            selectedGoal = it.primaryGoal
            nativeCuisine = it.nativeCuisine
            stapleFoods = it.stapleFoods
            breakfastPreferences = it.breakfastPreferences
            typicalIngredients = it.typicalIngredients
            preferredRecipeSources = it.preferredRecipeSources
            customNotes = it.customNotes
            dailyCalories = it.dailyCalorieTarget?.toString() ?: "2200"
            venueSearchArea = it.venueSearchArea
        }
    }

    val availableGoals = listOf(
        "Low Sugar Diet",
        "Gain Weight",
        "Weight Loss",
        "High Protein / Muscle",
        "Keto / Low Carb",
        "Heart Healthy / Low Sodium"
    )

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = "Profile & Health Goals",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold
                    )
                }
            )
        },
        modifier = modifier
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .imePadding(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 120.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // Google Sign-In Card
            item {
                Card(
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (authState.isSignedIn && !authState.userPhotoUrl.isNullOrBlank()) {
                                AsyncImage(
                                    model = authState.userPhotoUrl,
                                    contentDescription = "Profile Picture",
                                    modifier = Modifier
                                        .size(44.dp)
                                        .clip(CircleShape),
                                    contentScale = ContentScale.Crop
                                )
                            } else {
                                Icon(
                                    imageVector = Icons.Default.AccountCircle,
                                    contentDescription = null,
                                    modifier = Modifier.size(44.dp),
                                    tint = MaterialTheme.colorScheme.primary
                                )
                            }
                            Spacer(modifier = Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = if (authState.isSignedIn) (authState.userName ?: "Signed In") else "Google Account",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = if (authState.isSignedIn) (authState.userEmail ?: "") else "Sign in to sync your account across devices",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }

                        Spacer(modifier = Modifier.height(12.dp))
                        if (!authState.isSignedIn) {
                            Button(
                                onClick = { authViewModel.signInWithGoogle(context) },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text("Sign In with Google")
                            }
                        } else {
                            OutlinedButton(
                                onClick = { authViewModel.signOut() },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text("Sign Out")
                            }
                        }
                    }
                }
            }

            // Developer / Backend Debug Server Settings Card
            item {
                var debugUrlInput by remember {
                    mutableStateOf(com.fiber.mymeals.data.remote.BackendApiService.customDebugUrl ?: "")
                }
                var debugUrlSavedMessage by remember { mutableStateOf<String?>(null) }

                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Default.Sync,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = "Backend Debug Server URL",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold
                            )
                        }

                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = "Connects directly across your local Wi-Fi network to your host computer (http://10.0.0.5:8001).",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )

                        Spacer(modifier = Modifier.height(10.dp))
                        OutlinedTextField(
                            value = debugUrlInput,
                            onValueChange = {
                                debugUrlInput = it
                                debugUrlSavedMessage = null
                            },
                            label = { Text("Server URL") },
                            placeholder = { Text("http://10.0.0.5:8001") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )

                        debugUrlSavedMessage?.let { msg ->
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = msg,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary,
                                fontWeight = FontWeight.Medium
                            )
                        }

                        Spacer(modifier = Modifier.height(10.dp))
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Button(
                                onClick = {
                                    com.fiber.mymeals.data.remote.BackendApiService.setDebugBaseUrl(debugUrlInput)
                                    debugUrlSavedMessage = if (debugUrlInput.isNotBlank()) "Set server URL: $debugUrlInput" else "Using http://10.0.0.5:8001"
                                    authViewModel.syncNow()
                                },
                                modifier = Modifier.weight(1f)
                            ) {
                                Text("Apply")
                            }

                            OutlinedButton(
                                onClick = {
                                    debugUrlInput = "http://10.0.0.5:8001"
                                    com.fiber.mymeals.data.remote.BackendApiService.setDebugBaseUrl(debugUrlInput)
                                    debugUrlSavedMessage = "Reset to http://10.0.0.5:8001"
                                    authViewModel.syncNow()
                                },
                                modifier = Modifier.weight(1f)
                            ) {
                                Text("Reset")
                            }
                        }
                    }
                }
            }

            // Dietary & Health Goals Configuration
            item {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text(
                            text = "Primary Health & Diet Goal",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(modifier = Modifier.height(8.dp))

                        LazyRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            items(availableGoals) { goal ->
                                FilterChip(
                                    selected = selectedGoal == goal,
                                    onClick = { selectedGoal = goal },
                                    label = { Text(goal, style = MaterialTheme.typography.labelSmall) }
                                )
                            }
                        }

                        Spacer(modifier = Modifier.height(14.dp))
                        Text(
                            text = "Culinary Background & Food Staples",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "These ensure generated meals feel culturally familiar, comforting, and use ingredients you actually keep at home.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )

                        Spacer(modifier = Modifier.height(10.dp))
                        OutlinedTextField(
                            value = nativeCuisine,
                            onValueChange = { nativeCuisine = it },
                            label = { Text("Native / Preferred Cuisine") },
                            placeholder = { Text("e.g. South Indian, Mediterranean, Mexican, East Asian") },
                            modifier = Modifier.fillMaxWidth()
                        )

                        Spacer(modifier = Modifier.height(10.dp))
                        OutlinedTextField(
                            value = stapleFoods,
                            onValueChange = { stapleFoods = it },
                            label = { Text("Favorite Staple Foods") },
                            placeholder = { Text("e.g. Rice, Lentils, Sourdough, Oats, Quinoa, Tofu") },
                            modifier = Modifier.fillMaxWidth()
                        )

                        Spacer(modifier = Modifier.height(10.dp))
                        OutlinedTextField(
                            value = typicalIngredients,
                            onValueChange = { typicalIngredients = it },
                            label = { Text("Typical Ingredients & Seasonings") },
                            placeholder = { Text("e.g. Olive oil, Garlic, Ginger, Mustard seeds, Ghee, Avocado") },
                            modifier = Modifier.fillMaxWidth()
                        )

                        Spacer(modifier = Modifier.height(14.dp))
                        OutlinedTextField(
                            value = venueSearchArea,
                            onValueChange = { venueSearchArea = it },
                            label = { Text("Eating-out search area") },
                            placeholder = { Text("City or ZIP code") },
                            supportingText = { Text("Used to find nearby restaurant alternatives; device location is not accessed.") },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true
                        )

                        Spacer(modifier = Modifier.height(14.dp))
                        OutlinedTextField(
                            value = dailyCalories,
                            onValueChange = { dailyCalories = it },
                            label = { Text("Daily Calorie Target") },
                            placeholder = { Text("e.g. 2400") },
                            modifier = Modifier.fillMaxWidth()
                        )

                        Spacer(modifier = Modifier.height(12.dp))
                        OutlinedTextField(
                            value = customNotes,
                            onValueChange = { customNotes = it },
                            label = { Text("Additional Notes & Dietary Preferences") },
                            placeholder = { Text("e.g. Low sodium, prefer batch-cooking for dinners, avoid nightshades") },
                            modifier = Modifier.fillMaxWidth(),
                            minLines = 3
                        )

                        Spacer(modifier = Modifier.height(16.dp))
                        Button(
                            onClick = {
                                mealHealthViewModel.updateProfile(
                                    primaryGoal = selectedGoal,
                                    nativeCuisine = nativeCuisine.trim(),
                                    stapleFoods = stapleFoods.trim(),
                                    breakfastPreferences = breakfastPreferences.trim(),
                                    typicalIngredients = typicalIngredients.trim(),
                                    preferredRecipeSources = preferredRecipeSources.trim(),
                                    customNotes = customNotes.trim(),
                                    dailyCalories = dailyCalories.toIntOrNull(),
                                    venueSearchArea = venueSearchArea
                                )
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("Save Preferences")
                        }
                    }
                }
            }

            item {
                Spacer(modifier = Modifier.height(60.dp))
            }
        }
    }
}
