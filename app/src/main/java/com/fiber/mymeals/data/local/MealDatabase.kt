package com.fiber.mymeals.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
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
    version = 4,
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
        @Volatile
        private var INSTANCE: MealDatabase? = null

        fun getDatabase(context: Context): MealDatabase {
            return INSTANCE ?: synchronized(this) {
                val instance = Room.databaseBuilder(
                    context.applicationContext,
                    MealDatabase::class.java,
                    "mymeals_database"
                ).fallbackToDestructiveMigration(dropAllTables = true)
                    .build()
                INSTANCE = instance
                instance
            }
        }
    }
}
