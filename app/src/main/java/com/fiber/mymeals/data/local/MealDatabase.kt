package com.fiber.mymeals.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.fiber.mymeals.data.model.*

@Database(
    entities = [
        WeeklyPlan::class,
        PlannedMeal::class,
        GroceryItem::class,
        MealRecord::class,
        HealthLog::class,
        AllergyIntoleranceRecord::class,
        UserProfile::class
    ],
    version = 15,
    exportSchema = false
)
@TypeConverters(Converters::class)
abstract class MealDatabase : RoomDatabase() {
    abstract fun weeklyPlanDao(): WeeklyPlanDao
    abstract fun plannedMealDao(): PlannedMealDao
    abstract fun groceryDao(): GroceryDao
    abstract fun mealRecordDao(): MealRecordDao
    abstract fun healthDao(): HealthDao
    abstract fun allergyDao(): AllergyDao
    abstract fun profileDao(): ProfileDao

    companion object {
        private val MIGRATION_7_8 = object : Migration(7, 8) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("""
                    CREATE TABLE user_profile_new (
                        id INTEGER NOT NULL PRIMARY KEY,
                        displayName TEXT NOT NULL,
                        email TEXT NOT NULL,
                        photoUrl TEXT,
                        lastIdToken TEXT,
                        primaryGoal TEXT NOT NULL,
                        nativeCuisine TEXT NOT NULL,
                        stapleFoods TEXT NOT NULL,
                        breakfastPreferences TEXT NOT NULL,
                        typicalIngredients TEXT NOT NULL,
                        preferredRecipeSources TEXT NOT NULL,
                        customNotes TEXT NOT NULL,
                        dailyCalorieTarget INTEGER
                    )
                """.trimIndent())
                db.execSQL("""
                    INSERT INTO user_profile_new (
                        id, displayName, email, photoUrl, lastIdToken, primaryGoal,
                        nativeCuisine, stapleFoods, breakfastPreferences, typicalIngredients,
                        preferredRecipeSources, customNotes, dailyCalorieTarget
                    )
                    SELECT id, displayName, email, photoUrl, lastIdToken, primaryGoal,
                        nativeCuisine, stapleFoods, breakfastPreferences, typicalIngredients,
                        preferredRecipeSources, customNotes, dailyCalorieTarget
                    FROM user_profile
                """.trimIndent())
                db.execSQL("DROP TABLE user_profile")
                db.execSQL("ALTER TABLE user_profile_new RENAME TO user_profile")
            }
        }

        private val MIGRATION_8_9 = object : Migration(8, 9) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE user_profile ADD COLUMN venueSearchArea TEXT NOT NULL DEFAULT ''")
            }
        }

        // SQLite DROP COLUMN needs API 34+, so rebuild the table without sourceUrl.
        private val MIGRATION_9_10 = object : Migration(9, 10) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("""
                    CREATE TABLE planned_meals_new (
                        id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        weeklyPlanId INTEGER NOT NULL,
                        dayOfWeek INTEGER NOT NULL,
                        mealType TEXT NOT NULL,
                        title TEXT NOT NULL,
                        description TEXT NOT NULL,
                        ingredients TEXT NOT NULL,
                        instructions TEXT NOT NULL,
                        prepTimeMinutes INTEGER,
                        cookTimeMinutes INTEGER,
                        servings INTEGER,
                        estimatedCalories INTEGER,
                        estimatedSugarGrams REAL,
                        estimatedProteinGrams REAL,
                        estimatedCarbsGrams REAL,
                        estimatedFatGrams REAL,
                        rationale TEXT NOT NULL,
                        isCompleted INTEGER NOT NULL,
                        adjustmentFeedback TEXT,
                        completedTimestamp INTEGER
                    )
                """.trimIndent())
                db.execSQL("""
                    INSERT INTO planned_meals_new (
                        id, weeklyPlanId, dayOfWeek, mealType, title, description, ingredients, instructions,
                        prepTimeMinutes, cookTimeMinutes, servings, estimatedCalories, estimatedSugarGrams,
                        estimatedProteinGrams, estimatedCarbsGrams, estimatedFatGrams, rationale, isCompleted,
                        adjustmentFeedback, completedTimestamp
                    )
                    SELECT id, weeklyPlanId, dayOfWeek, mealType, title, description, ingredients, instructions,
                        prepTimeMinutes, cookTimeMinutes, servings, estimatedCalories, estimatedSugarGrams,
                        estimatedProteinGrams, estimatedCarbsGrams, estimatedFatGrams, rationale, isCompleted,
                        adjustmentFeedback, completedTimestamp
                    FROM planned_meals
                """.trimIndent())
                db.execSQL("DROP TABLE planned_meals")
                db.execSQL("ALTER TABLE planned_meals_new RENAME TO planned_meals")
            }
        }

        // Databases created before updatedAt was added to the profile would otherwise be wiped.
        private val MIGRATION_10_11 = object : Migration(10, 11) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE user_profile ADD COLUMN updatedAt INTEGER NOT NULL DEFAULT 0")
            }
        }

        private val MIGRATION_11_12 = object : Migration(11, 12) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE user_profile ADD COLUMN maxGroceryItems INTEGER")
            }
        }

        private val MIGRATION_12_13 = object : Migration(12, 13) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE weekly_plans ADD COLUMN stage TEXT NOT NULL DEFAULT 'PLANNED'")
            }
        }

        internal val MIGRATION_13_14 = object : Migration(13, 14) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE grocery_items ADD COLUMN serverId INTEGER")
                db.execSQL("ALTER TABLE meal_records ADD COLUMN mealType TEXT")
            }
        }

        internal val MIGRATION_14_15 = object : Migration(14, 15) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE grocery_items ADD COLUMN isManual INTEGER NOT NULL DEFAULT 0")
            }
        }

        @Volatile
        private var INSTANCE: MealDatabase? = null

        fun getDatabase(context: Context): MealDatabase {
            return INSTANCE ?: synchronized(this) {
                val instance = Room.databaseBuilder(
                    context.applicationContext,
                    MealDatabase::class.java,
                    "mymeals_database"
                ).addMigrations(MIGRATION_7_8, MIGRATION_8_9, MIGRATION_9_10, MIGRATION_10_11, MIGRATION_11_12, MIGRATION_12_13, MIGRATION_13_14, MIGRATION_14_15)
                    .build()
                INSTANCE = instance
                instance
            }
        }
    }
}
