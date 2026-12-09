package com.shilapi.xcertplay.obd.insight

import com.shilapi.xcertplay.obd.DtcEntry
import com.shilapi.xcertplay.obd.DtcReport
import org.junit.Assert.*
import org.junit.Test

class DtcCatalogTest {
    @Test fun misfireOnACylinder() {
        val info = DtcCatalog.describe("P0302")
        assertEquals("P0302", info.code)
        assertEquals("Falha de ignição no cilindro 2", info.title)
        assertEquals(AlertLevel.WARNING, info.level)
        assertTrue(info.known)
        assertEquals(
            listOf("Vela ou cabo de vela do cilindro 2", "Bobina de ignição (única, de 4 saídas)", "Bico injetor do cilindro 2"),
            info.causes,
        )
        assertTrue(info.advice, info.advice.contains("catalisador"))
    }

    @Test fun commonCodesOfEachRange() {
        val expected = mapOf(
            "P0106" to "Leitura incoerente do sensor MAP",
            "P0117" to "Sinal baixo da temperatura do motor",
            "P0122" to "Sinal baixo da posição da borboleta",
            "P0128" to "Motor abaixo da temperatura normal",
            "P0135" to "Aquecimento da sonda lambda dianteira",
            "P0171" to "Mistura pobre",
            "P0172" to "Mistura rica",
            "P0201" to "Bico injetor do cilindro 1",
            "P0266" to "Bico injetor do cilindro 2",
            "P0271" to "Bico injetor do cilindro 4",
            "P0300" to "Falha de ignição em vários cilindros",
            "P0304" to "Falha de ignição no cilindro 4",
            "P0325" to "Sensor de detonação",
            "P0335" to "Sensor de rotação do virabrequim",
            "P0340" to "Sensor de fase do comando de válvulas",
            "P0420" to "Catalisador com eficiência baixa",
            "P0441" to "Fluxo de purga do cânister incorreto",
            "P0442" to "Vazamento pequeno no sistema de vapores",
            "P0446" to "Respiro do cânister",
            "P0480" to "Comando da 1ª velocidade da ventoinha do radiador",
            "P0481" to "Comando da 2ª velocidade da ventoinha do radiador",
            "P0500" to "Sensor de velocidade do veículo",
            "P0505" to "Controle da marcha lenta",
            "P0506" to "Marcha lenta abaixo do esperado",
            "P0507" to "Marcha lenta acima do esperado",
            "P0562" to "Tensão do sistema elétrico baixa",
            "P0603" to "Memória permanente da central do motor",
        )
        for ((code, title) in expected) {
            val info = DtcCatalog.describe(code)
            assertEquals(code, title, info.title)
            assertTrue(code, info.known)
            assertTrue(code, info.causes.size in 1..3)
            assertTrue(code, info.advice.endsWith("."))
        }
        assertEquals(AlertLevel.CRITICAL, DtcCatalog.describe("P0217").level)
        assertEquals(AlertLevel.CRITICAL, DtcCatalog.describe("P0335").level)
        assertEquals(AlertLevel.INFO, DtcCatalog.describe("P0420").level)
        assertEquals(AlertLevel.INFO, DtcCatalog.describe("P0442").level)
        assertEquals("Resistor da 1ª velocidade da ventoinha queimado", DtcCatalog.describe("P0480").causes.first())
    }

    @Test fun everyKnownCodeIsWellFormed() {
        val codes = (100..699).map { "P%04d".format(it) } + listOf("U0001", "U0100", "U0121", "U0155")
        for (code in codes) {
            val info = DtcCatalog.describe(code)
            assertTrue(code, info.title.isNotBlank())
            assertTrue(code, info.advice.isNotBlank())
            assertTrue(code, info.causes.size <= 3)
            // Titles go inside parentheses in the check-engine message.
            if (info.known) assertFalse(code, info.title.contains('('))
        }
    }

    @Test fun fallbackByFamily() {
        fun check(code: String, title: String, level: AlertLevel) {
            val info = DtcCatalog.describe(code)
            assertFalse(code, info.known)
            assertEquals(code, title, info.title)
            assertEquals(code, level, info.level)
            assertEquals(emptyList<String>(), info.causes)
            assertNull(DtcCatalog.title(code))
        }
        check("P0199", "Medição de ar e combustível", AlertLevel.WARNING)
        check("P0305", "Ignição e falhas de combustão", AlertLevel.WARNING)
        check("P0499", "Controle de emissões", AlertLevel.WARNING)
        check("P0730", "Câmbio", AlertLevel.WARNING)
        check("P2187", "Motor (código genérico P2)", AlertLevel.WARNING)
        check("P1336", "Código do fabricante (motor)", AlertLevel.WARNING)
        check("P3000", "Código do fabricante (motor)", AlertLevel.WARNING)
        check("C0035", "Chassi (freios, ABS ou suspensão)", AlertLevel.WARNING)
        check("B1234", "Código do fabricante (carroceria)", AlertLevel.INFO)
        check("B0001", "Carroceria (airbag, travas ou conforto)", AlertLevel.INFO)
        check("U0073", "Rede de comunicação entre módulos", AlertLevel.WARNING)
        check("U1000", "Código do fabricante (rede)", AlertLevel.WARNING)
        check("XYZ", "Código desconhecido", AlertLevel.WARNING)
        // Input is trimmed and upper-cased.
        assertEquals("Mistura pobre", DtcCatalog.describe(" p0171 ").title)
        assertEquals("P0171", DtcCatalog.describe(" p0171 ").code)
    }

    @Test fun checkEngineAlertUsesTheTitles() {
        val feed = Feed()
        feed.insights.onDiagnostics(
            DtcReport(
                codes = listOf(DtcEntry("P0302", true, false), DtcEntry("P1336", true, false), DtcEntry("P0171", false, true)),
                milOn = true, dtcCount = 2, distanceWithMilKm = 38.0, monitors = emptyList(), freezeFrame = null, readAtMillis = feed.now,
            ),
        )
        val alert = feed.alerts().single()
        assertEquals("Luz de injeção acesa", alert.title)
        // Only confirmed codes; the manufacturer code has no title to add.
        assertEquals(
            "A central do motor acendeu a luz de injeção com os códigos P0302 (falha de ignição no cilindro 2), P1336: " +
                "leve o carro a uma oficina para diagnóstico.",
            alert.message,
        )
        assertEquals(listOf("P0302", "P1336"), feed.snapshot().diagnostics!!.confirmedCodes)
        assertEquals(listOf("P0171"), feed.snapshot().diagnostics!!.pendingCodes)
        // A clean read after a clear ends the alert.
        feed.insights.onDiagnostics(DtcReport(emptyList(), false, 0, 0.0, emptyList(), null, feed.now))
        assertEquals(emptyList<String>(), feed.alertKeys())
    }
}
