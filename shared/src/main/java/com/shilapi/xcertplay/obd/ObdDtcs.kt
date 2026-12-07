package com.shilapi.xcertplay.obd

/** A diagnostic trouble code such as "P0480". */
data class Dtc(val code: String) {
    /** Plain pt-BR meaning for common generic codes; null when unknown or manufacturer-specific. */
    val description: String? get() = ObdDtcs.describe(code)
}

/** Mode 03/07 reply parsing and driver-facing descriptions of generic codes. */
object ObdDtcs {
    /**
     * Parses a mode 03/07 reply. K-line/J1850: no count byte, 3 codes per frame, "0000" padding.
     * CAN: first byte after 43/47 is the count. Codes repeated by several frames or ECUs are
     * listed once.
     */
    fun parse(lines: List<String>, isCan: Boolean, mode: Int = 3): List<Dtc> {
        val service = 0x40 + mode
        val codes = LinkedHashSet<String>()
        for (message in ElmParser.messages(lines)) {
            if (message.isEmpty() || message[0] != service) continue
            var start = 1
            var end = message.size
            if (isCan) {
                if (message.size < 2) continue
                // The count guards against padding at the end of the last ISO-TP frame.
                end = minOf(message.size, 2 + message[1] * 2)
                start = 2
            }
            var index = start
            while (index + 1 < end) {
                val first = message[index]
                val second = message[index + 1]
                if (first != 0 || second != 0) codes.add(code(first, second))
                index += 2
            }
        }
        return codes.map { Dtc(it) }
    }

    /** Two DTC bytes as text: the top two bits pick P/C/B/U, the rest are hex digits. */
    internal fun code(first: Int, second: Int): String {
        val system = "PCBU"[first shr 6]
        return "%c%d%X%02X".format(system, (first shr 4) and 0x3, first and 0xF, second)
    }

    /** Plain Brazilian Portuguese for common generic codes; null if unknown. */
    fun describe(code: String): String? = DESCRIPTIONS[code.trim().uppercase()]

    // Only SAE J2012 generic meanings. P1xxx and other manufacturer ranges are deliberately absent:
    // the same number means different things on different makes.
    private val DESCRIPTIONS: Map<String, String> = mapOf(
        "P0100" to "Sensor de fluxo de ar (MAF): falha no circuito.",
        "P0101" to "Sensor de fluxo de ar (MAF): leitura fora do esperado. Pode ser sujeira no sensor ou entrada de ar falsa.",
        "P0102" to "Sensor de fluxo de ar (MAF): sinal baixo demais (fio solto ou sensor com defeito).",
        "P0103" to "Sensor de fluxo de ar (MAF): sinal alto demais.",
        "P0105" to "Sensor de pressão do coletor (MAP): falha no circuito.",
        "P0106" to "Sensor de pressão do coletor (MAP): leitura fora do esperado. Pode ser mangueira solta ou vazamento de vácuo.",
        "P0107" to "Sensor de pressão do coletor (MAP): sinal baixo demais.",
        "P0108" to "Sensor de pressão do coletor (MAP): sinal alto demais.",
        "P0110" to "Sensor de temperatura do ar admitido: falha no circuito.",
        "P0111" to "Sensor de temperatura do ar admitido: leitura fora do esperado.",
        "P0112" to "Sensor de temperatura do ar admitido: sinal baixo demais.",
        "P0113" to "Sensor de temperatura do ar admitido: sinal alto demais (muitas vezes conector solto).",
        "P0115" to "Sensor de temperatura do motor: falha no circuito. O marcador de temperatura pode mentir.",
        "P0116" to "Sensor de temperatura do motor: leitura fora do esperado.",
        "P0117" to "Sensor de temperatura do motor: sinal baixo demais.",
        "P0118" to "Sensor de temperatura do motor: sinal alto demais (muitas vezes conector solto).",
        "P0120" to "Sensor de posição da borboleta (TPS): falha no circuito. O motor pode falhar ou perder força.",
        "P0121" to "Sensor de posição da borboleta (TPS): leitura fora do esperado.",
        "P0122" to "Sensor de posição da borboleta (TPS): sinal baixo demais.",
        "P0123" to "Sensor de posição da borboleta (TPS): sinal alto demais.",
        "P0125" to "O motor demora para aquecer o suficiente para controlar a mistura. Pode ser válvula termostática.",
        "P0128" to "O motor fica abaixo da temperatura normal. Muitas vezes é a válvula termostática presa aberta.",
        "P0130" to "Sonda lambda dianteira (antes do catalisador): falha no circuito.",
        "P0131" to "Sonda lambda dianteira: tensão baixa demais.",
        "P0132" to "Sonda lambda dianteira: tensão alta demais.",
        "P0133" to "Sonda lambda dianteira: resposta lenta. Comum em sonda velha; aumenta o consumo.",
        "P0134" to "Sonda lambda dianteira: sem atividade.",
        "P0135" to "Sonda lambda dianteira: falha no aquecimento da sonda.",
        "P0136" to "Sonda lambda traseira (depois do catalisador): falha no circuito.",
        "P0137" to "Sonda lambda traseira: tensão baixa demais.",
        "P0138" to "Sonda lambda traseira: tensão alta demais.",
        "P0139" to "Sonda lambda traseira: resposta lenta.",
        "P0140" to "Sonda lambda traseira: sem atividade.",
        "P0141" to "Sonda lambda traseira: falha no aquecimento da sonda.",
        "P0171" to "Mistura pobre demais (falta combustível ou sobra ar). Causas comuns: entrada de ar falsa, bico sujo, bomba fraca.",
        "P0172" to "Mistura rica demais (sobra combustível). Causas comuns: bico pingando, sensor com defeito, filtro de ar entupido.",
        "P0174" to "Mistura pobre demais no banco 2.",
        "P0175" to "Mistura rica demais no banco 2.",
        "P0178" to "Sensor de composição do combustível (etanol/gasolina): sinal baixo demais.",
        "P0179" to "Sensor de composição do combustível (etanol/gasolina): sinal alto demais.",
        "P0201" to "Bico injetor do cilindro 1: falha no circuito.",
        "P0202" to "Bico injetor do cilindro 2: falha no circuito.",
        "P0203" to "Bico injetor do cilindro 3: falha no circuito.",
        "P0204" to "Bico injetor do cilindro 4: falha no circuito.",
        "P0217" to "Motor superaquecido. Pare assim que for seguro e desligue o motor.",
        "P0230" to "Bomba de combustível: falha no circuito de comando.",
        "P0300" to "Falhas de combustão em vários cilindros. Evite acelerar forte: pode danificar o catalisador.",
        "P0301" to "Falha de combustão no cilindro 1 (vela, cabo, bobina ou bico).",
        "P0302" to "Falha de combustão no cilindro 2 (vela, cabo, bobina ou bico).",
        "P0303" to "Falha de combustão no cilindro 3 (vela, cabo, bobina ou bico).",
        "P0304" to "Falha de combustão no cilindro 4 (vela, cabo, bobina ou bico).",
        "P0325" to "Sensor de detonação (batida de pino): falha no circuito. O motor pode perder força.",
        "P0326" to "Sensor de detonação: leitura fora do esperado.",
        "P0327" to "Sensor de detonação: sinal baixo demais.",
        "P0328" to "Sensor de detonação: sinal alto demais.",
        "P0335" to "Sensor de rotação (virabrequim): falha no circuito. O motor pode morrer ou não pegar.",
        "P0336" to "Sensor de rotação (virabrequim): leitura fora do esperado.",
        "P0340" to "Sensor de fase (comando de válvulas): falha no circuito. A partida pode demorar.",
        "P0341" to "Sensor de fase (comando de válvulas): leitura fora do esperado.",
        "P0351" to "Bobina de ignição A: falha no circuito.",
        "P0352" to "Bobina de ignição B: falha no circuito.",
        "P0353" to "Bobina de ignição C: falha no circuito.",
        "P0354" to "Bobina de ignição D: falha no circuito.",
        "P0400" to "Sistema EGR (recirculação de gases): falha no fluxo.",
        "P0401" to "Sistema EGR: fluxo insuficiente.",
        "P0402" to "Sistema EGR: fluxo excessivo.",
        "P0403" to "Sistema EGR: falha no circuito da válvula.",
        "P0420" to "Catalisador com eficiência baixa. O carro anda normalmente, mas polui mais.",
        "P0440" to "Sistema de vapores de combustível (cânister): falha.",
        "P0441" to "Sistema de vapores de combustível: fluxo de purga incorreto.",
        "P0442" to "Sistema de vapores de combustível: vazamento pequeno. Confira se a tampa do tanque está bem fechada.",
        "P0443" to "Válvula de purga do cânister: falha no circuito.",
        "P0444" to "Válvula de purga do cânister: circuito aberto.",
        "P0445" to "Válvula de purga do cânister: circuito em curto.",
        "P0455" to "Sistema de vapores de combustível: vazamento grande. Confira a tampa do tanque.",
        "P0480" to "Ventoinha do radiador (velocidade 1): falha no circuito de comando. Fique de olho na temperatura do motor, principalmente no trânsito.",
        "P0481" to "Ventoinha do radiador (velocidade 2): falha no circuito de comando. Fique de olho na temperatura do motor.",
        "P0482" to "Ventoinha do radiador (velocidade 3): falha no circuito de comando.",
        "P0483" to "Ventoinha do radiador: funcionamento não confere com o comando.",
        "P0500" to "Sensor de velocidade do veículo: falha. O velocímetro pode parar.",
        "P0501" to "Sensor de velocidade do veículo: leitura fora do esperado.",
        "P0505" to "Controle da marcha lenta: falha. A lenta pode oscilar ou o motor pode morrer.",
        "P0506" to "Marcha lenta mais baixa que o esperado.",
        "P0507" to "Marcha lenta mais alta que o esperado. Pode ser entrada de ar falsa ou corpo de borboleta sujo.",
        "P0560" to "Tensão elétrica do sistema: falha. Verifique bateria e alternador.",
        "P0561" to "Tensão elétrica do sistema instável. Verifique bateria, alternador e terminais.",
        "P0562" to "Tensão elétrica do sistema baixa. Bateria fraca ou alternador não está carregando.",
        "P0563" to "Tensão elétrica do sistema alta. Possível defeito no regulador do alternador.",
        "P0600" to "Falha na comunicação interna da central do motor.",
        "P0601" to "Central do motor: erro na memória (checksum).",
        "P0602" to "Central do motor: erro de programação.",
        "P0603" to "Central do motor: erro na memória permanente. Pode aparecer depois de desligar a bateria.",
        "P0604" to "Central do motor: erro na memória RAM.",
        "P0605" to "Central do motor: erro na memória ROM.",
        "P0606" to "Central do motor: falha no processador.",
        "P0650" to "Circuito da luz de injeção (MIL): falha.",
        "P0700" to "O câmbio automático registrou um defeito próprio; leia os códigos do câmbio.",
        "U0001" to "Rede CAN de alta velocidade: falha de comunicação.",
        "U0100" to "Sem comunicação com a central do motor.",
        "U0101" to "Sem comunicação com a central do câmbio.",
        "U0121" to "Sem comunicação com a central do ABS.",
        "U0155" to "Sem comunicação com o painel de instrumentos.",
    )
}
