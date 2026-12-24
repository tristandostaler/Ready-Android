package com.example.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.example.data.model.SurvivalGuideEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface SurvivalGuideDao {
    @Query("SELECT * FROM survival_guides ORDER BY isBookmarked DESC, title ASC")
    fun getAllGuides(): Flow<List<SurvivalGuideEntity>>

    @Query("SELECT * FROM survival_guides WHERE id = :guideId")
    fun getGuideById(guideId: String): Flow<SurvivalGuideEntity?>

    @Query("SELECT * FROM survival_guides WHERE isBookmarked = 1 OR isReviewed = 1")
    suspend fun getMarked(): List<SurvivalGuideEntity>

    @Query("SELECT COUNT(*) FROM survival_guides")
    suspend fun countGuides(): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(guides: List<SurvivalGuideEntity>)

    @Query("UPDATE survival_guides SET isBookmarked = :bookmarked WHERE id = :guideId")
    suspend fun updateBookmarked(guideId: String, bookmarked: Boolean)

    @Query("UPDATE survival_guides SET isReviewed = :reviewed WHERE id = :guideId")
    suspend fun updateReviewed(guideId: String, reviewed: Boolean)
}
