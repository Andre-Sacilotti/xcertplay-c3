package com.shilapi.xcertplay.ui.dash

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier

/** The kit on one screen (`--es dash_preview kit`): a reference for the screen groups. */
object KitPreview : DashPreviewGroup {
    override val names = listOf("kit")

    @Composable
    override fun Content(name: String, env: DashEnv) {
        val m = LocalDashMetrics.current
        var tab by remember { mutableStateOf(HistoryTab.TRIPS) }
        Box(Modifier.fillMaxSize()) {
            DashHeader("Dados do carro", "Histórico", onBack = {}, badge = "Parado") {
                TabPills(
                    listOf(HistoryTab.TRIPS to "Viagens", HistoryTab.CONSUMPTION to "Consumo", HistoryTab.SPENDING to "Gastos"),
                    tab, { tab = it },
                )
            }
            Column(Modifier.padding(start = m.d(72), top = m.d(124), end = m.d(72))) {
                Row(horizontalArrangement = Arrangement.spacedBy(m.d(48))) {
                    Figure("148 km", "esta semana")
                    Figure("9", "viagens")
                    Figure("~R$ 71", "combustível")
                    Figure("~8,7", "média", unit = "km/l")
                }
                Gap(20)
                Row(horizontalArrangement = Arrangement.spacedBy(m.d(32))) {
                    Column(Modifier.width(m.d(400))) {
                        Kicker("Última viagem")
                        Gap(8)
                        TrackMap(emptyList(), Modifier.width(m.d(320)).height(m.d(70)))
                        StatRow("Distância", "12,4", unit = "km")
                        StatRow("Consumo", "~8,6", unit = "km/l")
                        Gap(12)
                        LineChart(listOf(90f, 91f, 93f, 96f, 101f, 105f, 108f), Modifier.width(m.d(320)).height(m.d(60)), color = DashColors.Warn, references = listOf(103f))
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(m.d(12))) {
                        PillButton("Entendi", {}, style = PillStyle.PRIMARY)
                        PillButton("Reconectar", {}, icon = DashIcons.refresh)
                        PillButton("Sim, apagar", {}, style = PillStyle.DANGER)
                        Row(horizontalArrangement = Arrangement.spacedBy(m.d(12))) {
                            StateBadge("Parado")
                            Tag("parcial")
                            RoundIconButton(DashIcons.settings, "Ajustes", {})
                        }
                    }
                }
            }
        }
    }
}
