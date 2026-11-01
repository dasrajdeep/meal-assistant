package com.fiber.mymeals.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.fiber.mymeals.ui.viewmodel.PantryViewModel

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun PantryScreen(viewModel: PantryViewModel, modifier: Modifier = Modifier) {
    val pantryItems by viewModel.items.collectAsState()
    val recipes by viewModel.recipes.collectAsState()
    val isLoading by viewModel.isLoading.collectAsState()
    val isSuggesting by viewModel.isSuggesting.collectAsState()
    val error by viewModel.error.collectAsState()

    var ingredientName by remember { mutableStateOf("") }
    var quantity by remember { mutableStateOf("") }
    var notes by remember { mutableStateOf("") }
    var maxExtras by remember { mutableIntStateOf(5) }
    var mealType by remember { mutableStateOf<String?>(null) }

    Scaffold(
        topBar = { TopAppBar(title = { Text("Pantry", fontWeight = FontWeight.Bold) }) },
        modifier = modifier,
    ) { insets ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(insets),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                Text("Ingredients on hand", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = ingredientName,
                    onValueChange = { ingredientName = it },
                    label = { Text("Ingredient") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = quantity,
                        onValueChange = { quantity = it },
                        label = { Text("Amount") },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedTextField(
                        value = notes,
                        onValueChange = { notes = it },
                        label = { Text("Notes") },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                }
                Spacer(Modifier.height(8.dp))
                Button(
                    onClick = {
                        if (ingredientName.isNotBlank()) {
                            viewModel.addItem(ingredientName, quantity, "Pantry", notes)
                            ingredientName = ""
                            quantity = ""
                            notes = ""
                        }
                    },
                    enabled = ingredientName.isNotBlank() && !isLoading,
                ) { Text("Add to pantry") }
            }

            error?.let { message ->
                item {
                    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)) {
                        Row(Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(message, color = MaterialTheme.colorScheme.onErrorContainer, modifier = Modifier.weight(1f))
                            OutlinedButton(onClick = viewModel::dismissError) { Text("Dismiss") }
                        }
                    }
                }
            }

            item {
                Text("Your pantry (${pantryItems.size})", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            }
            if (isLoading) {
                item { CircularProgressIndicator() }
            } else if (pantryItems.isEmpty()) {
                item { Text("Add ingredients to start building your pantry.", color = MaterialTheme.colorScheme.onSurfaceVariant) }
            } else {
                itemsIndexed(pantryItems, key = { _, item -> item.id }) { _, item ->
                    Card(shape = RoundedCornerShape(8.dp), modifier = Modifier.fillMaxWidth()) {
                        Row(Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                            Column(Modifier.weight(1f)) {
                                Text(item.name, fontWeight = FontWeight.SemiBold)
                                val detail = listOf(item.quantity, item.notes).filter { it.isNotBlank() }.joinToString(" · ")
                                if (detail.isNotBlank()) Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            OutlinedButton(onClick = { viewModel.removeItem(item.id) }) { Text("Remove") }
                        }
                    }
                }
            }

            item {
                Spacer(Modifier.height(8.dp))
                Text("Recipe suggestions", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Text("Suggestions prioritize your pantry and label anything extra to get.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(8.dp))
                Text("Additional ingredients allowed", style = MaterialTheme.typography.labelLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(0, 2, 5, 10).forEach { limit ->
                        FilterChip(selected = maxExtras == limit, onClick = { maxExtras = limit }, label = { Text(limit.toString()) })
                    }
                }
                Text("Meal type", style = MaterialTheme.typography.labelLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(null to "Any", "BREAKFAST" to "Breakfast", "LUNCH" to "Lunch", "DINNER" to "Dinner").forEach { (value, label) ->
                        FilterChip(selected = mealType == value, onClick = { mealType = value }, label = { Text(label) })
                    }
                }
                Button(onClick = { viewModel.suggestRecipes(maxExtras, mealType) }, enabled = pantryItems.isNotEmpty() && !isSuggesting) {
                    Text(if (isSuggesting) "Finding recipes..." else "Suggest recipes")
                }
                if (isSuggesting) CircularProgressIndicator(Modifier.padding(start = 12.dp))
            }

            itemsIndexed(recipes, key = { index, recipe -> "$index-${recipe.title}" }) { _, recipe ->
                Card(shape = RoundedCornerShape(8.dp), modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                        Text(recipe.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        Text(recipe.description, style = MaterialTheme.typography.bodySmall)
                        Text("From your pantry", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                        if (recipe.ingredientsAvailable.isEmpty()) Text("None", style = MaterialTheme.typography.bodySmall)
                        recipe.ingredientsAvailable.forEach { Text("• ${it.name}${if (it.quantity.isBlank()) "" else " · ${it.quantity}"}", style = MaterialTheme.typography.bodySmall) }
                        Text("Additional ingredients", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.secondary)
                        if (recipe.ingredientsToGet.isEmpty()) Text("None", style = MaterialTheme.typography.bodySmall)
                        recipe.ingredientsToGet.forEach { Text("• ${it.name}${if (it.quantity.isBlank()) "" else " · ${it.quantity}"}", style = MaterialTheme.typography.bodySmall) }
                        if (recipe.instructions.isNotEmpty()) {
                            Text("Instructions", style = MaterialTheme.typography.labelLarge)
                            recipe.instructions.forEachIndexed { index, step -> Text("${index + 1}. $step", style = MaterialTheme.typography.bodySmall) }
                        }
                        if (recipe.rationale.isNotBlank()) Text(recipe.rationale, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}
