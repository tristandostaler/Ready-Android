package com.example.data.model

import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import androidx.room.Relation
import java.util.concurrent.TimeUnit

enum class GuideCategory(val label: String) {
    WATER("Water"),
    SHELTER("Shelter"),
    FIRE("Fire"),
    MEDICAL("Medical"),
    COMMS("Comms"),
    EVACUATION("Evacuation"),
    FOOD("Food"),
    NAVIGATION("Navigation"),
    SANITATION("Sanitation")
}

enum class GuidePriority(val label: String) {
    CRITICAL("CRITICAL"),
    ESSENTIAL("ESSENTIAL"),
    FIELD_SKILL("FIELD SKILL")
}

data class GuideStep(
    val title: String,
    val detail: String
)

data class QuickRefEntry(
    val label: String,
    val value: String
)

@Entity(tableName = "survival_guides")
data class SurvivalGuideEntity(
    @PrimaryKey val id: String,
    val title: String,
    val subtitle: String,
    val category: String,
    val priority: String,
    val readMinutes: Int,
    val bannerKey: String,
    val keyRulesEncoded: String,
    val stepsEncoded: String,
    val quickRefEncoded: String,
    val isBookmarked: Boolean = false,
    val isReviewed: Boolean = false
) {
    fun guideCategory(): GuideCategory =
        GuideCategory.entries.find { it.name == category } ?: GuideCategory.WATER

    fun guidePriority(): GuidePriority =
        GuidePriority.entries.find { it.name == priority } ?: GuidePriority.ESSENTIAL

    fun keyRules(): List<String> =
        keyRulesEncoded.split("\n---\n").map { it.trim() }.filter { it.isNotEmpty() }

    fun steps(): List<GuideStep> =
        stepsEncoded.split("\n===\n").mapNotNull { raw ->
            val parts = raw.split("||", limit = 2)
            if (parts.size == 2) GuideStep(parts[0].trim(), parts[1].trim()) else null
        }

    fun quickReference(): List<QuickRefEntry> =
        quickRefEncoded.split("\n===\n").mapNotNull { raw ->
            val parts = raw.split("||", limit = 2)
            if (parts.size == 2) QuickRefEntry(parts[0].trim(), parts[1].trim()) else null
        }
}

enum class InventoryCategory(val label: String) {
    WATER("Water"),
    FOOD("Food"),
    MEDICAL("Medical"),
    GEAR("Gear & Tools"),
    POWER("Power & Light"),
    SHELTER("Shelter"),
    COMMS("Comms"),
    SANITATION("Sanitation")
}

enum class InventoryStatus(val label: String) {
    EXPIRED("EXPIRED"),
    EXPIRING_SOON("EXPIRING SOON"),
    LOW_STOCK("LOW STOCK"),
    STOCKED("STOCKED")
}

@Entity(tableName = "inventory_items")
data class InventoryItemEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val name: String,
    val category: String,
    val quantity: Int,
    val targetQuantity: Int,
    val unit: String,
    val location: String,
    val expirationMillis: Long? = null,
    val notes: String = "",
    val updatedAtMillis: Long = System.currentTimeMillis()
) {
    fun inventoryCategory(): InventoryCategory =
        InventoryCategory.entries.find { it.name == category } ?: InventoryCategory.GEAR

    fun daysUntilExpiration(nowMillis: Long = System.currentTimeMillis()): Long? {
        val exp = expirationMillis ?: return null
        return TimeUnit.MILLISECONDS.toDays(exp - nowMillis)
    }

    fun status(nowMillis: Long = System.currentTimeMillis()): InventoryStatus {
        val daysLeft = daysUntilExpiration(nowMillis)
        return when {
            daysLeft != null && daysLeft < 0L -> InventoryStatus.EXPIRED
            daysLeft != null && daysLeft <= 45L -> InventoryStatus.EXPIRING_SOON
            quantity < targetQuantity -> InventoryStatus.LOW_STOCK
            else -> InventoryStatus.STOCKED
        }
    }

    fun stockFraction(): Float {
        if (targetQuantity <= 0) return if (quantity > 0) 1f else 0f
        return (quantity.toFloat() / targetQuantity.toFloat()).coerceIn(0f, 1f)
    }
}

enum class ChecklistCategory(val label: String) {
    BUG_OUT("Bug-Out"),
    SHELTER("Shelter-in-Place"),
    POWER("Power Outage"),
    VEHICLE("Vehicle"),
    MEDICAL("Medical"),
    CUSTOM("Custom")
}

enum class ChecklistPriority(val label: String) {
    CRITICAL("CRITICAL"),
    RECOMMENDED("RECOMMENDED"),
    OPTIONAL("OPTIONAL")
}

@Entity(tableName = "emergency_checklists")
data class EmergencyChecklistEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val title: String,
    val description: String,
    val category: String,
    val isBuiltIn: Boolean = false,
    val createdAtMillis: Long = System.currentTimeMillis()
) {
    fun checklistCategory(): ChecklistCategory =
        ChecklistCategory.entries.find { it.name == category } ?: ChecklistCategory.CUSTOM
}

@Entity(
    tableName = "checklist_items",
    foreignKeys = [
        ForeignKey(
            entity = EmergencyChecklistEntity::class,
            parentColumns = ["id"],
            childColumns = ["checklistId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index(value = ["checklistId"])]
)
data class ChecklistItemEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val checklistId: Long,
    val title: String,
    val note: String = "",
    val priority: String = ChecklistPriority.RECOMMENDED.name,
    val isChecked: Boolean = false
) {
    fun checklistPriority(): ChecklistPriority =
        ChecklistPriority.entries.find { it.name == priority } ?: ChecklistPriority.RECOMMENDED
}

data class ChecklistWithItems(
    @Embedded val checklist: EmergencyChecklistEntity,
    @Relation(
        parentColumn = "id",
        entityColumn = "checklistId"
    )
    val items: List<ChecklistItemEntity>
) {
    val totalCount: Int get() = items.size
    val checkedCount: Int get() = items.count { it.isChecked }
    val criticalRemainingCount: Int
        get() = items.count { !it.isChecked && it.checklistPriority() == ChecklistPriority.CRITICAL }
    val progress: Float
        get() = if (items.isEmpty()) 0f else checkedCount.toFloat() / items.size.toFloat()
}

data class ReadinessSummary(
    val overallScorePercent: Int,
    val checklistPercent: Int,
    val inventoryHealthPercent: Int,
    val guidesReviewedCount: Int,
    val totalGuidesCount: Int,
    val expiredCount: Int,
    val expiringSoonCount: Int,
    val lowStockCount: Int,
    val totalWaterUnits: Int,
    val totalFoodItems: Int,
    val totalInventoryCount: Int
)
