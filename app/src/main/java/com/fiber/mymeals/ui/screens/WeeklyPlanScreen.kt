package com.fiber.mymeals.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AddComment
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import com.fiber.mymeals.data.model.MealType
import com.fiber.mymeals.data.model.PlannedMeal
import com.fiber.mymeals.ui.viewmodel.PlanViewModel
import com.fiber.mymeals.util.DateUtils

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WeeklyPlanScreen(
    viewModel: PlanViewModel,
    onNavigateToLogMeal: () -> Unit,
    modifier: Modifier = Modifier,
    onOpenGroceries: () -> Unit = {}
) {
    val activePlan by viewModel.activePlan.collectAsState()
    val plannedMeals by viewModel.plannedMeals.collectAsState()
    val selectedDayOffset by viewModel.selectedDayOffset.collectAsState()
    val isLoading by viewModel.isLoading.collectAsState()
    val loadingProgressMessage by viewModel.loadingProgressMessage.collectAsState()
    val customizingMealId by viewModel.customizingMealId.collectAsState()
    val errorMessage by viewModel.errorMessage.collectAsState()
    val eatingOutResults by viewModel.eatingOutResults.collectAsState()
    val searchingEatingOut by viewModel.searchingEatingOut.collectAsState()

    var mealToAdjust by remember { mutableStateOf<PlannedMeal?>(null) }
    val todayPlanOffset = activePlan?.let { DateUtils.getPlanDayOffsetForToday(it.weekStartDate) } ?: 0
    var selectedMealForRecipe by remember { mutableStateOf<PlannedMeal?>(null) }
    var confirmRebuild by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        viewModel.refresh()
    }

    LaunchedEffect(activePlan?.id) {
        if (activePlan != null && plannedMeals.isEmpty()) {
            viewModel.refresh()
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            text = "Weekly Meal Plan",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold
                        )
                        activePlan?.let {
                            Text(
                                text = "Week of ${DateUtils.formatDate(it.weekStartDate)} (Resets Saturday)",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                },
                actions = {
                    FilledTonalButton(
                        onClick = { if (activePlan == null) viewModel.checkAndLoadPlan(forceRegenerate = true, onSuccess = onOpenGroceries) else confirmRebuild = true },
                        enabled = !isLoading,
                        modifier = Modifier.padding(end = 8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Refresh,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(if (activePlan == null) "Build Grocery List" else "Rebuild Grocery List")
                    }
                }
            )
        },
        modifier = modifier
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            // Error banner
            errorMessage?.let { error ->
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp)
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = error,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(onClick = { viewModel.clearError() }) {
                            Text("Dismiss")
                        }
                    }
                }
            }

            // 7-day horizontal tab row (Saturday to Friday)
            val currentOffset = remember { DateUtils.getCurrentDayOffsetFromSaturday() }
            LazyRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 8.dp),
                contentPadding = PaddingValues(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items((0..6).toList()) { dayOffset ->
                    val isSelected = dayOffset == selectedDayOffset
                    val isToday = dayOffset == currentOffset
                    FilterChip(
                        selected = isSelected,
                        onClick = { viewModel.selectDay(dayOffset) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = MaterialTheme.colorScheme.primary,
                            selectedLabelColor = MaterialTheme.colorScheme.onPrimary,
                            containerColor = if (isToday) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface,
                            labelColor = if (isToday) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface
                        ),
                        border = FilterChipDefaults.filterChipBorder(
                            enabled = true,
                            selected = isSelected,
                            borderColor = if (isToday && !isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
                        ),
                        label = {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                modifier = Modifier.padding(horizontal = 4.dp, vertical = 6.dp)
                            ) {
                                Text(
                                    text = DateUtils.getShortDayLabel(dayOffset),
                                    fontWeight = if (isSelected || isToday) FontWeight.Bold else FontWeight.SemiBold,
                                    style = MaterialTheme.typography.labelLarge
                                )
                                if (isToday) {
                                    Surface(
                                        shape = RoundedCornerShape(4.dp),
                                        color = if (isSelected)
                                            MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.25f)
                                        else
                                            MaterialTheme.colorScheme.primary.copy(alpha = 0.15f),
                                        modifier = Modifier.padding(top = 2.dp)
                                    ) {
                                        Text(
                                            text = "Today",
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.ExtraBold,
                                            color = if (isSelected)
                                                MaterialTheme.colorScheme.onPrimary
                                            else
                                                MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp)
                                        )
                                    }
                                }
                            }
                        }
                    )
                }
            }

            // Live progress banner when batch task is actively generating
            if (isLoading) {
                Surface(
                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f),
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Column {
                            Text(
                                text = loadingProgressMessage,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                        }
                    }
                }
            }

            val mealsForDay = plannedMeals.filter { it.dayOfWeek == selectedDayOffset }
                .sortedBy { it.mealType.ordinal }

            if (mealsForDay.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(24.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        if (isLoading) {
                            CircularProgressIndicator(modifier = Modifier.size(36.dp))
                            Spacer(modifier = Modifier.height(12.dp))
                            Text(
                                text = loadingProgressMessage,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.primary
                            )
                        } else if (activePlan?.stage == "GROCERIES") {
                            Text(
                                text = "Your grocery list is ready",
                                style = MaterialTheme.typography.bodyLarge,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = "Review or edit it, then plan this week's meals from it.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Spacer(modifier = Modifier.height(12.dp))
                            Button(onClick = onOpenGroceries) {
                                Text("Review grocery list")
                            }
                            Spacer(modifier = Modifier.height(8.dp))
                            OutlinedButton(onClick = { viewModel.planMealsFromList() }) {
                                Text("Plan meals from this list")
                            }
                        } else {
                            Text(
                                text = "No meals planned for ${DateUtils.getDayLabel(selectedDayOffset)}",
                                style = MaterialTheme.typography.bodyLarge
                            )
                            Spacer(modifier = Modifier.height(12.dp))
                            Button(onClick = { viewModel.checkAndLoadPlan(forceRegenerate = true, onSuccess = onOpenGroceries) }) {
                                Text("Build Grocery List")
                            }
                        }
                    }
                }
            } else {
                LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 80.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        item {
                            Text(
                                text = DateUtils.getDayLabel(selectedDayOffset),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(top = 4.dp)
                            )
                            if (selectedDayOffset < todayPlanOffset) {
                                Text(
                                    text = "Past day: meals are read-only",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }

                        items(mealsForDay, key = { it.id }) { meal ->
                            val isBeingCustomized = customizingMealId == meal.id
                            MealCard(
                                meal = meal,
                                isUpdating = isBeingCustomized,
                                isPast = selectedDayOffset < todayPlanOffset,
                                onClick = {
                                    if (!isBeingCustomized) selectedMealForRecipe = meal
                                },
                                onCheckChanged = { checked ->
                                    if (checked && meal.adjustmentFeedback.isNullOrBlank()) {
                                        // Open adjustment prompt sheet
                                        mealToAdjust = meal
                                    } else {
                                        viewModel.toggleMealCompletion(meal, checked, meal.adjustmentFeedback)
                                    }
                                },
                                onAdjustClick = {
                                    mealToAdjust = meal
                                }
                            )
                        }
                    }
                }
            }
        }

    // Modal Sheet / Dialog for feedback and adjustments
    mealToAdjust?.let { meal ->
        MealAdjustmentDialog(
            meal = meal,
            onDismiss = { mealToAdjust = null },
            onSaveAndComplete = { feedback ->
                viewModel.toggleMealCompletion(meal, isCompleted = true, adjustmentFeedback = feedback)
                mealToAdjust = null
            },
            onRegenerateWithFeedback = { feedback ->
                viewModel.customizeMeal(meal, feedback) { updated ->
                    if (updated != null && selectedMealForRecipe?.id == updated.id) {
                        selectedMealForRecipe = updated
                    }
                }
                mealToAdjust = null
            }
        )
    }

    if (confirmRebuild) {
        AlertDialog(
            onDismissRequest = { confirmRebuild = false },
            title = { Text("Rebuild grocery list?") },
            text = { Text("This replaces your grocery list edits and this week's meals with a new list built from your preferences.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmRebuild = false
                    viewModel.checkAndLoadPlan(forceRegenerate = true, onSuccess = onOpenGroceries)
                }) { Text("Rebuild") }
            },
            dismissButton = { TextButton(onClick = { confirmRebuild = false }) { Text("Cancel") } }
        )
    }

    // Modal Bottom Sheet / Dialog for Recipe & Instructions
    selectedMealForRecipe?.let { meal ->
        RecipeDetailDialog(
            meal = meal,
            onDismiss = { selectedMealForRecipe = null },
            readOnly = meal.dayOfWeek < todayPlanOffset,
            eatingOutResults = eatingOutResults[viewModel.eatingOutKey(meal)].orEmpty(),
            isSearchingEatingOut = viewModel.eatingOutKey(meal) in searchingEatingOut,
            onFindEatingOut = { viewModel.findEatingOutAlternatives(meal) },
            onAdjust = {
                mealToAdjust = meal
            }
        )
    }
}

@Composable
fun MealCard(
    meal: PlannedMeal,
    isUpdating: Boolean = false,
    isPast: Boolean = false,
    onClick: () -> Unit,
    onCheckChanged: (Boolean) -> Unit,
    onAdjustClick: () -> Unit
) {
    Card(
        onClick = onClick,
        colors = CardDefaults.cardColors(
            containerColor = when {
                meal.isCompleted -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
                isPast -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)
                else -> MaterialTheme.colorScheme.surface
            }
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = if (meal.isCompleted || isPast) 0.dp else 2.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            if (isUpdating) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 8.dp)
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                    Spacer(modifier = Modifier.width(10.dp))
                    Text(
                        text = "Updating this meal with AI...",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.Medium
                    )
                }
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                Checkbox(
                    checked = meal.isCompleted,
                    onCheckedChange = onCheckChanged,
                    enabled = !isUpdating && !isPast
                )
                Spacer(modifier = Modifier.width(8.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = meal.mealType.name,
                            style = MaterialTheme.typography.labelSmall,
                            color = if (isPast) MaterialTheme.colorScheme.outline else MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.Bold
                        )
                        if (isPast) {
                            Spacer(modifier = Modifier.width(6.dp))
                            Surface(
                                shape = RoundedCornerShape(4.dp),
                                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
                            ) {
                                Text(
                                    text = "PAST",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.outline,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp)
                                )
                            }
                        }
                    }
                    Text(
                        text = meal.title,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = if (isPast) MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f) else MaterialTheme.colorScheme.onSurface,
                        textDecoration = if (meal.isCompleted) TextDecoration.LineThrough else TextDecoration.None
                    )
                }
                IconButton(
                    onClick = onAdjustClick,
                    enabled = !isUpdating && !isPast
                ) {
                    Icon(
                        imageVector = Icons.Default.AddComment,
                        contentDescription = "Adjust or Add Feedback",
                        tint = MaterialTheme.colorScheme.secondary
                    )
                }
            }

            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = meal.description,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            if (meal.ingredients.isNotEmpty()) {
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = "Ingredients: " + meal.ingredients.joinToString(", "),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.outline
                )
            }

            // Macros & Nutrition chips with fluid layout
            Spacer(modifier = Modifier.height(10.dp))
            OptIn(ExperimentalLayoutApi::class)
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                meal.prepTimeMinutes?.let {
                    NutritionBadge(label = "Prep: ${it}m")
                }
                meal.cookTimeMinutes?.let {
                    NutritionBadge(label = "Cook: ${it}m")
                }
                meal.estimatedCalories?.let {
                    NutritionBadge(label = "$it kcal")
                }
                meal.estimatedSugarGrams?.let {
                    NutritionBadge(label = "Sugar: ${it}g")
                }
                meal.estimatedProteinGrams?.let {
                    NutritionBadge(label = "Protein: ${it}g")
                }
            }

            if (meal.rationale.isNotBlank()) {
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = "💡 " + meal.rationale,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.tertiary
                )
            }

            // User adjustments feedback tag
            if (!meal.adjustmentFeedback.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(8.dp))
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Default.Check,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "Your adjustment: ${meal.adjustmentFeedback}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun NutritionBadge(label: String) {
    Surface(
        shape = RoundedCornerShape(6.dp),
        color = MaterialTheme.colorScheme.secondaryContainer,
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
        modifier = Modifier.padding(vertical = 2.dp)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
        )
    }
}

@Composable
fun MealAdjustmentDialog(
    meal: PlannedMeal,
    onDismiss: () -> Unit,
    onSaveAndComplete: (String) -> Unit,
    onRegenerateWithFeedback: (String) -> Unit
) {
    var feedbackText by remember { mutableStateOf(meal.adjustmentFeedback ?: "") }
    val quickOptions = listOf(
        "Make it spicier",
        "Higher protein",
        "Fewer carbs",
        "Faster recipe (<15m)",
        "Swap protein source",
        "Substituted ingredients",
        "Smaller portion",
        "Larger portion"
    )

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = "Customize or Adjust Meal",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .imePadding(),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                item {
                    Text(
                        text = "Update '${meal.title}' with your preferences (e.g. 'Make it dairy-free', 'Swap chicken for tofu', 'I want a soup instead'), or mark it as eaten with your notes.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                item {
                    // Quick choice chips in fluid wrapping layout
                    Text(
                        text = "Quick preference tags:",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    OptIn(ExperimentalLayoutApi::class)
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        quickOptions.forEach { option ->
                            SuggestionChip(
                                onClick = {
                                    feedbackText = if (feedbackText.isBlank()) option else "$feedbackText; $option"
                                },
                                label = { Text(option, style = MaterialTheme.typography.labelSmall) }
                            )
                        }
                    }
                }

                item {
                    OutlinedTextField(
                        value = feedbackText,
                        onValueChange = { feedbackText = it },
                        label = { Text("Meal Preferences / Feedback") },
                        placeholder = { Text("e.g. Swap rice for cauliflower rice, make it high protein, or suggest a quick pasta") },
                        modifier = Modifier.fillMaxWidth(),
                        minLines = 3
                    )
                }

                item {
                    Spacer(modifier = Modifier.height(8.dp))
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = {
                                if (feedbackText.isNotBlank()) {
                                    onRegenerateWithFeedback(feedbackText.trim())
                                }
                            },
                            enabled = feedbackText.isNotBlank(),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("Update Meal with AI")
                        }
                        OutlinedButton(
                            onClick = { onSaveAndComplete(feedbackText.trim()) },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("Mark as Eaten with Notes")
                        }
                        TextButton(
                            onClick = onDismiss,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("Cancel")
                        }
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = {}
    )
}

@Composable
fun RecipeDetailDialog(
    meal: PlannedMeal,
    onDismiss: () -> Unit,
    readOnly: Boolean = false,
    eatingOutResults: List<com.fiber.mymeals.data.remote.BackendEatingOutVenueDto> = emptyList(),
    isSearchingEatingOut: Boolean = false,
    onFindEatingOut: () -> Unit = {},
    onAdjust: () -> Unit
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                OptIn(ExperimentalLayoutApi::class)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = meal.mealType.name,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.Bold
                    )
                    if (readOnly) {
                        Surface(
                            shape = RoundedCornerShape(4.dp),
                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
                        ) {
                            Text(
                                text = "PAST DAY",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.outline,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp)
                            )
                        }
                    }
                }
                Text(
                    text = meal.title,
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold
                )
            }
        },
        text = {
            LazyColumn(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                item {
                    Text(
                        text = meal.description,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                item {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.35f),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text("Eat out instead", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                            Text(
                                "Nearby venues and order ideas based on your saved city or ZIP.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            OutlinedButton(onClick = onFindEatingOut, enabled = !isSearchingEatingOut) {
                                if (isSearchingEatingOut) {
                                    CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                                    Spacer(Modifier.width(8.dp))
                                    Text("Searching...")
                                } else {
                                    Text(if (eatingOutResults.isEmpty()) "Find nearby options" else "Search again")
                                }
                            }
                            if (isSearchingEatingOut) {
                                Text("Searching nearby restaurants...", style = MaterialTheme.typography.bodySmall)
                            } else if (eatingOutResults.isEmpty()) {
                                Text("Results will appear here. Set an eating-out search area in Profile & Health Goals.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            eatingOutResults.forEach { venue ->
                                HorizontalDivider()
                                Text(venue.name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                                val venueDetails = listOfNotNull(venue.venueType, venue.priceLevel, venue.address)
                                    .filter { it.isNotBlank() }
                                    .joinToString(" · ")
                                if (venueDetails.isNotBlank()) {
                                    Text(venueDetails, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                Text("Order idea (unverified): ${venue.orderIdea}", style = MaterialTheme.typography.bodySmall)
                                if (venue.rationale.isNotBlank()) {
                                    Text(venue.rationale, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                Text(venue.orderIdeaNotice, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline)
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    if (venue.googleMapsUrl.isNotBlank()) {
                                        TextButton(onClick = { openExternalUrl(context, venue.googleMapsUrl) }) { Text("Google Maps") }
                                    }
                                    if (venue.websiteUrl.isNotBlank()) {
                                        TextButton(onClick = { openExternalUrl(context, venue.websiteUrl) }) { Text("Website") }
                                    }
                                }
                            }
                        }
                    }
                }

                // Time, servings & nutrition tags in fluid layout
                item {
                    OptIn(ExperimentalLayoutApi::class)
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        meal.prepTimeMinutes?.let { NutritionBadge("Prep: ${it}m") }
                        meal.cookTimeMinutes?.let { NutritionBadge("Cook: ${it}m") }
                        meal.servings?.let { NutritionBadge("Servings: $it") }
                        meal.estimatedCalories?.let { NutritionBadge("$it kcal") }
                        meal.estimatedProteinGrams?.let { NutritionBadge("Protein: ${it}g") }
                        meal.estimatedCarbsGrams?.let { NutritionBadge("Carbs: ${it}g") }
                        meal.estimatedFatGrams?.let { NutritionBadge("Fat: ${it}g") }
                        meal.estimatedSugarGrams?.let { NutritionBadge("Sugar: ${it}g") }
                    }
                }

                // Ingredients
                item {
                    Text(
                        text = "🛒 Ingredients",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                }

                if (meal.ingredients.isEmpty()) {
                    item {
                        Text(
                            text = "No ingredients listed.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.outline
                        )
                    }
                } else {
                    items(meal.ingredients) { ing ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(vertical = 2.dp)
                        ) {
                            Text(
                                text = "• ",
                                color = MaterialTheme.colorScheme.primary,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = ing,
                                style = MaterialTheme.typography.bodyMedium
                            )
                        }
                    }
                }

                // Step-by-step Instructions
                item {
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "👨‍🍳 Cooking Instructions",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                }

                if (meal.instructions.isEmpty()) {
                    item {
                        Text(
                            text = "Prepare and cook according to ingredients. Tap 'Regenerate' on the plan to populate detailed AI instructions.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.outline
                        )
                    }
                } else {
                    items(meal.instructions.indices.toList()) { index ->
                        Row(
                            verticalAlignment = Alignment.Top,
                            modifier = Modifier.padding(vertical = 3.dp)
                        ) {
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.primaryContainer,
                                modifier = Modifier.size(24.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Text(
                                        text = "${index + 1}",
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.onPrimaryContainer
                                    )
                                }
                            }
                            Spacer(modifier = Modifier.width(10.dp))
                            Text(
                                text = meal.instructions[index],
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }

                if (meal.rationale.isNotBlank()) {
                    item {
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.4f),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = "💡 Health Rationale: ${meal.rationale}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onTertiaryContainer,
                                modifier = Modifier.padding(10.dp)
                            )
                        }
                    }
                }

                item {
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = onDismiss,
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("Close")
                        }
                        Button(
                            onClick = onAdjust,
                            enabled = !readOnly,
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("Customize")
                        }
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = {}
    )
}

private fun openExternalUrl(context: android.content.Context, url: String) {
    try {
        context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(url)))
    } catch (_: Exception) {
        // Ignore missing browser handlers; the venue details remain visible.
    }
}
