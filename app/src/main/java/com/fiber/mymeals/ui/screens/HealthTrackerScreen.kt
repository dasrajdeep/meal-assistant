package com.fiber.mymeals.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.fiber.mymeals.data.model.AllergyIntoleranceRecord
import com.fiber.mymeals.data.model.HealthLog
import com.fiber.mymeals.data.model.MealRecord
import com.fiber.mymeals.ui.viewmodel.MealHealthViewModel
import com.fiber.mymeals.util.DateUtils

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HealthTrackerScreen(
    viewModel: MealHealthViewModel,
    preselectedMeal: MealRecord? = null,
    onClearPreselectedMeal: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val healthLogs by viewModel.healthLogs.collectAsState()
    val allergies by viewModel.allergies.collectAsState()
    val meals by viewModel.meals.collectAsState()

    var showLogDialog by remember { mutableStateOf(preselectedMeal != null) }
    var selectedMealForLog by remember { mutableStateOf(preselectedMeal) }
    var showManualAllergyDialog by remember { mutableStateOf(false) }

    LaunchedEffect(preselectedMeal) {
        if (preselectedMeal != null) {
            selectedMealForLog = preselectedMeal
            showLogDialog = true
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = "Health & Allergies Tracker",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold
                    )
                }
            )
        },
        floatingActionButton = {
            FloatingActionButton(onClick = {
                selectedMealForLog = null
                showLogDialog = true
            }) {
                Icon(imageVector = Icons.Default.Add, contentDescription = "Log Health Response")
            }
        },
        modifier = modifier
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // Tracked Allergies & Intolerances Section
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
                            text = "No allergies or intolerances detected yet. As you record meals and negative digestive symptoms or sugar spikes, OpenAI will automatically identify and avoid trigger ingredients.",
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
                        onConfirm = { viewModel.confirmAllergy(allergy.id) },
                        onDismiss = { viewModel.dismissAllergy(allergy.id) }
                    )
                }
            }

            // Health Logs Section
            item {
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = "Post-Meal Health Responses",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
            }

            if (healthLogs.isEmpty()) {
                item {
                    Text(
                        text = "No health logs yet. Tap '+' or 'Track Health Reaction' on any logged meal to record how you feel.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.outline
                    )
                }
            } else {
                items(healthLogs, key = { it.id }) { log ->
                    HealthLogCard(log = log)
                }
            }

            item {
                Spacer(modifier = Modifier.height(60.dp))
            }
        }
    }

    if (showLogDialog) {
        LogHealthDialog(
            meals = meals,
            initialMeal = selectedMealForLog,
            onDismiss = {
                showLogDialog = false
                selectedMealForLog = null
                onClearPreselectedMeal()
            },
            onSave = { mealId, mealTitle, energy, digestion, sugarStatus, sugarValue, weight, symptoms, notes ->
                viewModel.logHealthResponse(
                    mealRecordId = mealId,
                    mealTitle = mealTitle,
                    energyLevel = energy,
                    digestionStatus = digestion,
                    bloodSugarStatus = sugarStatus,
                    bloodSugarValue = sugarValue,
                    weight = weight,
                    symptoms = symptoms,
                    feedbackNotes = notes
                )
                showLogDialog = false
                selectedMealForLog = null
                onClearPreselectedMeal()
            }
        )
    }

    if (showManualAllergyDialog) {
        AddAllergyDialog(
            onDismiss = { showManualAllergyDialog = false },
            onAdd = { allergen, notes ->
                viewModel.addManualAllergy(allergen, notes)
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
fun HealthLogCard(log: HealthLog) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = log.mealTitle ?: "General Health Check",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    text = DateUtils.formatDateTime(log.timestamp),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.outline
                )
            }

            Spacer(modifier = Modifier.height(6.dp))
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(text = "Energy: ${log.energyLevel}/5", style = MaterialTheme.typography.bodySmall)
                Text(text = "•", color = MaterialTheme.colorScheme.outline)
                Text(text = "Digestion: ${log.digestionStatus}", style = MaterialTheme.typography.bodySmall)
                log.bloodSugarStatus?.let {
                    Text(text = "•", color = MaterialTheme.colorScheme.outline)
                    Text(text = "Sugar: $it", style = MaterialTheme.typography.bodySmall)
                }
            }

            if (log.symptoms.isNotEmpty()) {
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = "Symptoms: ${log.symptoms.joinToString(", ")}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    fontWeight = FontWeight.Medium
                )
            }

            if (log.feedbackNotes.isNotBlank()) {
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = "Notes: ${log.feedbackNotes}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
fun LogHealthDialog(
    meals: List<MealRecord>,
    initialMeal: MealRecord?,
    onDismiss: () -> Unit,
    onSave: (
        mealId: Long?,
        mealTitle: String?,
        energy: Int,
        digestion: String,
        sugarStatus: String?,
        sugarValue: Float?,
        weight: Float?,
        symptoms: List<String>,
        notes: String
    ) -> Unit
) {
    var selectedMeal by remember { mutableStateOf(initialMeal) }
    var energyLevel by remember { mutableFloatStateOf(3f) }
    var digestionStatus by remember { mutableStateOf("Normal") }
    var bloodSugarStatus by remember { mutableStateOf("Stable") }
    var bloodSugarValue by remember { mutableStateOf("") }
    var weightValue by remember { mutableStateOf("") }
    var feedbackNotes by remember { mutableStateOf("") }

    val digestionOptions = listOf("Great", "Normal", "Heavy", "Bloated", "Cramps", "Acid Reflux")
    val sugarOptions = listOf("Stable", "Mild Spike", "High Spike", "Crash")
    val symptomOptions = listOf("Bloating", "Headache", "Cramps", "Fatigue", "Acid Reflux", "Sugar Spike", "Nausea")
    val selectedSymptoms = remember { mutableStateListOf<String>() }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Log Health Response") },
        text = {
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .imePadding(),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                // Associated meal picker
                item {
                    Text("Related Meal:", style = MaterialTheme.typography.labelMedium)
                    if (meals.isEmpty()) {
                        Text("No recent meal selected", style = MaterialTheme.typography.bodySmall)
                    } else {
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            items(meals.take(5)) { m ->
                                FilterChip(
                                    selected = selectedMeal?.id == m.id,
                                    onClick = {
                                        selectedMeal = if (selectedMeal?.id == m.id) null else m
                                    },
                                    label = { Text(m.title, style = MaterialTheme.typography.labelSmall) }
                                )
                            }
                        }
                    }
                }

                item {
                    Text("Energy Level (1 = Low, 5 = High): ${energyLevel.toInt()}", style = MaterialTheme.typography.labelMedium)
                    Slider(
                        value = energyLevel,
                        onValueChange = { energyLevel = it },
                        valueRange = 1f..5f,
                        steps = 3
                    )
                }

                item {
                    Text("Digestion Feeling:", style = MaterialTheme.typography.labelMedium)
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(digestionOptions) { opt ->
                            FilterChip(
                                selected = digestionStatus == opt,
                                onClick = { digestionStatus = opt },
                                label = { Text(opt, style = MaterialTheme.typography.labelSmall) }
                            )
                        }
                    }
                }

                item {
                    Text("Blood Sugar / Energy Response:", style = MaterialTheme.typography.labelMedium)
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(sugarOptions) { opt ->
                            FilterChip(
                                selected = bloodSugarStatus == opt,
                                onClick = { bloodSugarStatus = opt },
                                label = { Text(opt, style = MaterialTheme.typography.labelSmall) }
                            )
                        }
                    }
                }

                item {
                    Text("Adverse Symptoms (if any):", style = MaterialTheme.typography.labelMedium)
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(symptomOptions) { symp ->
                            val isSelected = selectedSymptoms.contains(symp)
                            FilterChip(
                                selected = isSelected,
                                onClick = {
                                    if (isSelected) selectedSymptoms.remove(symp) else selectedSymptoms.add(symp)
                                },
                                label = { Text(symp, style = MaterialTheme.typography.labelSmall) }
                            )
                        }
                    }
                }

                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedTextField(
                            value = bloodSugarValue,
                            onValueChange = { bloodSugarValue = it },
                            label = { Text("Glucose mg/dL") },
                            modifier = Modifier.weight(1f)
                        )
                        OutlinedTextField(
                            value = weightValue,
                            onValueChange = { weightValue = it },
                            label = { Text("Weight lbs/kg") },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }

                item {
                    OutlinedTextField(
                        value = feedbackNotes,
                        onValueChange = { feedbackNotes = it },
                        label = { Text("Feedback notes for AI Chef") },
                        placeholder = { Text("e.g. Left me sluggish; please lower carbs") },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        },
        confirmButton = {
            Button(onClick = {
                onSave(
                    selectedMeal?.id,
                    selectedMeal?.title,
                    energyLevel.toInt(),
                    digestionStatus,
                    bloodSugarStatus,
                    bloodSugarValue.toFloatOrNull(),
                    weightValue.toFloatOrNull(),
                    selectedSymptoms.toList(),
                    feedbackNotes.trim()
                )
            }) {
                Text("Save")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        }
    )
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
