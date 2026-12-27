package com.fiber.mymeals

import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.fiber.mymeals.data.local.MealDatabase
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class GroceryMigrationTest {
    @Test
    fun migrationAddsNullableColumnsWithoutRemovingRows() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val helper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(null)
                .callback(object : SupportSQLiteOpenHelper.Callback(13) {
                    override fun onCreate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                        db.execSQL("CREATE TABLE grocery_items (id INTEGER PRIMARY KEY, name TEXT NOT NULL)")
                        db.execSQL("CREATE TABLE meal_records (id INTEGER PRIMARY KEY, title TEXT NOT NULL)")
                        db.execSQL("INSERT INTO grocery_items VALUES (1, 'Rice')")
                        db.execSQL("INSERT INTO meal_records VALUES (2, 'Soup')")
                    }
                    override fun onUpgrade(db: androidx.sqlite.db.SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                }).build()
        )
        try {
            val database = helper.writableDatabase
            MealDatabase.MIGRATION_13_14.migrate(database)
            database.query("SELECT name, serverId FROM grocery_items WHERE id = 1").use {
                assertTrue(it.moveToFirst())
                assertEquals("Rice", it.getString(0))
                assertTrue(it.isNull(1))
            }
            MealDatabase.MIGRATION_14_15.migrate(database)
            database.query("SELECT name, isManual FROM grocery_items WHERE id = 1").use {
                assertTrue(it.moveToFirst())
                assertEquals("Rice", it.getString(0))
                assertEquals(0, it.getInt(1))
            }
            database.query("SELECT title, mealType FROM meal_records WHERE id = 2").use {
                assertTrue(it.moveToFirst())
                assertEquals("Soup", it.getString(0))
                assertTrue(it.isNull(1))
            }
        } finally {
            helper.close()
        }
    }
}