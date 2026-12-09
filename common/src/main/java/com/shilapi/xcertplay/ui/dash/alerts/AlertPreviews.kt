package com.shilapi.xcertplay.ui.dash.alerts

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import com.shilapi.xcertplay.car.CarInsightsHost
import com.shilapi.xcertplay.obd.ObdPids
import com.shilapi.xcertplay.obd.insight.AlertKind
import com.shilapi.xcertplay.obd.insight.AlertLevel
import com.shilapi.xcertplay.obd.insight.AlertThresholds
import com.shilapi.xcertplay.obd.insight.CarAlert
import com.shilapi.xcertplay.ui.dash.DashEnv
import com.shilapi.xcertplay.ui.dash.DashPreviewGroup

/** Sample alerts and readings, shaped like the mockups' curves. */
internal object AlertSamples {
    /** One sample every 5 s over [minutes], from [from] to [to] along [shape] (0..1 → 0..1). */
    fun history(pid: Int, minutes: Int, from: Float, to: Float, now: Long, shape: (Float) -> Float): List<CarInsightsHost.MetricSample> {
        val steps = minutes * 12
        return (0..steps).map { i ->
            val t = i / steps.toFloat()
            CarInsightsHost.MetricSample(now - (steps - i) * 5_000L, mapOf(pid to from + (to - from) * shape(t)))
        }
    }

    private fun smooth(t: Float, start: Float): Float {
        val x = ((t - start) / (1f - start)).coerceIn(0f, 1f)
        return x * x * (3 - 2 * x) * 0.85f + x * 0.15f
    }

    fun inputs(now: Long, history: List<CarInsightsHost.MetricSample> = emptyList(), thresholds: AlertThresholds = AlertThresholds()) =
        AlertInputs(snapshot = null, thresholds = thresholds, history = history, nowMillis = now)

    fun drivingBreak(now: Long) = CarAlert(AlertKind.DRIVING_BREAK, AlertLevel.INFO, "Pausa", "Duas horas dirigindo. Que tal uma pausa?", now)

    fun code(now: Long) = CarAlert(
        AlertKind.CHECK_ENGINE, AlertLevel.WARNING, "Luz de injeção acesa",
        "A central do motor acendeu a luz de injeção com o código P0302 (falha de ignição no cilindro 2): leve o carro a uma oficina para diagnóstico.",
        now,
    )

    fun charging(now: Long, critical: Boolean = false) = CarAlert(
        AlertKind.CHARGING_LOW, if (critical) AlertLevel.CRITICAL else AlertLevel.WARNING, "Bateria não está carregando",
        "Bateria em 12,8 V com o motor ligado: o alternador pode não estar carregando.", now,
    )

    fun overheat(now: Long) = CarAlert(
        AlertKind.COOLANT_CRITICAL, AlertLevel.CRITICAL, "Motor superaquecido",
        "Temperatura em 114 °C. Pare em local seguro e desligue o motor.", now,
    )

    fun warm(now: Long) = CarAlert(
        AlertKind.COOLANT_HIGH, AlertLevel.WARNING, "Motor esquentando",
        "Temperatura em 111 °C. Se passar de 115 °C, pare e desligue o motor.", now,
    )

    fun batteryFalling(now: Long, to: Float = 12.8f) = history(ObdPids.BATTERY_VOLTAGE, 20, 14.1f, to, now) { smooth(it, 0.15f) }

    fun coolantRising(now: Long, minutes: Int, to: Float) = history(0x05, minutes, 92f, to, now) { t -> t * t * 0.8f + t * 0.2f }

    /** The mockup's coolant lines (107 and 112 °C), so Alerta 5 reads as drawn. */
    val mockupThresholds = AlertThresholds(coolantWarnC = 107.0, coolantCriticalC = 112.0)
}

/** `--es dash_preview alert.info|alert.code|alert.battery|alert.coolant|alert.critical.moving|alert.critical.stopped|alert.critical.battery`. */
object AlertPreviews : DashPreviewGroup {
    override val names: List<String> = listOf(
        "alert.info",
        "alert.code",
        "alert.battery",
        "alert.coolant",
        "alert.critical.moving",
        "alert.critical.stopped",
        "alert.critical.battery",
    )

    @Composable
    override fun Content(name: String, env: DashEnv) {
        val now = remember { System.currentTimeMillis() }
        val s = AlertSamples
        when (name) {
            "alert.info" -> OverCarPlay {
                AlertBanner(AlertViews.of(s.drivingBreak(now), s.inputs(now)), onClose = {})
            }
            "alert.code" -> OverCarPlay {
                AlertBanner(AlertViews.of(s.code(now), s.inputs(now)), onClose = {})
            }
            "alert.battery" -> OverCarPlay(labelBottomEnd = true) {
                AlertCard(AlertViews.of(s.charging(now), s.inputs(now, s.batteryFalling(now))), onGotIt = {}, onLink = {})
            }
            "alert.coolant" -> OverCarPlay(labelBottomEnd = true) {
                AlertCard(AlertViews.of(s.warm(now), s.inputs(now, s.coolantRising(now, 20, 111f))), onGotIt = {}, onLink = {})
            }
            "alert.critical.moving" -> OverCarPlay {
                AlertBanner(AlertViews.of(s.overheat(now), s.inputs(now, s.coolantRising(now, 15, 113f))), onClose = {})
            }
            "alert.critical.stopped" -> CriticalScreen(
                AlertViews.of(s.overheat(now), s.inputs(now, s.coolantRising(now, 15, 114f), s.mockupThresholds)),
                onGotIt = {},
            )
            "alert.critical.battery" -> CriticalScreen(
                AlertViews.of(s.charging(now, critical = true), s.inputs(now, s.batteryFalling(now, 12.1f))),
                onGotIt = {},
            )
        }
    }
}

@Composable
internal fun OverCarPlay(labelBottomEnd: Boolean = false, content: @Composable BoxScope.() -> Unit) {
    Box(Modifier.fillMaxSize()) {
        CarPlayPlaceholder(labelBottomEnd = labelBottomEnd)
        content()
    }
}
