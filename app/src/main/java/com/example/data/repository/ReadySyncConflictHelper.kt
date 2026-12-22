package com.example.data.repository

import org.json.JSONArray
import org.json.JSONObject

/**
 * Utility helpers for Git-like 3-way conflict detection, semantic JSON comparison,
 * and friendly titles across all Ready collections.
 */
object ReadySyncConflictHelper {
    private val IGNORED_COMPARE_KEYS = setOf("id", "created_at", "updated_at", "createdAt", "updatedAt")

    fun extractTitle(collection: String, json: JSONObject?): String {
        if (json == null) return "$collection record"
        val candidate = listOf("name", "title", "label", "text", "callsign", "location")
            .firstNotNullOfOrNull { k -> json.optString(k, "").trim().takeIf { it.isNotBlank() } }
        return candidate ?: "$collection #${json.optLong("id", 0L)}"
    }

    fun jsonObjectsEquivalent(a: JSONObject, b: JSONObject): Boolean {
        val keys = (a.keys().asSequence() + b.keys().asSequence())
            .filter { it !in IGNORED_COMPARE_KEYS }
            .toSet()
        for (k in keys) {
            val va = normalizeValue(a.opt(k))
            val vb = normalizeValue(b.opt(k))
            if (va != vb) return false
        }
        return true
    }

    fun computeDiffFields(localObj: JSONObject?, hubObj: JSONObject?): List<String> {
        val keys = buildSet {
            localObj?.keys()?.forEachRemaining { if (it !in IGNORED_COMPARE_KEYS) add(it) }
            hubObj?.keys()?.forEachRemaining { if (it !in IGNORED_COMPARE_KEYS) add(it) }
        }
        return keys.filter { k ->
            val vl = normalizeValue(localObj?.opt(k))
            val vh = normalizeValue(hubObj?.opt(k))
            vl != vh
        }.sorted()
    }

    fun encodeDiffFields(fields: List<String>): String = JSONArray(fields).toString()

    fun friendlyFieldName(key: String): String =
        key.replace('_', ' ').replaceFirstChar { it.uppercase() }

    fun displayValue(raw: Any?): String {
        if (raw == null || raw == JSONObject.NULL) return "—"
        if (raw is JSONObject && raw.has("stops")) return "The line on the map"
        val s = raw.toString().trim()
        return if (s.isEmpty()) "—" else s
    }

    private fun normalizeValue(v: Any?): String {
        if (v == null || v == JSONObject.NULL) return ""
        return when (v) {
            is Number -> {
                val d = v.toDouble()
                if (d % 1.0 == 0.0) d.toLong().toString() else "%.4f".format(d).trimEnd('0').trimEnd('.')
            }
            is Boolean -> v.toString()
            else -> v.toString().trim()
        }
    }
}
