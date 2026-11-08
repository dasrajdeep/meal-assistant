package com.fiber.mymeals.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.fiber.mymeals.ui.viewmodel.PantryViewModel

private val pantryCategories = listOf(
    "Pantry", "Spices", "Staples", "Oils & Fats", "Produce", "Meats & Proteins",
    "Dairy & Substitutes", "Frozen", "Snacks/Other", "Other",
)

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun PantryScreen(viewModel: PantryViewModel, modifier: Modifier = Modifier) {
    val pantryItems by viewModel.items.collectAsState()
    val isLoading by viewModel.isLoading.collectAsState()
    val error by viewModel.error.collectAsState()
    val isAdding by viewModel.isAdding.collectAsState()
    val pendingItemIds by viewModel.pendingItemIds.collectAsState()

    var ingredientName by remember { mutableStateOf("") }
    var quantity by remember { mutableStateOf("") }
    var notes by remember { mutableStateOf("") }
    var category by remember { mutableStateOf("Pantry") }
    val categories = (pantryCategories + pantryItems.map { it.category }.filter { it.isNotBlank() }).distinct()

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
                PantryCategoryMenu(category, categories, !isAdding, "Category", { category = it })
                Spacer(Modifier.height(8.dp))
                Button(
                    onClick = {
                        if (ingredientName.isNotBlank()) {
                            val submittedName = ingredientName
                            val submittedQuantity = quantity
                            val submittedNotes = notes
                            viewModel.addItem(submittedName, submittedQuantity, category, submittedNotes) {
                                if (ingredientName == submittedName) ingredientName = ""
                                if (quantity == submittedQuantity) quantity = ""
                                if (notes == submittedNotes) notes = ""
                            }
                        }
                    },
                    enabled = ingredientName.isNotBlank() && !isLoading && !isAdding,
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
                pantryItems.groupBy { it.category }.toSortedMap().forEach { (group, groupedItems) ->
                    item(key = "category:$group") {
                        Text(group.ifBlank { "Uncategorized" }, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                    }
                    items(groupedItems, key = { it.id }) { pantryItem ->
                        Card(shape = RoundedCornerShape(8.dp), modifier = Modifier.fillMaxWidth()) {
                            Column(Modifier.fillMaxWidth().padding(12.dp)) {
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                    Column(Modifier.weight(1f)) {
                                        Text(pantryItem.name, fontWeight = FontWeight.SemiBold)
                                        val detail = listOf(pantryItem.quantity, pantryItem.notes).filter { it.isNotBlank() }.joinToString(" · ")
                                        if (detail.isNotBlank()) Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                    OutlinedButton(onClick = { viewModel.removeItem(pantryItem.id) }, enabled = pantryItem.id !in pendingItemIds) { Text("Remove") }
                                }
                                PantryCategoryMenu(pantryItem.category.ifBlank { "Uncategorized" }, categories, pantryItem.id !in pendingItemIds, "Change category", {
                                    if (it != pantryItem.category) viewModel.updateCategory(pantryItem.id, it)
                                })
                            }
                        }
                    }
                }
            }

        }
    }
}

@Composable
private fun PantryCategoryMenu(selected: String, categories: List<String>, enabled: Boolean, label: String, onSelect: (String) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        OutlinedButton(onClick = { expanded = true }, enabled = enabled) { Text("$label: $selected") }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            categories.forEach { category ->
                DropdownMenuItem(text = { Text(category) }, onClick = {
                    expanded = false
                    onSelect(category)
                })
            }
        }
    }
}
