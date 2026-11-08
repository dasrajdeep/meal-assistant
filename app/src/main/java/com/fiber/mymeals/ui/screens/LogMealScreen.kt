package com.fiber.mymeals.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Restaurant
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.fiber.mymeals.data.model.MealRecord
import com.fiber.mymeals.data.model.MealSource
import com.fiber.mymeals.ui.viewmodel.MealHealthViewModel
import com.fiber.mymeals.util.DateUtils

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LogMealScreen(
    viewModel: MealHealthViewModel,
    onLogHealthForMeal: (MealRecord) -> Unit,
    modifier: Modifier = Modifier
) {
    val meals by viewModel.meals.collectAsState()
    val isRefreshing by viewModel.isRefreshing.collectAsState()
    var showLogDialog by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        viewModel.refresh()
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = "Meal Logs & Eating Out",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold
                    )
                },
                actions = {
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
            FloatingActionButton(onClick = { showLogDialog = true }) {
                Icon(imageVector = Icons.Default.Add, contentDescription = "Log Meal")
            }
        },
        modifier = modifier
    ) { innerPadding ->
        if (meals.isEmpty()) {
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
                        text = "Log home cooked meals, restaurant meals, or check off planned meals.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(16.dp))
                    Button(onClick = { showLogDialog = true }) {
                        Text("+ Log a Meal")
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
                items(meals, key = { it.id }) { meal ->
                    MealRecordCard(
                        meal = meal,
                        onTrackHealth = { onLogHealthForMeal(meal) }
                    )
                }
                item {
                    Spacer(modifier = Modifier.height(60.dp))
                }
            }
        }
    }

    if (showLogDialog) {
        AddMealDialog(
            onDismiss = { showLogDialog = false },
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
                showLogDialog = false
            }
        )
    }
}

@Composable
fun MealRecordCard(
    meal: MealRecord,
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

            Spacer(modifier = Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End
            ) {
                OutlinedButton(onClick = onTrackHealth) {
                    Text("Track Health Reaction")
                }
            }
        }
    }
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
