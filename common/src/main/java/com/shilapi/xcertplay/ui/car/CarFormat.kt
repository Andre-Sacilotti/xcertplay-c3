package com.shilapi.xcertplay.ui.car

import com.shilapi.xcertplay.obd.insight.FuelType
import com.shilapi.xcertplay.ui.i18n.tr
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Brazilian number formatting for the car screens: "1.234,5", "R$ 180,00". */
internal object CarFormat {
    private val locale = Locale("pt", "BR")

    fun number(value: Double, decimals: Int = 1): String =
        NumberFormat.getNumberInstance(locale).apply {
            minimumFractionDigits = decimals
            maximumFractionDigits = decimals
        }.format(value)

    fun money(value: Double): String = "R$ " + number(value, 2)

    fun km(value: Double): String = number(value, if (value < 100) 1 else 0) + " km"

    fun duration(millis: Long): String {
        val minutes = (millis / 60_000).coerceAtLeast(0)
        return if (minutes < 60) "$minutes min" else "${minutes / 60} h ${"%02d".format(minutes % 60)} min"
    }

    fun dateTime(millis: Long): String = SimpleDateFormat("dd/MM HH:mm", locale).format(Date(millis))

    fun date(millis: Long): String = SimpleDateFormat("dd/MM/yyyy", locale).format(Date(millis))

    fun fuel(type: FuelType): String = when (type) {
        FuelType.ETANOL -> tr("car.fuel.etanol")
        FuelType.GASOLINA -> tr("car.fuel.gasolina")
    }

    /** Parses what the keypad typed: "42,5" or "42.5". */
    fun parse(text: String): Double? = text.trim().replace(".", "").replace(',', '.').toDoubleOrNull()

    /** Inverse of [parse] for prefilling a field. */
    fun edit(value: Double, decimals: Int): String =
        if (decimals == 0) Math.round(value).toString() else "%.${decimals}f".format(Locale.US, value).replace('.', ',')
}
