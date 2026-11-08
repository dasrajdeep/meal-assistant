package com.fiber.mymeals.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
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
    val persona by mealHealthViewModel.persona.collectAsState()
    val personaError by mealHealthViewModel.personaError.collectAsState()
    val personaLoading by mealHealthViewModel.personaLoading.collectAsState()
    var personaFeedback by remember(authState.idToken) { mutableStateOf("") }
    val context = LocalContext.current

    LaunchedEffect(authState.idToken, authState.isSignedIn) {
        mealHealthViewModel.refreshPersona(if (authState.isSignedIn) authState.idToken else null)
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = "Food Persona",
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

            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    Text("Your food persona", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    if (personaLoading) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    persona?.let { current ->
                        Text("Status: ${current.status}")
                        current.updatedAt?.let { Text("Updated: ${java.text.DateFormat.getDateTimeInstance().format(java.util.Date(it))}", style = MaterialTheme.typography.bodySmall) }
                        current.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                        current.summary?.let { summary ->
                            if (summary.foodPreferences.isNotEmpty()) Text("Food preferences: ${summary.foodPreferences.joinToString("; ")}")
                            if (summary.routines.isNotEmpty()) Text("Routines: ${summary.routines.joinToString("; ")}")
                            if (summary.uncertainHypotheses.isNotEmpty()) Text("Uncertain: ${summary.uncertainHypotheses.joinToString("; ")}")
                            summary.maxGroceryItems?.let { Text("Grocery list size limit: $it") }
                            summary.venueSearchArea?.takeIf { it.isNotBlank() }?.let { Text("Eating-out search area: $it") }
                        }
                    }
                    personaError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                    OutlinedTextField(value = personaFeedback, onValueChange = { personaFeedback = it.take(4000) }, label = { Text("Persona feedback") }, modifier = Modifier.fillMaxWidth())
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { mealHealthViewModel.updatePersona(authState.idToken, personaFeedback.trim()) { personaFeedback = "" } }, enabled = !personaLoading && personaFeedback.isNotBlank()) { Text("Submit feedback") }
                        OutlinedButton(onClick = { mealHealthViewModel.updatePersona(authState.idToken) }, enabled = !personaLoading) { Text("Retry") }
                    }
                }
            }

            item {
                Spacer(modifier = Modifier.height(60.dp))
            }
        }
    }
}
