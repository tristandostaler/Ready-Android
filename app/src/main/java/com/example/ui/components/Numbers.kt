package com.example.ui.components

/** What was typed in a field for a number, with a point also when the keyboard only has a comma. */
fun decimalInput(text: String, signed: Boolean = false): String {
    // "1,234.5" and "1.234,5": the first one only separates thousands.
    val point = text.lastIndexOf('.')
    val comma = text.lastIndexOf(',')
    val plain = when {
        point < 0 || comma < 0 -> text
        point > comma -> text.replace(",", "")
        else -> text.replace(".", "")
    }
    return plain.replace(',', '.').filter { it.isDigit() || it == '.' || (signed && it == '-') }
}

/** A number for a field, exactly as it is kept: saving the form again must not change it. */
fun numberText(value: Double?): String = when {
    value == null -> ""
    value % 1.0 == 0.0 && kotlin.math.abs(value) < 1e15 -> value.toLong().toString()
    else -> value.toBigDecimal().toPlainString()
}
