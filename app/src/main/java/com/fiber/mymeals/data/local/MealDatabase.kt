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
    version = 8,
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

        @Volatile
        private var INSTANCE: MealDatabase? = null

        fun getDatabase(context: Context): MealDatabase {
            return INSTANCE ?: synchronized(this) {
                val instance = Room.databaseBuilder(
                    context.applicationContext,
                    MealDatabase::class.java,
                    "mymeals_database"
                ).addMigrations(MIGRATION_7_8)
                    .fallbackToDestructiveMigration(dropAllTables = true)
                    .build()
                INSTANCE = instance
                instance
            }
        }
    }
}
