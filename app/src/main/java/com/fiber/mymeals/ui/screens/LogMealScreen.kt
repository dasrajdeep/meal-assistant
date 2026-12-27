package com.fiber.mymeals.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Restaurant
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.fiber.mymeals.data.model.HealthLog
import com.fiber.mymeals.data.model.MealRecord
import com.fiber.mymeals.data.model.MealSource
import com.fiber.mymeals.ui.viewmodel.MealHealthViewModel
import com.fiber.mymeals.util.DateUtils

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LogMealScreen(
    viewModel: MealHealthViewModel,
    modifier: Modifier = Modifier,
    onLogHealthForMeal: ((MealRecord) -> Unit)? = null
) {
    val meals by viewModel.meals.collectAsState()
    val healthLogs by viewModel.healthLogs.collectAsState()
    val isRefreshing by viewModel.isRefreshing.collectAsState()

    var showMealDialog by remember { mutableStateOf(false) }
    var showHealthDialog by remember { mutableStateOf(false) }
    var selectedMealForHealth by remember { mutableStateOf<MealRecord?>(null) }

    val healthLogsByMealId = remember(healthLogs) {
        healthLogs.filter { it.mealRecordId != null }.groupBy { it.mealRecordId!! }
    }
    val standaloneLogs = remember(healthLogs) {
        healthLogs.filter { it.mealRecordId == null }
    }

    LaunchedEffect(Unit) {
        viewModel.refresh()
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = "Meal Logs & Health",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold
                    )
                },
                actions = {
                    IconButton(
                        onClick = {
                            selectedMealForHealth = null
                            showHealthDialog = true
                        }
                    ) {
                        Icon(
                            imageVector = Icons.Default.FavoriteBorder,
                            contentDescription = "Log Health Response"
                        )
                    }
                    IconButton(
                        onClick = { viewModel.refresh() },
                        enabled = !isRefreshing
                    ) {
                        if (isRefreshing) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(20.dp),
                                strokeWidth = 2.dp
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Default.Refresh,
                                contentDescription = "Refresh Meals"
                            )
                        }
                    }
                }
            )
        },
        floatingActionButton = {
            FloatingActionButton(onClick = { showMealDialog = true }) {
                Icon(imageVector = Icons.Default.Add, contentDescription = "Log Meal")
            }
        },
        modifier = modifier
    ) { innerPadding ->
        if (meals.isEmpty() && standaloneLogs.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .padding(24.dp),
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(
                        imageVector = Icons.Default.Restaurant,
                        contentDescription = null,
                        modifier = Modifier.size(48.dp),
                        tint = MaterialTheme.colorScheme.primary
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    Text(
                        text = "No meals logged yet.",
                        style = MaterialTheme.typography.bodyLarge
                    )
                    Text(
                        text = "Log home cooked meals, restaurant meals, and track how you feel after eating.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(16.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { showMealDialog = true }) {
                            Text("+ Log a Meal")
                        }
                        OutlinedButton(onClick = {
                            selectedMealForHealth = null
                            showHealthDialog = true
                        }) {
                            Text("+ Health Check-in")
                        }
                    }
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                if (meals.isNotEmpty()) {
                    items(meals, key = { it.id }) { meal ->
                        MealRecordCard(
                            meal = meal,
                            healthLogs = healthLogsByMealId[meal.id] ?: emptyList(),
                            onTrackHealth = {
                                if (onLogHealthForMeal != null) {
                                    onLogHealthForMeal(meal)
                                } else {
                                    selectedMealForHealth = meal
                                    showHealthDialog = true
                                }
                            }
                        )
                    }
                }

                if (standaloneLogs.isNotEmpty()) {
                    item {
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = "General Health Check-ins",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    items(standaloneLogs, key = { it.id }) { log ->
                        HealthLogCard(log = log)
                    }
                }

                item {
                    Spacer(modifier = Modifier.height(60.dp))
                }
            }
        }
    }

    if (showMealDialog) {
        AddMealDialog(
            onDismiss = { showMealDialog = false },
            onSave = { title, desc, source, restName, ingredients, adjustments, calories, sugar ->
                viewModel.logCustomMeal(
                    title = title,
                    description = desc,
                    source = source,
                    restaurantName = restName,
                    ingredients = ingredients,
                    adjustments = adjustments,
                    calories = calories,
                    sugarGrams = sugar
                )
                showMealDialog = false
            }
        )
    }

    if (showHealthDialog) {
        LogHealthDialog(
            meals = meals,
            initialMeal = selectedMealForHealth,
            onDismiss = {
                showHealthDialog = false
                selectedMealForHealth = null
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
                showHealthDialog = false
                selectedMealForHealth = null
            }
        )
    }
}

@Composable
fun MealRecordCard(
    meal: MealRecord,
    healthLogs: List<HealthLog> = emptyList(),
    onTrackHealth: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = when (meal.source) {
                            MealSource.EATEN_OUT -> "🍴 Eating Out: ${meal.restaurantName ?: "Restaurant"}"
                            MealSource.PLANNED -> "📋 Planned Meal"
                            MealSource.COOKED -> "🍳 Home Cooked"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = if (meal.source == MealSource.EATEN_OUT) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = meal.title,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                }
                Text(
                    text = DateUtils.formatDate(meal.timestamp),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.outline
                )
            }

            if (meal.description.isNotBlank()) {
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = meal.description,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            if (meal.ingredients.isNotEmpty()) {
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = "Ingredients: ${meal.ingredients.joinToString(", ")}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.outline
                )
            }

            if (!meal.adjustments.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = "Adjustments / Notes: ${meal.adjustments}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.tertiary
                )
            }

            // Attached Post-Meal Health Responses
            if (healthLogs.isNotEmpty()) {
                Spacer(modifier = Modifier.height(10.dp))
                Surface(
                    shape = MaterialTheme.shapes.small,
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Default.Favorite,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "Health Response",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }

                        healthLogs.forEach { log ->
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = "Energy: ${log.energyLevel}/5",
                                        style = MaterialTheme.typography.bodySmall,
                                        fontWeight = FontWeight.Medium
                                    )
                                    Text(text = "•", color = MaterialTheme.colorScheme.outline)
                                    Text(
                                        text = "Digestion: ${log.digestionStatus}",
                                        style = MaterialTheme.typography.bodySmall
                                    )
                                    log.bloodSugarStatus?.let {
                                        Text(text = "•", color = MaterialTheme.colorScheme.outline)
                                        Text(
                                            text = "Sugar: $it",
                                            style = MaterialTheme.typography.bodySmall
                                        )
                                    }
                                }

                                if (log.symptoms.isNotEmpty()) {
                                    Text(
                                        text = "Symptoms: ${log.symptoms.joinToString(", ")}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.error,
                                        fontWeight = FontWeight.Medium
                                    )
                                }

                                if (log.feedbackNotes.isNotBlank()) {
                                    Text(
                                        text = "Notes: ${log.feedbackNotes}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End
            ) {
                OutlinedButton(onClick = onTrackHealth) {
                    if (healthLogs.isEmpty()) {
                        Text("Track Health Reaction")
                    } else {
                        Text("+ Add Reaction")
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
fun AddMealDialog(
    onDismiss: () -> Unit,
    initialMeal: MealRecord? = null,
    error: String? = null,
    saving: Boolean = false,
    onSave: (
        title: String,
        desc: String,
        source: MealSource,
        restName: String?,
        ingredients: List<String>,
        adjustments: String?,
        calories: Int?,
        sugar: Float?
    ) -> Unit
) {
    var title by remember { mutableStateOf(initialMeal?.title ?: "") }
    var description by remember { mutableStateOf(initialMeal?.description ?: "") }
    var isEatingOut by remember { mutableStateOf(false) }
    var restaurantName by remember { mutableStateOf("") }
    var ingredientsInput by remember { mutableStateOf(initialMeal?.ingredients?.joinToString(", ") ?: "") }
    var adjustmentsInput by remember { mutableStateOf(initialMeal?.adjustments ?: "") }
    var caloriesInput by remember { mutableStateOf(initialMeal?.calories?.toString() ?: "") }
    var sugarInput by remember { mutableStateOf(initialMeal?.sugarGrams?.toString() ?: "") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Log Meal / Eating Out") },
        text = {
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .imePadding(),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (initialMeal == null) item {
                    Row(
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        FilterChip(
                            selected = !isEatingOut,
                            onClick = { isEatingOut = false },
                            label = { Text("Home Cooked") }
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        FilterChip(
                            selected = isEatingOut,
                            onClick = { isEatingOut = true },
                            label = { Text("Eating Out") }
                        )
                    }
                }

                error?.let { message -> item { Text(message, color = MaterialTheme.colorScheme.error) } }

                if (isEatingOut) {
                    item {
                        OutlinedTextField(
                            value = restaurantName,
                            onValueChange = { restaurantName = it },
                            label = { Text("Restaurant / Place Name") },
                            placeholder = { Text("e.g. Chipotle, Sweetgreen") },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }

                item {
                    OutlinedTextField(
                        value = title,
                        onValueChange = { title = it },
                        label = { Text("Meal / Dish Name") },
                        placeholder = { Text("e.g. Grilled Salmon Salad") },
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                item {
                    OutlinedTextField(
                        value = description,
                        onValueChange = { description = it },
                        label = { Text("Description") },
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                item {
                    OutlinedTextField(
                        value = ingredientsInput,
                        onValueChange = { ingredientsInput = it },
                        label = { Text("Key Ingredients (comma separated)") },
                        placeholder = { Text("Salmon, avocado, spinach, olive oil") },
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                item {
                    OutlinedTextField(
                        value = adjustmentsInput,
                        onValueChange = { adjustmentsInput = it },
                        label = { Text("Adjustments or Substitutions Made") },
                        placeholder = { Text("e.g. No dressing, dressing on the side") },
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedTextField(
                            value = caloriesInput,
                            onValueChange = { caloriesInput = it },
                            label = { Text("Calories (est)") },
                            modifier = Modifier.weight(1f)
                        )
                        OutlinedTextField(
                            value = sugarInput,
                            onValueChange = { sugarInput = it },
                            label = { Text("Sugar g (est)") },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    if (title.isNotBlank()) {
                        val ingredientsList = ingredientsInput.split(",")
                            .map { it.trim() }
                            .filter { it.isNotBlank() }

                        onSave(
                            title.trim(),
                            description.trim(),
                            if (isEatingOut) MealSource.EATEN_OUT else MealSource.COOKED,
                            if (isEatingOut) restaurantName.trim() else null,
                            ingredientsList,
                            adjustmentsInput.trim().ifBlank { null },
                            caloriesInput.toIntOrNull(),
                            sugarInput.toFloatOrNull()
                        )
                    }
                },
                enabled = title.isNotBlank() && !saving
            ) {
                Text("Log Meal")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        }
    )
}
