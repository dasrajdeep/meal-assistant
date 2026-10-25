package com.fiber.mymeals.data.drive

import android.content.Context
import com.fiber.mymeals.data.local.MealDatabase
import com.fiber.mymeals.data.model.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit

@Serializable
data class FullBackupData(
    val exportTimestamp: Long = System.currentTimeMillis(),
    val profile: UserProfile? = null,
    val weeklyPlans: List<WeeklyPlan> = emptyList(),
    val plannedMeals: List<PlannedMeal> = emptyList(),
    val groceryItems: List<GroceryItem> = emptyList(),
    val mealRecords: List<MealRecord> = emptyList(),
    val healthLogs: List<HealthLog> = emptyList(),
    val allergies: List<AllergyIntoleranceRecord> = emptyList()
)

@Serializable
data class DriveFileListResponse(
    val files: List<DriveFileItem> = emptyList()
)

@Serializable
data class DriveFileItem(
    val id: String,
    val name: String
)

class GoogleDriveService(
    private val context: Context,
    private val database: MealDatabase
) {
    private val client = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build()

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        prettyPrint = true
    }

    private val backupFileName = "MyMeals_Backup.json"

    suspend fun createBackupPayload(): String = withContext(Dispatchers.IO) {
        val profile = database.profileDao().getProfileSync()
        val plans = database.weeklyPlanDao().getAllPlans()
        val allPlannedMeals = mutableListOf<PlannedMeal>()
        val allGroceryItems = mutableListOf<GroceryItem>()
        for (plan in plans) {
            allPlannedMeals.addAll(database.plannedMealDao().getMealsForPlanSync(plan.id))
            allGroceryItems.addAll(database.groceryDao().getItemsForPlanSync(plan.id))
        }
        val mealRecords = database.mealRecordDao().getAllMealsSync()
        val healthLogs = database.healthDao().getAllLogsSync()
        val allergies = database.allergyDao().getAllAllergensSync()

        val backup = FullBackupData(
            profile = profile,
            weeklyPlans = plans,
            plannedMeals = allPlannedMeals,
            groceryItems = allGroceryItems,
            mealRecords = mealRecords,
            healthLogs = healthLogs,
            allergies = allergies
        )
        json.encodeToString(backup)
    }

    suspend fun restoreFromBackupJson(jsonString: String) = withContext(Dispatchers.IO) {
        val backup = json.decodeFromString<FullBackupData>(jsonString)

        backup.profile?.let { database.profileDao().saveProfile(it) }

        for (plan in backup.weeklyPlans) {
            database.weeklyPlanDao().insertPlan(plan)
        }
        if (backup.plannedMeals.isNotEmpty()) {
            database.plannedMealDao().insertMeals(backup.plannedMeals)
        }
        if (backup.groceryItems.isNotEmpty()) {
            database.groceryDao().insertItems(backup.groceryItems)
        }
        for (meal in backup.mealRecords) {
            database.mealRecordDao().insertMeal(meal)
        }
        for (health in backup.healthLogs) {
            database.healthDao().insertLog(health)
        }
        for (allergy in backup.allergies) {
            database.allergyDao().insertAllergen(allergy)
        }
    }

    /**
     * Uploads or updates the backup file in Google Drive AppData or Root folder using Google OAuth Access Token
     */
    suspend fun uploadToDrive(accessToken: String): Boolean = withContext(Dispatchers.IO) {
        if (accessToken.isBlank()) return@withContext false

        val payload = createBackupPayload()

        // 1. Check if backup file already exists
        val existingFileId = findExistingBackupFileId(accessToken)

        return@withContext if (existingFileId != null) {
            // Update existing file
            val request = Request.Builder()
                .url("https://www.googleapis.com/upload/drive/v3/files/$existingFileId?uploadType=media")
                .header("Authorization", "Bearer $accessToken")
                .patch(payload.toRequestBody("application/json".toMediaType()))
                .build()

            client.newCall(request).execute().use { it.isSuccessful }
        } else {
            // Create new multipart file
            val metadata = """{"name": "$backupFileName", "mimeType": "application/json"}"""
            val body = MultipartBody.Builder()
                .setType(MultipartBody.FORM)
                .addFormDataPart(
                    "metadata",
                    null,
                    metadata.toRequestBody("application/json; charset=UTF-8".toMediaType())
                )
                .addFormDataPart(
                    "file",
                    backupFileName,
                    payload.toRequestBody("application/json; charset=UTF-8".toMediaType())
                )
                .build()

            val request = Request.Builder()
                .url("https://www.googleapis.com/upload/drive/v3/files?uploadType=multipart")
                .header("Authorization", "Bearer $accessToken")
                .post(body)
                .build()

            client.newCall(request).execute().use { it.isSuccessful }
        }
    }

    /**
     * Restores backup from Google Drive
     */
    suspend fun downloadFromDrive(accessToken: String): Boolean = withContext(Dispatchers.IO) {
        if (accessToken.isBlank()) return@withContext false

        val fileId = findExistingBackupFileId(accessToken) ?: return@withContext false

        val request = Request.Builder()
            .url("https://www.googleapis.com/drive/v3/files/$fileId?alt=media")
            .header("Authorization", "Bearer $accessToken")
            .get()
            .build()

        client.newCall(request).execute().use { response ->
            if (response.isSuccessful) {
                val content = response.body?.string() ?: return@withContext false
                restoreFromBackupJson(content)
                true
            } else {
                false
            }
        }
    }

    private fun findExistingBackupFileId(accessToken: String): String? {
        val query = "name = '$backupFileName' and trashed = false"
        val request = Request.Builder()
            .url("https://www.googleapis.com/drive/v3/files?q=${query.replace(" ", "%20")}")
            .header("Authorization", "Bearer $accessToken")
            .get()
            .build()

        return try {
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return null
                val body = response.body?.string() ?: return null
                val list = json.decodeFromString<DriveFileListResponse>(body)
                list.files.firstOrNull()?.id
            }
        } catch (_: Exception) {
            null
        }
    }
}
