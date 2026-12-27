package com.fiber.mymeals.ui.screens

import android.content.Intent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import com.fiber.mymeals.data.model.GroceryItem
import com.fiber.mymeals.ui.viewmodel.PlanViewModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GroceryListScreen(
    viewModel: PlanViewModel,
    modifier: Modifier = Modifier,
    onMealsPlanned: () -> Unit = {}
) {
    val groceryItems by viewModel.groceryItems.collectAsState()
    val activePlan by viewModel.activePlan.collectAsState()
    val inventoryBudget by viewModel.inventoryBudget.collectAsState()
    val inventoryBudgetError by viewModel.inventoryBudgetError.collectAsState()
    val isLoading by viewModel.isLoading.collectAsState()
    val loadingMessage by viewModel.loadingProgressMessage.collectAsState()
    val errorMessage by viewModel.errorMessage.collectAsState()
    val purchaseConflict by viewModel.purchaseConflict.collectAsState()
    val context = LocalContext.current

    var showAddItemDialog by remember { mutableStateOf(false) }
    var confirmReplan by remember { mutableStateOf(false) }
    var confirmRegenerate by remember { mutableStateOf(false) }
    var confirmClearChecked by remember { mutableStateOf(false) }
    var itemToEdit by remember { mutableStateOf<GroceryItem?>(null) }

    LaunchedEffect(Unit) {
        viewModel.refresh()
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            text = "Weekly Grocery List",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = inventoryBudget?.let { budget ->
                                "To buy: ${budget.groceryCount}" + (budget.limit?.let { " / $it" } ?: "")
                            } ?: "Grocery count unavailable",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                },
                actions = {
                    IconButton(onClick = {
                        // Share formatted grocery list
                        val textToShare = buildString {
                            appendLine("🛒 MyMeals Grocery List")
                            val grouped = groceryItems.groupBy { it.category }
                            grouped.forEach { (cat, items) ->
                                appendLine("\n[$cat]")
                                items.forEach {
                                    val check = if (it.isPurchased) "[x]" else "[ ]"
                                    appendLine("$check ${it.name} ${it.quantity}")
                                }
                            }
                        }
                        val sendIntent = Intent().apply {
                            action = Intent.ACTION_SEND
                            putExtra(Intent.EXTRA_TEXT, textToShare)
                            type = "text/plain"
                        }
                        context.startActivity(Intent.createChooser(sendIntent, "Share Grocery List"))
                    }) {
                        Icon(imageVector = Icons.Default.Share, contentDescription = "Share Grocery List")
                    }
                }
            )
        },
        floatingActionButton = {
            FloatingActionButton(onClick = { showAddItemDialog = true }) {
                Icon(imageVector = Icons.Default.Add, contentDescription = "Add Item")
            }
        },
        modifier = modifier
    ) { innerPadding ->
        if (groceryItems.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .padding(24.dp),
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        text = if (activePlan != null) "Your grocery list is empty."
                        else "No grocery list found for this week.",
                        style = MaterialTheme.typography.bodyLarge
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    errorMessage?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                    inventoryBudget?.let { budget ->
                        Text("Excluded categories: ${budget.excludedCount} | Counted: ${budget.groceryCount}", style = MaterialTheme.typography.bodySmall)
                        if (budget.limit != null && budget.groceryCount > budget.limit) {
                            Text("Over your limit of ${budget.limit} items.", color = MaterialTheme.colorScheme.error)
                        }
                    }
                    inventoryBudgetError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                        val hasGeneratedList = !activePlan?.summary.isNullOrBlank() || groceryItems.any { !it.isManual }
                        Button(
                            onClick = {
                                if (hasGeneratedList) confirmRegenerate = true
                                else viewModel.checkAndLoadPlan(forceRegenerate = true)
                            },
                            enabled = !isLoading
                        ) {
                            Text(if (isLoading) loadingMessage else "Build Grocery List")
                        }
                }
            }
        } else {
            val unpurchased = groceryItems.filter { !it.isPurchased }
            val purchased = groceryItems.filter { it.isPurchased }
            val categorizedUnpurchased = unpurchased.groupBy { it.category }

            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                item {
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("Purchased items are added to your pantry.", style = MaterialTheme.typography.bodyMedium)
                            inventoryBudget?.let { budget ->
                                Text(
                                    text = "Excluded categories: ${budget.excludedCount} | Counted: ${budget.groceryCount}",
                                    style = MaterialTheme.typography.bodySmall,
                                )
                                if (budget.limit != null && budget.groceryCount > budget.limit) {
                                    Text(
                                        text = "Over your limit of ${budget.limit} items. Remove a few to stay within budget.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.error
                                    )
                                }
                            }
                            inventoryBudgetError?.let {
                                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                            }
                            errorMessage?.let {
                                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                            }
                            if (isLoading) {
                                Text(loadingMessage, style = MaterialTheme.typography.labelMedium)
                                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                            }
                            val hasGeneratedList = !activePlan?.summary.isNullOrBlank() || groceryItems.any { !it.isManual }
                            OutlinedButton(
                                onClick = {
                                    if (hasGeneratedList) confirmRegenerate = true
                                    else viewModel.checkAndLoadPlan(forceRegenerate = true)
                                },
                                enabled = !isLoading,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(if (hasGeneratedList) "Regenerate grocery list" else "Build grocery list")
                            }
                        }
                    }
                }

                // Active / To-Buy Items grouped by Category
                categorizedUnpurchased.forEach { (category, items) ->
                    item {
                        Surface(
                            color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f),
                            shape = MaterialTheme.shapes.small,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 8.dp)
                        ) {
                            Text(
                                text = category,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                            )
                        }
                    }

                    items(items, key = { it.id }) { item ->
                        GroceryItemRow(
                            item = item,
                            onToggle = { isChecked ->
                                viewModel.toggleGroceryItem(item.id, isChecked)
                            },
                            onRemove = { viewModel.removeGroceryItem(item) },
                            onEditQuantity = { itemToEdit = item }
                        )
                    }
                }

                // Checked-off / Purchased Items sink to bottom
                if (purchased.isNotEmpty()) {
                    item {
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                            shape = MaterialTheme.shapes.small,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 16.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp)
                            ) {
                                Text(
                                    text = "Checked Off (${purchased.size})",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.weight(1f)
                                )
                                TextButton(onClick = { confirmClearChecked = true }) { Text("Clear checked") }
                            }
                        }
                    }

                    items(purchased, key = { it.id }) { item ->
                        GroceryItemRow(
                            item = item,
                            onToggle = { isChecked ->
                                viewModel.toggleGroceryItem(item.id, isChecked)
                            },
                            onRemove = { viewModel.removeGroceryItem(item) },
                            onEditQuantity = { itemToEdit = item }
                        )
                    }
                }

                item {
                    Spacer(modifier = Modifier.height(60.dp))
                }
            }
        }
    }

    purchaseConflict?.let { (_, conflict) ->
        val pantryItem = conflict.pantryItem!!
        var finalQuantity by remember(pantryItem.id, pantryItem.version, conflict.purchaseQuantity) { mutableStateOf(pantryItem.quantity) }
        AlertDialog(
            onDismissRequest = { viewModel.dismissPurchaseConflict() },
            title = { Text("Confirm pantry quantity") },
            text = { Column {
                Text("${pantryItem.name}: currently ${pantryItem.quantity.ifBlank { "unspecified" }}; purchased ${conflict.purchaseQuantity?.ifBlank { "unspecified" }}.")
                OutlinedTextField(value = finalQuantity, onValueChange = { finalQuantity = it.take(100) }, label = { Text("Final quantity") })
            } },
            confirmButton = { TextButton(onClick = { viewModel.confirmPurchase(finalQuantity) }) { Text("Confirm") } },
            dismissButton = { TextButton(onClick = { viewModel.dismissPurchaseConflict() }) { Text("Cancel") } }
        )
    }

    if (confirmClearChecked) {
        AlertDialog(
            onDismissRequest = { confirmClearChecked = false },
            title = { Text("Clear checked items?") },
            text = { Text("Checked items will be removed from this grocery list. Your pantry will not change.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmClearChecked = false
                    viewModel.clearCheckedGroceries()
                }) { Text("Clear checked") }
            },
            dismissButton = { TextButton(onClick = { confirmClearChecked = false }) { Text("Cancel") } }
        )
    }

    if (confirmRegenerate) {
        AlertDialog(
            onDismissRequest = { confirmRegenerate = false },
            title = { Text("Regenerate grocery list?") },
            text = { Text("This replaces generated items and this week's meals with a new list built from your preferences. Manually added items will be kept.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmRegenerate = false
                    viewModel.checkAndLoadPlan(forceRegenerate = true)
                }) { Text("Regenerate") }
            },
            dismissButton = { TextButton(onClick = { confirmRegenerate = false }) { Text("Cancel") } }
        )
    }

    if (confirmReplan) {
        AlertDialog(
            onDismissRequest = { confirmReplan = false },
            title = { Text("Re-plan meals?") },
            text = { Text("This replaces this week's meals and any checked-off progress with new meals planned from your list.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmReplan = false
                    viewModel.planMealsFromList(onMealsPlanned)
                }) { Text("Re-plan") }
            },
            dismissButton = { TextButton(onClick = { confirmReplan = false }) { Text("Cancel") } }
        )
    }

    itemToEdit?.let { item ->
        EditQuantityDialog(
            item = item,
            onDismiss = { itemToEdit = null },
            onSave = { quantity ->
                viewModel.updateGroceryQuantity(item, quantity)
                itemToEdit = null
            }
        )
    }

    if (showAddItemDialog) {
        AddGroceryDialog(
            onDismiss = { showAddItemDialog = false },
            onAdd = { name, category, quantity ->
                viewModel.addCustomGrocery(name, category, quantity)
                showAddItemDialog = false
            }
        )
    }
}

@Composable
fun EditQuantityDialog(
    item: GroceryItem,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit
) {
    var quantity by remember { mutableStateOf(item.quantity) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Quantity for ${item.name}") },
        text = {
            OutlinedTextField(
                value = quantity,
                onValueChange = { quantity = it.take(100) },
                label = { Text("Quantity") },
                placeholder = { Text("e.g. 2 lb") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
        },
        confirmButton = { Button(onClick = { onSave(quantity) }) { Text("Save") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

@Composable
fun GroceryItemRow(
    item: GroceryItem,
    onToggle: (Boolean) -> Unit,
    onRemove: () -> Unit,
    onEditQuantity: () -> Unit
) {
    Card(
        colors = CardDefaults.cardColors(
            containerColor = if (item.isPurchased)
                MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
            else
                MaterialTheme.colorScheme.surface
        ),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
        ) {
            Checkbox(
                checked = item.isPurchased,
                onCheckedChange = onToggle
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = item.name,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = if (item.isPurchased) FontWeight.Normal else FontWeight.Medium,
                textDecoration = if (item.isPurchased) TextDecoration.LineThrough else TextDecoration.None,
                modifier = Modifier.weight(1f)
            )
            TextButton(onClick = onEditQuantity) {
                Text(
                    text = item.quantity.ifBlank { "+ qty" },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.outline
                )
            }
            IconButton(onClick = onRemove) {
                Icon(imageVector = Icons.Default.Close, contentDescription = "Remove ${item.name}")
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddGroceryDialog(
    onDismiss: () -> Unit,
    onAdd: (name: String, category: String, quantity: String) -> Unit
) {
    var name by remember { mutableStateOf("") }
    var quantity by remember { mutableStateOf("") }
    var category by remember { mutableStateOf("Produce") }
    var categoryExpanded by remember { mutableStateOf(false) }
    val categories = listOf("Produce", "Meats & Proteins", "Dairy & Substitutes", "Pantry", "Spices", "Staples", "Oils & Fats", "Snacks/Other")

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add Grocery Item") },
        text = {
            Column {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Item name") },
                    placeholder = { Text("e.g. Avocado") },
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(modifier = Modifier.height(8.dp))
                OutlinedTextField(
                    value = quantity,
                    onValueChange = { quantity = it.take(100) },
                    label = { Text("Quantity (optional)") },
                    placeholder = { Text("e.g. 3") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(modifier = Modifier.height(12.dp))
                ExposedDropdownMenuBox(expanded = categoryExpanded, onExpandedChange = { categoryExpanded = it }) {
                    OutlinedTextField(
                        value = category,
                        onValueChange = {},
                        readOnly = true,
                        label = { Text("Category") },
                        trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = categoryExpanded) },
                        modifier = Modifier.menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable).fillMaxWidth()
                    )
                    ExposedDropdownMenu(expanded = categoryExpanded, onDismissRequest = { categoryExpanded = false }) {
                        categories.forEach { cat ->
                            DropdownMenuItem(text = { Text(cat) }, onClick = {
                                category = cat
                                categoryExpanded = false
                            })
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { if (name.isNotBlank()) onAdd(name.trim(), category, quantity.trim()) },
                enabled = name.isNotBlank()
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
