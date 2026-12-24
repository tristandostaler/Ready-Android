package com.example.data.model

import java.util.Calendar
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * Daily calorie and water needs per household member, ported from shtf-planner's server/nutrition.mjs
 * and calc.mjs so the phone shows the same numbers as the Hub.
 *
 * People: Schofield BMR (by sex and age band) × activity; infants use the IOM formula.
 * Dogs and cats: RER 70 × kg^0.75 × a life-stage / activity factor.
 */
object ReadyNutrition {
    val PEOPLE_KINDS = listOf("adult", "senior", "teen", "child", "infant")
    val PET_KINDS = listOf("dog", "cat", "other_pet")
    val ACTIVITY_LEVELS = listOf("low", "moderate", "high")

    data class KindDefault(val kcal: Int, val waterL: Double, val person: Boolean)

    val KIND_DEFAULTS = mapOf(
        "adult" to KindDefault(2200, 3.8, true),
        "senior" to KindDefault(1900, 3.8, true),
        "teen" to KindDefault(2400, 3.8, true),
        "child" to KindDefault(1600, 3.0, true),
        "infant" to KindDefault(800, 1.5, true),
        "dog" to KindDefault(900, 1.5, false),
        "cat" to KindDefault(250, 0.3, false),
        "other_pet" to KindDefault(200, 0.3, false)
    )

    private val CLIMATE_WATER = mapOf("temperate" to 1.0, "cold" to 1.0, "hot" to 1.5, "arid" to 1.5, "tropical" to 1.5)
    private val PAL = mapOf("low" to 1.4, "moderate" to 1.55, "high" to 1.75)
    private val DOG_FACTOR = mapOf("low" to 1.4, "moderate" to 1.6, "high" to 2.0)
    private val CAT_FACTOR = mapOf("low" to 1.0, "moderate" to 1.2, "high" to 1.6)
    private val OTHER_FACTOR = mapOf("low" to 1.5, "moderate" to 2.0, "high" to 2.5)
    private val KIND_AGE_YEARS = mapOf("infant" to 0.5, "child" to 7.0, "teen" to 15.0, "adult" to 35.0, "senior" to 70.0)

    // [upper age bound in years, a, b]: BMR = a × kg + b
    private val SCHOFIELD_MALE = listOf(
        Triple(3.0, 59.512, -30.4), Triple(10.0, 22.706, 504.3), Triple(18.0, 17.686, 658.2),
        Triple(30.0, 15.057, 692.2), Triple(60.0, 11.472, 873.1), Triple(Double.MAX_VALUE, 11.711, 587.7)
    )
    private val SCHOFIELD_FEMALE = listOf(
        Triple(3.0, 58.317, -31.1), Triple(10.0, 20.315, 485.9), Triple(18.0, 13.384, 692.6),
        Triple(30.0, 14.818, 486.6), Triple(60.0, 8.126, 845.6), Triple(Double.MAX_VALUE, 9.082, 658.5)
    )

    /** Whole months since a YYYY-MM-DD birth date, or null if missing, malformed or in the future. */
    fun ageMonthsFrom(birthDate: String?): Int? {
        val m = Regex("""^(\d{4})-(\d{2})-(\d{2})""").find(birthDate?.trim().orEmpty()) ?: return null
        val (y, mo, d) = m.destructured
        val now = Calendar.getInstance()
        val months = (now.get(Calendar.YEAR) - y.toInt()) * 12 +
            (now.get(Calendar.MONTH) + 1 - mo.toInt()) -
            (if (now.get(Calendar.DAY_OF_MONTH) < d.toInt()) 1 else 0)
        return months.takeIf { it >= 0 }
    }

    fun ageMonths(member: ReadyMember): Int? =
        ageMonthsFrom(member.birthDate) ?: member.age?.takeIf { it >= 0 }?.let { it * 12 }

    /** Life stage from age for people; pets keep their kind. */
    fun effectiveKind(member: ReadyMember, ageMonths: Int? = ageMonths(member)): String {
        if (member.kind in PET_KINDS || ageMonths == null) return member.kind
        val years = ageMonths / 12.0
        return when {
            years < 2 -> "infant"
            years < 13 -> "child"
            years < 18 -> "teen"
            years >= 65 -> "senior"
            else -> "adult"
        }
    }

    private fun schofieldBmr(sex: String, ageYears: Double, kg: Double): Double {
        fun f(table: List<Triple<Double, Double, Double>>): Double {
            val row = table.first { ageYears < it.first }
            return row.second * kg + row.third
        }
        return when (sex) {
            "male" -> f(SCHOFIELD_MALE)
            "female" -> f(SCHOFIELD_FEMALE)
            else -> (f(SCHOFIELD_MALE) + f(SCHOFIELD_FEMALE)) / 2.0
        }
    }

    enum class Basis { OVERRIDE, FORMULA, DEFAULT }

    data class Need(val kcal: Int, val waterL: Double, val kcalBasis: Basis, val kind: String, val ageMonths: Int?) {
        val isPerson: Boolean get() = kind !in PET_KINDS
    }

    /** Needs for one member, with the Hub's per-kind defaults (calc.mjs KIND_DEFAULTS) when nothing more is known. */
    fun need(member: ReadyMember, climate: String): Need {
        val months = ageMonths(member)
        val kind = effectiveKind(member, months)
        val def = KIND_DEFAULTS[kind] ?: KIND_DEFAULTS.getValue("adult")
        // The Hub takes the default calories from the kind as entered, and the water from the life stage.
        val kcalDefault = (KIND_DEFAULTS[member.kind] ?: def).kcal
        val (kcal, basis) = when {
            (member.caloriesPerDay ?: 0) > 0 -> member.caloriesPerDay!! to Basis.OVERRIDE
            else -> {
                val kg = member.weightKg ?: 0.0
                val raw = if (kg > 0.0 && kg < 1000.0) {
                    if (kind in PET_KINDS) petKcal(kind, member.activity, months, kg) else personKcal(member, kind, months, kg)
                } else null
                if (raw != null && raw.isFinite() && raw > 0.0) ((raw / 10.0).roundToInt() * 10) to Basis.FORMULA
                else kcalDefault to Basis.DEFAULT
            }
        }
        val climateFactor = CLIMATE_WATER[climate] ?: 1.0
        val water = member.waterLPerDay?.takeIf { it > 0.0 }
            ?: (Math.round(def.waterL * climateFactor * 100.0) / 100.0)
        return Need(kcal, water, basis, kind, months)
    }

    private fun personKcal(member: ReadyMember, kind: String, ageMonths: Int?, kg: Double): Double {
        val months = ageMonths ?: ((KIND_AGE_YEARS[kind] ?: 35.0) * 12).roundToInt()
        if (months < 12) return (89 * kg - 100) + (if (months < 4) 175 else if (months < 7) 56 else 22)
        return schofieldBmr(member.sex.lowercase(), months / 12.0, kg) * (PAL[member.activity] ?: PAL.getValue("moderate"))
    }

    private fun petKcal(kind: String, activity: String, ageMonths: Int?, kg: Double): Double {
        val rer = 70 * kg.pow(0.75)
        val a = if (activity in ACTIVITY_LEVELS) activity else "moderate"
        return when (kind) {
            "dog" -> rer * (if (ageMonths == null || ageMonths >= 12) DOG_FACTOR.getValue(a) else if (ageMonths < 4) 3.0 else 2.0)
            "cat" -> rer * (if (ageMonths == null || ageMonths >= 12) CAT_FACTOR.getValue(a) else if (ageMonths < 4) 2.5 else 2.0)
            else -> rer * OTHER_FACTOR.getValue(a)
        }
    }

    fun ageLabel(ageMonths: Int?): String? = when {
        ageMonths == null -> null
        ageMonths < 24 -> "$ageMonths mo"
        else -> "${ageMonths / 12} y"
    }
}

/** The member fields that drive calorie and water needs, as edited on the Household screen. */
data class MemberExtras(
    val birthDate: String? = null,
    val sex: String = "",
    val weightKg: Double? = null,
    val activity: String = "moderate",
    val caloriesPerDay: Int? = null,
    val waterLPerDay: Double? = null,
    val photo: com.example.data.repository.PhotoChange? = null
) {
    fun toJson(): org.json.JSONObject = org.json.JSONObject().apply {
        put("birth_date", birthDate?.trim()?.ifBlank { null } ?: org.json.JSONObject.NULL)
        put("sex", sex.ifBlank { null } ?: org.json.JSONObject.NULL)
        put("weight_kg", weightKg?.takeIf { it > 0.0 } ?: org.json.JSONObject.NULL)
        put("activity", activity.ifBlank { "moderate" })
        put("calories_per_day", caloriesPerDay?.takeIf { it > 0 } ?: org.json.JSONObject.NULL)
        put("water_l_per_day", waterLPerDay?.takeIf { it > 0.0 } ?: org.json.JSONObject.NULL)
        photo?.let {
            put("photo_id", it.id ?: org.json.JSONObject.NULL)
            // One photo at a time: this one replaces the one in the vault.
            if (it.id != null) put("photo_vault_id", org.json.JSONObject.NULL)
        }
    }

    companion object {
        fun from(m: ReadyMember) = MemberExtras(m.birthDate, m.sex, m.weightKg, m.activity, m.caloriesPerDay, m.waterLPerDay)
    }
}
