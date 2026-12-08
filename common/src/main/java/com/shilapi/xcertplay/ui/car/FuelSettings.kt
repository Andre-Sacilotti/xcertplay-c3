package com.shilapi.xcertplay.ui.car

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.shilapi.xcertplay.host.R
import com.shilapi.xcertplay.obd.insight.InsightSnapshot
import com.shilapi.xcertplay.obd.insight.Refuel
import com.shilapi.xcertplay.ui.components.Banner
import com.shilapi.xcertplay.ui.components.BannerKind
import com.shilapi.xcertplay.ui.components.KeyValueList
import com.shilapi.xcertplay.ui.components.ListRow
import com.shilapi.xcertplay.ui.components.LvIconButton
import com.shilapi.xcertplay.ui.components.SectionHeader
import com.shilapi.xcertplay.ui.components.SettingsGroup
import com.shilapi.xcertplay.ui.i18n.tr
import com.shilapi.xcertplay.ui.theme.Space

/** Settings page "Combustível e viagens": tank, etanol vs gasolina, refuels and trips. */
@Composable
fun FuelSettings(
    snapshot: InsightSnapshot?,
    onRefuel: () -> Unit,
    onDeleteRefuel: (Refuel) -> Unit,
) {
    SectionHeader(tr("car.section.tank"))
    val tank = snapshot?.tank
    if (tank == null) {
        Banner(BannerKind.INFO, tr("car.tank.unknown.title"), body = tr("car.tank.unknown.body"), modifier = Modifier.padding(horizontal = Space.s4))
        Spacer(Modifier.height(Space.s3))
    }
    SettingsGroup {
        if (tank != null) {
            row {
                KeyValueList(
                    buildList {
                        add(tr("car.tank.level") to "${CarFormat.number(tank.liters, 1)} L (${CarFormat.number(tank.fraction * 100, 0)} %)")
                        tank.rangeKm?.let { add(tr("car.tank.range") to CarFormat.km(it)) }
                        add(tr("car.tank.blend") to tr("car.tank.blend.value", "value" to CarFormat.number(tank.ethanolFraction * 100, 0)))
                        snapshot.fuelLevelPercent?.let { add(tr("car.tank.sensor") to "${CarFormat.number(it, 0)} %") }
                        add(
                            tr("car.tank.calibration") to if (snapshot.calibrationSamples == 0) {
                                tr("car.tank.calibration.none")
                            } else {
                                tr(
                                    "car.tank.calibration.value",
                                    "value" to CarFormat.number(snapshot.fuelCalibration, 2),
                                    "count" to snapshot.calibrationSamples,
                                )
                            },
                        )
                    },
                )
            }
        }
        row {
            ListRow(
                headline = tr("car.refuel.button"),
                support = tr("car.refuel.support"),
                leadingIcon = R.drawable.ic_ms_local_gas_station,
                onClick = onRefuel,
            )
        }
    }

    // The card carries its own "Etanol ou gasolina?" title.
    Spacer(Modifier.height(Space.s4))
    FuelCard(snapshot?.fuel, Modifier.padding(horizontal = Space.s4).fillMaxWidth())

    val refuels = snapshot?.refuels.orEmpty()
    if (refuels.isNotEmpty()) {
        SectionHeader(tr("car.section.refuels"))
        SettingsGroup {
            refuels.take(MAX_ROWS).forEach { refuel ->
                row {
                    ListRow(
                        headline = "${CarFormat.dateTime(refuel.atMillis)} · ${CarFormat.number(refuel.liters, 1)} L ${CarFormat.fuel(refuel.fuel)}",
                        support = listOfNotNull(
                            CarFormat.money(refuel.totalReais),
                            CarFormat.money(refuel.pricePerLiter) + "/L",
                            if (refuel.fullTank) tr("car.refuel.full.short") else null,
                            refuel.odometerKm?.let { CarFormat.km(it) },
                        ).joinToString(" · "),
                        trailing = {
                            LvIconButton(R.drawable.ic_ms_delete, tr("car.refuel.delete"), { onDeleteRefuel(refuel) })
                        },
                    )
                }
            }
        }
    }

    SectionHeader(tr("car.section.trips"))
    val trips = snapshot?.trips.orEmpty()
    SettingsGroup {
        if (trips.isEmpty()) {
            row { ListRow(headline = tr("car.trip.none"), leadingIcon = R.drawable.ic_ms_route) }
        }
        trips.take(MAX_ROWS).forEach { trip ->
            row {
                ListRow(
                    headline = "${CarFormat.dateTime(trip.startMillis)} · ${CarFormat.km(trip.distanceKm)} · ${CarFormat.duration(trip.durationMillis)}",
                    support = listOfNotNull(
                        trip.kmPerLiter?.let { CarFormat.number(it, 1) + " km/L" },
                        trip.costReais?.let { CarFormat.money(it) },
                        tr("car.trip.max_speed", "value" to CarFormat.number(trip.maxSpeedKmh, 0)),
                        trip.maxCoolantC?.let { tr("car.trip.max_coolant", "value" to CarFormat.number(it, 0)) },
                    ).joinToString(" · "),
                )
            }
        }
    }
}

private const val MAX_ROWS = 30
