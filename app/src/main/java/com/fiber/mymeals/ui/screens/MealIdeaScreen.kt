package com.fiber.mymeals.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.fiber.mymeals.data.model.MealRecord
import com.fiber.mymeals.data.model.MealSource
import com.fiber.mymeals.ui.viewmodel.MealHealthViewModel
import com.fiber.mymeals.ui.viewmodel.PlanViewModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MealIdeaScreen(viewModel: PlanViewModel, mealViewModel: MealHealthViewModel, onPantry: () -> Unit, onGroceries: () -> Unit, modifier: Modifier = Modifier) {
    val idea by viewModel.idea.collectAsState()
    val loading by viewModel.ideaLoading.collectAsState()
    val error by viewModel.errorMessage.collectAsState()
    val logError by mealViewModel.errorMessage.collectAsState()
    val isLogging by mealViewModel.isLogging.collectAsState()
    var mealType by remember { mutableStateOf("BREAKFAST") }
    var request by remember { mutableStateOf("") }
    var showLog by remember { mutableStateOf(false) }

    Scaffold(topBar = { CenterAlignedTopAppBar(title = { Text("Meal ideas") }) }, modifier = modifier) { padding ->
        Box(modifier = Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.TopCenter) {
        LazyColumn(
            contentPadding = PaddingValues(16.dp),
            modifier = Modifier.widthIn(max = 640.dp).fillMaxSize(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)) {
                    listOf("BREAKFAST", "LUNCH", "DINNER").forEach { type ->
                        FilterChip(selected = mealType == type, onClick = { mealType = type }, label = { Text(type.lowercase().replaceFirstChar { it.uppercase() }) })
                    }
                }
            }
            item {
                OutlinedTextField(
                    value = request,
                    onValueChange = { request = it.take(1000) },
                    label = { Text("Request (optional)") },
                    placeholder = { Text("e.g. Warm soup, make it spicy, high protein, quick breakfast...") },
                    modifier = Modifier.fillMaxWidth()
                )
            }
            item { Button(onClick = { viewModel.generateIdea(mealType, request) }, enabled = !loading) { Text(if (loading) "Generating..." else "Get an idea") } }
            error?.let { message -> item { Text(message, color = MaterialTheme.colorScheme.error) } }
            if (idea == null) {
                item { Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { TextButton(onClick = onPantry) { Text("Pantry") }; TextButton(onClick = onGroceries) { Text("Shopping list") } } }
            }
            idea?.let { result ->
                item { Text(result.title, style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center) }
                item { Text("${result.mealType.lowercase().replaceFirstChar { it.uppercase() }} | ${result.calories} kcal | Sugar ${result.sugar} g | Protein ${result.protein} g | Carbs ${result.carbs} g | Fat ${result.fat} g", textAlign = TextAlign.Center) }
                item { Text(result.summary, textAlign = TextAlign.Center) }
                item { Text("Ingredients", style = MaterialTheme.typography.titleMedium, modifier = Modifier.fillMaxWidth()) }
                items(result.ingredients.size) { index -> Text("${result.ingredients[index].name}: ${result.ingredients[index].quantity}", modifier = Modifier.fillMaxWidth()) }
                item { Text("Instructions", style = MaterialTheme.typography.titleMedium, modifier = Modifier.fillMaxWidth()) }
                items(result.instructions.size) { index -> Text("${index + 1}. ${result.instructions[index]}", modifier = Modifier.fillMaxWidth()) }
                item { Text(result.rationale, textAlign = TextAlign.Center) }
                item { Text("Estimates and allergy safety are not verified.", style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center) }
                item { Button(onClick = { showLog = true }) { Text("Log this meal") } }
                logError?.let { message -> item { Text(message, color = MaterialTheme.colorScheme.error) } }
            }
        }
        }
    }
    if (showLog && idea != null) {
        val result = idea!!
        AddMealDialog(
            onDismiss = { showLog = false },
            error = logError,
            saving = isLogging,
            initialMeal = MealRecord(title = result.title, description = result.summary, ingredients = result.ingredients.map { "${it.name}: ${it.quantity}" }, calories = result.calories, sugarGrams = result.sugar, mealType = result.mealType),
            onSave = { title, description, _, _, ingredients, adjustments, calories, sugar ->
                mealViewModel.logCustomMeal(title, description, MealSource.COOKED, null, ingredients, adjustments, calories, sugar, result.mealType) { showLog = false }
            }
        )
    }
}