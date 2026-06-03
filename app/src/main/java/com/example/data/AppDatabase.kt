package com.example.data

import android.content.Context
import androidx.room.*
import kotlinx.coroutines.flow.Flow

// --- Entities ---

@Entity(tableName = "user_profiles")
data class UserProfile(
    @PrimaryKey val id: Int = 1,
    val weight: Float = 70.0f,
    val height: Float = 170.0f,
    val age: Int = 25,
    val gender: String = "Laki-laki",
    val activityLevel: String = "Sedang",
    val calorieTarget: Float = 2100.0f,
    val proteinTarget: Float = 130.0f,
    val fatTarget: Float = 70.0f,
    val carbsTarget: Float = 240.0f,
    val onboarded: Boolean = false
)

@Entity(tableName = "food_entries")
data class FoodEntry(
    @PrimaryKey val entryId: String,
    val foodName: String,
    val mealType: String, // breakfast, lunch, dinner, snack
    val portionGram: Float,
    val calories: Float,
    val proteinG: Float,
    val fatG: Float,
    val carbsG: Float,
    val photoUri: String? = null,
    val loggedAt: Long = System.currentTimeMillis(),
    val source: String = "ai_scan" // ai_scan, barcode, manual, search
)

// --- DAOs ---

@Dao
interface UserProfileDao {
    @Query("SELECT * FROM user_profiles WHERE id = 1 LIMIT 1")
    fun getProfileFlow(): Flow<UserProfile?>

    @Query("SELECT * FROM user_profiles WHERE id = 1 LIMIT 1")
    suspend fun getProfile(): UserProfile?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertOrUpdateProfile(profile: UserProfile)
}

@Dao
interface FoodEntryDao {
    @Query("SELECT * FROM food_entries ORDER BY loggedAt DESC")
    fun getAllEntries(): Flow<List<FoodEntry>>

    @Query("SELECT * FROM food_entries WHERE loggedAt >= :startOfDay AND loggedAt <= :endOfDay ORDER BY loggedAt DESC")
    fun getEntriesForDay(startOfDay: Long, endOfDay: Long): Flow<List<FoodEntry>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertEntry(entry: FoodEntry)

    @Update
    suspend fun updateEntry(entry: FoodEntry)

    @Delete
    suspend fun deleteEntry(entry: FoodEntry)

    @Query("DELETE FROM food_entries WHERE entryId = :id")
    suspend fun deleteById(id: String)
}

// --- App Database ---

@Database(entities = [UserProfile::class, FoodEntry::class], version = 1, exportSchema = false)
abstract class AppDatabase : RoomDatabase() {
    abstract fun userProfileDao(): UserProfileDao
    abstract fun foodEntryDao(): FoodEntryDao

    companion object {
        @Volatile
        private var INSTANCE: AppDatabase? = null

        fun getDatabase(context: Context): AppDatabase {
            return INSTANCE ?: synchronized(this) {
                val instance = Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "caltrack_database"
                )
                .fallbackToDestructiveMigration()
                .build()
                INSTANCE = instance
                instance
            }
        }
    }
}

// --- Repository ---

class CalTrackRepository(private val db: AppDatabase) {
    val profileFlow: Flow<UserProfile?> = db.userProfileDao().getProfileFlow()
    val allEntriesFlow: Flow<List<FoodEntry>> = db.foodEntryDao().getAllEntries()

    suspend fun getProfile(): UserProfile {
        return db.userProfileDao().getProfile() ?: UserProfile()
    }

    suspend fun saveProfile(profile: UserProfile) {
        db.userProfileDao().insertOrUpdateProfile(profile)
    }

    fun getEntriesForDay(startOfDay: Long, endOfDay: Long): Flow<List<FoodEntry>> {
        return db.foodEntryDao().getEntriesForDay(startOfDay, endOfDay)
    }

    suspend fun insertFoodEntry(entry: FoodEntry) {
        db.foodEntryDao().insertEntry(entry)
    }

    suspend fun updateFoodEntry(entry: FoodEntry) {
        db.foodEntryDao().updateEntry(entry)
    }

    suspend fun deleteFoodEntry(entry: FoodEntry) {
        db.foodEntryDao().deleteEntry(entry)
    }

    suspend fun deleteFoodEntryById(id: String) {
        db.foodEntryDao().deleteById(id)
    }
}
