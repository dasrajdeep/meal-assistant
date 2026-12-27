package com.fiber.mymeals.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.fiber.mymeals.data.model.AllergyIntoleranceRecord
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
    val allergies by mealHealthViewModel.allergies.collectAsState()
    var personaFeedback by remember(authState.idToken) { mutableStateOf("") }
    var showManualAllergyDialog by remember { mutableStateOf(false) }
    val context = LocalContext.current

    LaunchedEffect(authState.idToken, authState.isSignedIn) {
        mealHealthViewModel.refreshPersona(if (authState.isSignedIn) authState.idToken else null)
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = "Persona & Settings",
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

            // Food Persona Section within Settings
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = "Food Persona",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.weight(1f)
                            )
                            persona?.let { current ->
                                Surface(
                                    shape = MaterialTheme.shapes.extraSmall,
                                    color = if (current.status == "ready")
                                        MaterialTheme.colorScheme.primaryContainer
                                    else
                                        MaterialTheme.colorScheme.secondaryContainer
                                ) {
                                    Text(
                                        text = current.status.uppercase(),
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = if (current.status == "ready")
                                            MaterialTheme.colorScheme.onPrimaryContainer
                                        else
                                            MaterialTheme.colorScheme.onSecondaryContainer,
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                    )
                                }
                            }
                        }

                        if (personaLoading) {
                            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                        }

                        persona?.let { current ->
                            current.updatedAt?.let {
                                Text(
                                    text = "Generated ${java.text.DateFormat.getDateTimeInstance().format(java.util.Date(it))}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            current.error?.let {
                                Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                            }
                            current.summary?.let { summary ->
                                if (summary.foodPreferences.isNotEmpty()) {
                                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                        Text(
                                            text = "Food Preferences",
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = FontWeight.Bold,
                                            color = MaterialTheme.colorScheme.primary
                                        )
                                        summary.foodPreferences.forEach { prefItem ->
                                            Text(
                                                text = "• $prefItem",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurface
                                            )
                                        }
                                    }
                                }

                                if (summary.routines.isNotEmpty()) {
                                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                        Text(
                                            text = "Routines & Habits",
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = FontWeight.Bold,
                                            color = MaterialTheme.colorScheme.primary
                                        )
                                        summary.routines.forEach { routineItem ->
                                            Text(
                                                text = "• $routineItem",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurface
                                            )
                                        }
                                    }
                                }

                                if (summary.uncertainHypotheses.isNotEmpty()) {
                                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                        Text(
                                            text = "Observations & Inferences",
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = FontWeight.Bold,
                                            color = MaterialTheme.colorScheme.tertiary
                                        )
                                        summary.uncertainHypotheses.forEach { hypothesis ->
                                            Text(
                                                text = "• $hypothesis",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    }
                                }

                                if (summary.maxGroceryItems != null || !summary.venueSearchArea.isNullOrBlank()) {
                                    Row(
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        summary.maxGroceryItems?.let { limit ->
                                            AssistChip(
                                                onClick = {},
                                                label = { Text("Grocery limit: $limit") }
                                            )
                                        }
                                        summary.venueSearchArea?.takeIf { it.isNotBlank() }?.let { area ->
                                            AssistChip(
                                                onClick = {},
                                                label = { Text("Search area: $area") }
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        personaError?.let {
                            Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                        }

                        HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))

                        OutlinedTextField(
                            value = personaFeedback,
                            onValueChange = { personaFeedback = it.take(4000) },
                            label = { Text("Teach your persona") },
                            placeholder = { Text("e.g. Prefer spicy foods, reduce dairy, aim for quick dinners") },
                            modifier = Modifier.fillMaxWidth(),
                            minLines = 2
                        )

                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Button(
                                onClick = {
                                    mealHealthViewModel.updatePersona(authState.idToken, personaFeedback.trim()) {
                                        personaFeedback = ""
                                    }
                                },
                                enabled = !personaLoading && personaFeedback.isNotBlank(),
                                modifier = Modifier.weight(1f)
                            ) {
                                Text("Submit feedback")
                            }

                            OutlinedButton(
                                onClick = { mealHealthViewModel.updatePersona(authState.idToken) },
                                enabled = !personaLoading,
                                modifier = Modifier.weight(0.6f)
                            ) {
                                Text("Refresh")
                            }
                        }
                    }
                }
            }

            // Tracked Allergies & Intolerances Section in Persona
            item {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "Tracked Allergies & Intolerances",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(onClick = { showManualAllergyDialog = true }) {
                        Text("+ Add")
                    }
                }
            }

            if (allergies.isEmpty()) {
                item {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = "No allergies or intolerances detected yet. As you record meals and negative digestive symptoms or sugar spikes, the AI will automatically identify and avoid trigger ingredients in your persona.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(12.dp)
                        )
                    }
                }
            } else {
                items(allergies, key = { it.id }) { allergy ->
                    AllergyCard(
                        allergy = allergy,
                        onConfirm = { mealHealthViewModel.confirmAllergy(allergy.id) },
                        onDismiss = { mealHealthViewModel.dismissAllergy(allergy.id) }
                    )
                }
            }

            item {
                Spacer(modifier = Modifier.height(60.dp))
            }
        }
    }

    if (showManualAllergyDialog) {
        AddAllergyDialog(
            onDismiss = { showManualAllergyDialog = false },
            onAdd = { allergen, notes ->
                mealHealthViewModel.addManualAllergy(allergen, notes)
                showManualAllergyDialog = false
            }
        )
    }
}

@Composable
fun AllergyCard(
    allergy: AllergyIntoleranceRecord,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    Card(
        colors = CardDefaults.cardColors(
            containerColor = if (allergy.severity == "SUSPECTED")
                MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.3f)
            else
                MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.4f)
        ),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Default.Warning,
                    contentDescription = null,
                    tint = if (allergy.severity == "SUSPECTED") MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.tertiary,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = allergy.allergen,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f)
                )
                Badge {
                    Text(text = allergy.severity)
                }
            }

            if (allergy.detectedReason.isNotBlank()) {
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = allergy.detectedReason,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            if (allergy.severity == "SUSPECTED") {
                Spacer(modifier = Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
                    TextButton(onClick = onDismiss) {
                        Icon(imageVector = Icons.Default.Close, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Dismiss")
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    Button(onClick = onConfirm) {
                        Icon(imageVector = Icons.Default.Check, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Confirm Exclusion")
                    }
                }
            }
        }
    }
}

@Composable
fun AddAllergyDialog(
    onDismiss: () -> Unit,
    onAdd: (allergen: String, notes: String) -> Unit
) {
    var allergen by remember { mutableStateOf("") }
    var notes by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add Known Allergy or Intolerance") },
        text = {
            Column {
                OutlinedTextField(
                    value = allergen,
                    onValueChange = { allergen = it },
                    label = { Text("Allergen / Trigger Food") },
                    placeholder = { Text("e.g. Peanuts, Gluten, Dairy") },
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(modifier = Modifier.height(10.dp))
                OutlinedTextField(
                    value = notes,
                    onValueChange = { notes = it },
                    label = { Text("Reaction / Reason") },
                    placeholder = { Text("e.g. Causes severe stomach ache") },
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { if (allergen.isNotBlank()) onAdd(allergen.trim(), notes.trim()) },
                enabled = allergen.isNotBlank()
            ) {
                Text("Add")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        }
    )
}

