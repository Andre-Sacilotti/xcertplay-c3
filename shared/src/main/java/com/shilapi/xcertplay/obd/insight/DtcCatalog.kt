package com.shilapi.xcertplay.obd.insight

/**
 * What a trouble code means for the driver. [causes] are the likely ones on a Citroën C3 1.4 8V
 * flex (speed-density engine with a MAP sensor, electronic throttle, one ignition coil with four
 * outputs and plug leads, two lambda probes, a radiator fan with a resistor for the low speed
 * and the cold-start gasolina reservoir), most likely first; they are hints, not a diagnosis.
 */
data class DtcInfo(
    val code: String,
    /** Short pt-BR title, e.g. "Falha de ignição no cilindro 2". */
    val title: String,
    val level: AlertLevel,
    /** One sentence on what to do now. */
    val advice: String,
    /** Up to three likely causes; empty when the code is too generic to guess. */
    val causes: List<String>,
    /** False when only the code family was recognised: [title] then names the system, not the fault. */
    val known: Boolean,
)

/**
 * pt-BR meanings of the common generic (SAE J2012) codes, with a fallback by code family for
 * everything else. Manufacturer codes (P1xxx, P3xxx and the B/C/U ranges) are never guessed: the
 * same number means different things on different makes.
 */
object DtcCatalog {
    fun describe(code: String): DtcInfo {
        val clean = code.trim().uppercase()
        val number = if (CODE.matches(clean)) clean else return unknown(clean)
        specific(number)?.let { return it }
        return family(number)
    }

    /** The title when the exact code is known; null for a family fallback. */
    fun title(code: String): String? = describe(code).takeIf { it.known }?.title

    private val CODE = Regex("[PCBU][0-9A-F]{4}")

    private class Entry(val title: String, val level: AlertLevel, val advice: String, val causes: List<String>)

    private fun specific(code: String): DtcInfo? {
        val entry = ENTRIES[code] ?: generated(code) ?: return null
        return DtcInfo(code, entry.title, entry.level, entry.advice, entry.causes.take(3), known = true)
    }

    // ---- Advice shared by several codes ----

    private const val GARAGE = "Dá para rodar normalmente; leve o carro a uma oficina quando puder."
    private const val GENTLE = "Evite exigir do motor e leve o carro a uma oficina logo."
    private const val SOON = "O motor pode perder força ou falhar: leve o carro a uma oficina logo."
    private const val NOT_URGENT = "Não é urgente: o carro anda normalmente, mas confira na próxima revisão."

    private val WARNING = AlertLevel.WARNING
    private val INFO = AlertLevel.INFO
    private val CRITICAL = AlertLevel.CRITICAL

    private val ENTRIES: Map<String, Entry> = buildMap {
        // P0100-P0199: air and fuel metering.
        val maf = Entry(
            "Sensor de fluxo de ar MAF", INFO,
            "O C3 1.4 mede o ar pelo sensor MAP; confirme a leitura com um scanner antes de trocar peças.",
            listOf("Conector ou chicote do sensor de pressão e temperatura do ar", "Entrada de ar falsa no coletor", "Central do motor com programação errada"),
        )
        for (code in listOf("P0100", "P0101", "P0102", "P0103", "P0104")) put(code, maf)
        val map = listOf("Mangueira de vácuo solta ou rachada", "Conector do sensor MAP solto ou oxidado", "Sensor MAP com defeito")
        put("P0105", Entry("Sensor de pressão do coletor MAP", WARNING, SOON, map))
        put("P0106", Entry("Leitura incoerente do sensor MAP", WARNING, SOON, listOf("Entrada de ar falsa ou mangueira de vácuo solta", "Sensor MAP sujo ou com defeito", "Corpo de borboleta sujo")))
        put("P0107", Entry("Sinal baixo do sensor MAP", WARNING, SOON, map.reversed()))
        put("P0108", Entry("Sinal alto do sensor MAP", WARNING, SOON, map.reversed()))
        put("P0109", Entry("Sinal intermitente do sensor MAP", WARNING, SOON, map.drop(1) + map.first()))
        val intake = listOf("Conector do sensor de pressão e temperatura do ar", "Chicote do sensor danificado", "Sensor com defeito")
        put("P0110", Entry("Sensor de temperatura do ar", INFO, GARAGE, intake))
        put("P0111", Entry("Leitura incoerente da temperatura do ar", INFO, GARAGE, intake.reversed()))
        put("P0112", Entry("Sinal baixo da temperatura do ar", INFO, GARAGE, intake))
        put("P0113", Entry("Sinal alto da temperatura do ar", INFO, GARAGE, intake))
        put("P0114", Entry("Sinal intermitente da temperatura do ar", INFO, GARAGE, intake))
        val coolantAdvice = "A temperatura que o app mostra pode estar errada: acompanhe o marcador do painel e evite trânsito pesado."
        val coolantCauses = listOf("Conector do sensor de temperatura oxidado ou solto", "Sensor de temperatura do motor com defeito", "Nível baixo do líquido de arrefecimento")
        put("P0115", Entry("Sensor de temperatura do motor", WARNING, coolantAdvice, coolantCauses))
        put("P0116", Entry("Leitura incoerente da temperatura do motor", WARNING, coolantAdvice, listOf("Válvula termostática presa", "Sensor de temperatura do motor com defeito", "Nível baixo do líquido de arrefecimento")))
        put("P0117", Entry("Sinal baixo da temperatura do motor", WARNING, coolantAdvice, coolantCauses))
        put("P0118", Entry("Sinal alto da temperatura do motor", WARNING, coolantAdvice, coolantCauses))
        put("P0119", Entry("Sinal intermitente da temperatura do motor", WARNING, coolantAdvice, coolantCauses))
        val throttle = listOf("Corpo de borboleta sujo ou com defeito", "Conector do corpo de borboleta", "Chicote do corpo de borboleta danificado")
        val throttleAdvice = "O motor pode entrar em modo de emergência e perder força: dirija com calma até a oficina."
        put("P0120", Entry("Sensor de posição da borboleta", WARNING, throttleAdvice, throttle))
        put("P0121", Entry("Leitura incoerente da posição da borboleta", WARNING, throttleAdvice, throttle))
        put("P0122", Entry("Sinal baixo da posição da borboleta", WARNING, throttleAdvice, throttle.drop(1) + throttle.first()))
        put("P0123", Entry("Sinal alto da posição da borboleta", WARNING, throttleAdvice, throttle.drop(1) + throttle.first()))
        put("P0124", Entry("Sinal intermitente da posição da borboleta", WARNING, throttleAdvice, throttle.drop(1) + throttle.first()))
        val thermostat = listOf("Válvula termostática presa aberta", "Sensor de temperatura do motor", "Nível baixo do líquido de arrefecimento")
        put("P0125", Entry("Motor demora a aquecer", INFO, "Aumenta o consumo; troque a válvula termostática na próxima revisão.", thermostat))
        put("P0128", Entry("Motor abaixo da temperatura normal", INFO, "Aumenta o consumo; troque a válvula termostática na próxima revisão.", thermostat))
        val front = listOf("Sonda lambda dianteira gasta", "Conector ou chicote da sonda", "Furo no escapamento antes da sonda")
        val frontAdvice = "O consumo pode subir; leve o carro a uma oficina quando puder."
        put("P0130", Entry("Sonda lambda dianteira", WARNING, frontAdvice, front))
        put("P0131", Entry("Sinal baixo da sonda lambda dianteira", WARNING, frontAdvice, listOf("Entrada de ar falsa ou furo no escapamento", "Sonda lambda dianteira gasta", "Conector ou chicote da sonda")))
        put("P0132", Entry("Sinal alto da sonda lambda dianteira", WARNING, frontAdvice, front))
        put("P0133", Entry("Sonda lambda dianteira lenta", WARNING, frontAdvice, listOf("Sonda lambda dianteira gasta", "Combustível de má qualidade", "Furo no escapamento antes da sonda")))
        put("P0134", Entry("Sonda lambda dianteira sem sinal", WARNING, frontAdvice, front.drop(1) + front.first()))
        val heater = listOf("Resistência de aquecimento da sonda queimada", "Fusível ou relé da sonda", "Conector ou chicote da sonda")
        put("P0135", Entry("Aquecimento da sonda lambda dianteira", INFO, NOT_URGENT, heater))
        val rear = listOf("Sonda lambda traseira gasta", "Conector ou chicote da sonda traseira", "Catalisador desgastado")
        put("P0136", Entry("Sonda lambda traseira", INFO, NOT_URGENT, rear))
        put("P0137", Entry("Sinal baixo da sonda lambda traseira", INFO, NOT_URGENT, listOf("Furo no escapamento perto da sonda traseira", "Sonda lambda traseira gasta", "Conector ou chicote da sonda traseira")))
        put("P0138", Entry("Sinal alto da sonda lambda traseira", INFO, NOT_URGENT, rear))
        put("P0139", Entry("Sonda lambda traseira lenta", INFO, NOT_URGENT, rear))
        put("P0140", Entry("Sonda lambda traseira sem sinal", INFO, NOT_URGENT, rear.take(2) + "Fusível da sonda"))
        put("P0141", Entry("Aquecimento da sonda lambda traseira", INFO, NOT_URGENT, heater))
        put("P0170", Entry("Correção de mistura fora do limite", WARNING, frontAdvice, listOf("Entrada de ar falsa", "Bicos injetores sujos", "Pressão de combustível incorreta")))
        put(
            "P0171",
            Entry(
                "Mistura pobre", WARNING,
                "O motor pode falhar e perder força; se apareceu logo depois de abastecer, rode uns 10 km para a central se adaptar.",
                listOf("Entrada de ar falsa (mangueira ou junta do coletor)", "Bomba ou filtro de combustível com pressão baixa", "Bicos injetores sujos"),
            ),
        )
        put(
            "P0172",
            Entry(
                "Mistura rica", WARNING, frontAdvice,
                listOf("Bico injetor pingando", "Sensor MAP ou de temperatura lendo errado", "Válvula de purga do cânister presa aberta"),
            ),
        )
        put("P0173", Entry("Correção de mistura fora do limite no banco 2", INFO, GARAGE, emptyList()))
        put("P0174", Entry("Mistura pobre no banco 2", INFO, GARAGE, emptyList()))
        put("P0175", Entry("Mistura rica no banco 2", INFO, GARAGE, emptyList()))
        val flex = listOf("Chicote do sensor de combustível", "Sensor de composição do combustível", "Central do motor")
        for (code in listOf("P0176", "P0177", "P0178", "P0179")) put(code, Entry("Sensor de composição do combustível", INFO, GARAGE, flex))
        put("P0180", Entry("Sensor de temperatura do combustível", INFO, GARAGE, listOf("Conector do sensor", "Sensor com defeito", "Chicote danificado")))
        put("P0190", Entry("Sensor de pressão de combustível", WARNING, SOON, listOf("Conector do sensor", "Sensor de pressão com defeito", "Bomba de combustível fraca")))

        // P0200-P0299: injection.
        put("P0200", Entry("Circuito dos bicos injetores", WARNING, GENTLE, listOf("Chicote dos bicos danificado", "Relé principal da injeção", "Central do motor")))
        put("P0217", Entry("Motor superaquecido", CRITICAL, "Pare em local seguro e desligue o motor; não abra o reservatório quente.", listOf("Ventoinha do radiador não liga", "Vazamento ou falta de líquido de arrefecimento", "Válvula termostática presa fechada")))
        put("P0219", Entry("Rotação acima do limite", WARNING, "Evite esticar as marchas; se aconteceu sem você acelerar, leve a uma oficina.", listOf("Marcha reduzida em velocidade alta", "Sensor de rotação", "Corpo de borboleta travado")))
        val pump = listOf("Relé da bomba de combustível", "Fusível da bomba", "Bomba de combustível com defeito")
        put("P0230", Entry("Circuito da bomba de combustível", WARNING, "O motor pode apagar e não pegar: leve o carro a uma oficina logo.", pump))
        put("P0231", Entry("Sinal baixo no circuito da bomba de combustível", WARNING, "O motor pode apagar e não pegar: leve o carro a uma oficina logo.", pump))
        put("P0232", Entry("Sinal alto no circuito da bomba de combustível", WARNING, "O motor pode apagar e não pegar: leve o carro a uma oficina logo.", pump))

        // P0300-P0399: ignition and misfire.
        put(
            "P0300",
            Entry(
                "Falha de ignição em vários cilindros", WARNING,
                "Evite exigir do motor: a falha pode danificar o catalisador.",
                listOf("Velas ou cabos de vela gastos", "Bobina de ignição (única, de 4 saídas)", "Combustível adulterado ou pressão de combustível baixa"),
            ),
        )
        for (cylinder in 1..4) {
            put(
                "P030$cylinder",
                Entry(
                    "Falha de ignição no cilindro $cylinder", WARNING,
                    "Evite exigir do motor: a falha pode danificar o catalisador.",
                    listOf("Vela ou cabo de vela do cilindro $cylinder", "Bobina de ignição (única, de 4 saídas)", "Bico injetor do cilindro $cylinder"),
                ),
            )
        }
        val knock = listOf("Sensor de detonação solto ou mal apertado", "Conector ou chicote do sensor", "Sensor de detonação com defeito")
        val knockAdvice = "A central atrasa a ignição e o motor perde força; use combustível de boa procedência e leve a uma oficina."
        for (code in listOf("P0325", "P0326", "P0327", "P0328", "P0329")) {
            put(code, Entry(if (code == "P0325") "Sensor de detonação" else "Sinal do sensor de detonação", WARNING, knockAdvice, knock))
        }
        val crank = listOf("Sensor de rotação sujo ou com defeito", "Conector ou chicote do sensor de rotação", "Roda fônica do volante danificada")
        val crankAdvice = "O motor pode apagar e não pegar de novo: vá direto a uma oficina e evite estradas."
        put("P0335", Entry("Sensor de rotação do virabrequim", CRITICAL, crankAdvice, crank))
        put("P0336", Entry("Sinal incoerente do sensor de rotação", WARNING, crankAdvice, crank))
        put("P0337", Entry("Sinal baixo do sensor de rotação", WARNING, crankAdvice, crank))
        put("P0338", Entry("Sinal alto do sensor de rotação", WARNING, crankAdvice, crank))
        put("P0339", Entry("Sinal intermitente do sensor de rotação", WARNING, crankAdvice, crank.drop(1) + crank.first()))
        val cam = listOf("Conector ou chicote do sensor de fase", "Sensor de fase com defeito", "Correia dentada fora do ponto")
        val camAdvice = "A partida pode demorar e o consumo subir; leve o carro a uma oficina logo."
        put("P0340", Entry("Sensor de fase do comando de válvulas", WARNING, camAdvice, cam))
        put("P0341", Entry("Sinal incoerente do sensor de fase", WARNING, camAdvice, listOf("Correia dentada fora do ponto ou gasta", "Sensor de fase com defeito", "Conector do sensor de fase")))
        put("P0342", Entry("Sinal baixo do sensor de fase", WARNING, camAdvice, cam))
        put("P0343", Entry("Sinal alto do sensor de fase", WARNING, camAdvice, cam))
        put("P0344", Entry("Sinal intermitente do sensor de fase", WARNING, camAdvice, cam))
        val coil = listOf("Bobina de ignição (única, de 4 saídas)", "Conector da bobina", "Chicote da bobina danificado")
        put("P0350", Entry("Circuito da bobina de ignição", WARNING, "Evite exigir do motor: a falha pode danificar o catalisador.", coil))
        for ((index, output) in listOf("A", "B", "C", "D").withIndex()) {
            put("P035${index + 1}", Entry("Circuito da bobina de ignição, saída $output", WARNING, "Evite exigir do motor: a falha pode danificar o catalisador.", coil))
        }

        // P0400-P0499: emissions.
        for (code in listOf("P0400", "P0401", "P0402", "P0403", "P0404", "P0405", "P0406")) {
            put(code, Entry("Recirculação de gases EGR", INFO, "O C3 1.4 não usa EGR; confirme a leitura com um scanner.", emptyList()))
        }
        val catalyst = listOf("Catalisador desgastado", "Sonda lambda traseira com defeito", "Falhas de ignição antigas que danificaram o catalisador")
        val catalystAdvice = "O carro anda normalmente, mas polui mais; confira as sondas antes de trocar o catalisador."
        put("P0420", Entry("Catalisador com eficiência baixa", INFO, catalystAdvice, catalyst))
        put("P0421", Entry("Catalisador com eficiência baixa no aquecimento", INFO, catalystAdvice, catalyst))
        put("P0422", Entry("Catalisador principal com eficiência baixa", INFO, catalystAdvice, catalyst))
        val purge = listOf("Válvula de purga do cânister", "Conector ou chicote da válvula", "Mangueiras do cânister rachadas ou soltas")
        val evapAdvice = "Não afeta a direção; pode haver cheiro de combustível. Confira a tampa do tanque."
        put("P0440", Entry("Sistema EVAP de vapores do tanque", INFO, evapAdvice, listOf("Tampa do tanque mal fechada ou com a vedação gasta", "Mangueiras do cânister rachadas ou soltas", "Válvula de purga do cânister")))
        put("P0441", Entry("Fluxo de purga do cânister incorreto", INFO, evapAdvice, purge))
        put("P0442", Entry("Vazamento pequeno no sistema de vapores", INFO, evapAdvice, listOf("Tampa do tanque mal fechada ou com a vedação gasta", "Mangueiras do cânister rachadas", "Cânister danificado")))
        put("P0443", Entry("Circuito da válvula de purga do cânister", INFO, evapAdvice, purge))
        put("P0444", Entry("Circuito aberto da válvula de purga do cânister", INFO, evapAdvice, purge))
        put("P0445", Entry("Curto no circuito da válvula de purga do cânister", INFO, evapAdvice, purge))
        put("P0446", Entry("Respiro do cânister", INFO, evapAdvice, listOf("Respiro do cânister entupido", "Válvula de respiro com defeito", "Mangueiras do cânister")))
        put("P0455", Entry("Vazamento grande no sistema de vapores", INFO, evapAdvice, listOf("Tampa do tanque aberta ou sem vedação", "Mangueira do cânister solta", "Cânister danificado")))
        put("P0456", Entry("Vazamento muito pequeno no sistema de vapores", INFO, evapAdvice, listOf("Tampa do tanque com a vedação gasta", "Mangueiras do cânister rachadas", "Cânister danificado")))
        val level = listOf("Boia do sensor de nível travada", "Conector do sensor de nível no tanque", "Painel de instrumentos")
        for (code in listOf("P0460", "P0461", "P0462", "P0463", "P0464")) put(code, Entry("Sensor de nível de combustível", INFO, "O marcador de combustível pode mentir: anote a quilometragem ao abastecer.", level))
        val fanAdvice = "Acompanhe a temperatura do motor, principalmente parado no trânsito; se subir demais, pare e desligue o motor."
        put(
            "P0480",
            Entry(
                "Comando da 1ª velocidade da ventoinha do radiador", WARNING, fanAdvice,
                listOf("Resistor da 1ª velocidade da ventoinha queimado", "Relé ou conector da ventoinha", "Motor da ventoinha gasto ou travado"),
            ),
        )
        put(
            "P0481",
            Entry(
                "Comando da 2ª velocidade da ventoinha do radiador", WARNING, fanAdvice,
                listOf("Relé da 2ª velocidade da ventoinha", "Conector ou fusível da ventoinha", "Motor da ventoinha gasto ou travado"),
            ),
        )
        put("P0482", Entry("Comando da 3ª velocidade da ventoinha do radiador", WARNING, fanAdvice, listOf("Relé da ventoinha", "Conector ou fusível da ventoinha", "Motor da ventoinha")))
        put("P0483", Entry("Ventoinha do radiador não responde ao comando", WARNING, fanAdvice, listOf("Motor da ventoinha travado", "Relé ou resistor da ventoinha", "Conector da ventoinha")))
        put("P0484", Entry("Corrente alta na ventoinha do radiador", WARNING, fanAdvice, listOf("Motor da ventoinha travado ou gasto", "Chicote em curto", "Relé da ventoinha")))
        put("P0485", Entry("Alimentação da ventoinha do radiador", WARNING, fanAdvice, listOf("Fusível da ventoinha", "Cabo terra da ventoinha", "Relé da ventoinha")))

        // P0500-P0599: speed, idle and electrical supply.
        val speed = listOf("Sensor de velocidade na caixa de câmbio", "Conector ou chicote do sensor", "Painel de instrumentos")
        val speedAdvice = "O velocímetro e o hodômetro podem parar, e o app deixa de medir as distâncias; leve a uma oficina."
        put("P0500", Entry("Sensor de velocidade do veículo", WARNING, speedAdvice, speed))
        put("P0501", Entry("Leitura incoerente da velocidade", WARNING, speedAdvice, speed))
        put("P0502", Entry("Sinal baixo do sensor de velocidade", WARNING, speedAdvice, speed))
        put("P0503", Entry("Sinal intermitente do sensor de velocidade", WARNING, speedAdvice, speed.drop(1) + speed.first()))
        val idle = listOf("Corpo de borboleta sujo", "Entrada de ar falsa", "Adaptação da lenta perdida (bateria desligada ou limpeza)")
        val idleAdvice = "A lenta pode oscilar ou o motor apagar ao parar; leve a uma oficina para limpar e adaptar o corpo de borboleta."
        put("P0505", Entry("Controle da marcha lenta", WARNING, idleAdvice, idle))
        put("P0506", Entry("Marcha lenta abaixo do esperado", WARNING, idleAdvice, idle))
        put("P0507", Entry("Marcha lenta acima do esperado", INFO, idleAdvice, listOf("Entrada de ar falsa", "Corpo de borboleta sujo", "Adaptação da lenta perdida (bateria desligada ou limpeza)")))
        val oilSensor = listOf("Interruptor de pressão do óleo", "Conector do interruptor", "Chicote danificado")
        for (code in listOf("P0520", "P0521", "P0522", "P0523")) put(code, Entry("Sensor de pressão do óleo", WARNING, "Confira o nível do óleo antes de rodar; se a luz do óleo acender, pare.", oilSensor))
        put("P0524", Entry("Pressão do óleo muito baixa", CRITICAL, "Pare em local seguro, desligue o motor e confira o nível do óleo.", listOf("Nível de óleo baixo", "Bomba de óleo ou pescador entupido", "Interruptor de pressão do óleo")))
        val charging = listOf("Alternador ou regulador de tensão", "Bateria fraca", "Terminais ou cabo terra oxidados")
        put("P0560", Entry("Tensão do sistema elétrico", WARNING, "Confira a tensão da bateria no app; se ficar abaixo de 13 V com o motor ligado, procure um eletricista.", charging))
        put("P0561", Entry("Tensão do sistema elétrico instável", WARNING, "Confira os terminais da bateria e procure um eletricista.", listOf("Terminais da bateria frouxos ou oxidados", "Alternador ou regulador de tensão", "Cabo terra do motor")))
        put("P0562", Entry("Tensão do sistema elétrico baixa", WARNING, "Desligue o que não precisa (ar, faróis altos) e procure um eletricista.", charging))
        put("P0563", Entry("Tensão do sistema elétrico alta", WARNING, "Tensão alta danifica a bateria e as lâmpadas: procure um eletricista logo.", listOf("Regulador de tensão do alternador", "Alternador com defeito", "Cabo terra do alternador")))

        // P0600-P0699: engine computer and outputs.
        val ecu = listOf("Bateria desligada ou tensão baixa recentemente", "Umidade ou oxidação no conector da central", "Central do motor com defeito")
        val ecuAdvice = "Apague o código; se ele voltar, procure um especialista em injeção eletrônica."
        put("P0600", Entry("Comunicação interna da central do motor", WARNING, ecuAdvice, ecu))
        put("P0601", Entry("Erro de checksum na memória da central do motor", WARNING, ecuAdvice, listOf("Central do motor com defeito", "Programação da central corrompida", "Bateria desligada durante gravação")))
        put("P0602", Entry("Programação da central do motor", WARNING, ecuAdvice, listOf("Central sem programação ou com programação errada", "Central do motor com defeito", "Tensão baixa durante gravação")))
        put("P0603", Entry("Memória permanente da central do motor", INFO, "Comum depois de desligar a bateria; apague o código e veja se volta.", ecu))
        put("P0604", Entry("Memória RAM da central do motor", WARNING, ecuAdvice, ecu.reversed()))
        put("P0605", Entry("Memória ROM da central do motor", WARNING, ecuAdvice, ecu.reversed()))
        put("P0606", Entry("Processador da central do motor", WARNING, ecuAdvice, ecu.reversed()))
        put("P0627", Entry("Circuito de comando da bomba de combustível", WARNING, "O motor pode apagar e não pegar: leve o carro a uma oficina logo.", pump))
        put("P0645", Entry("Relé da embreagem do ar-condicionado", INFO, "O ar-condicionado pode não gelar; o motor não é afetado.", listOf("Relé do compressor do ar-condicionado", "Fusível do ar-condicionado", "Chicote do compressor")))
        put("P0650", Entry("Circuito da luz de injeção", INFO, "A luz de injeção pode não acender quando devia; use o app para acompanhar os códigos.", listOf("Lâmpada ou LED da luz de injeção no painel", "Chicote do painel", "Painel de instrumentos")))

        // Network codes that the generic standard fixes.
        put("U0001", Entry("Rede CAN de alta velocidade", WARNING, "Vários sistemas podem dar falhas: leve a um eletricista automotivo.", listOf("Conector da rede solto ou oxidado", "Chicote da rede danificado", "Módulo com defeito na rede")))
        put("U0100", Entry("Sem comunicação com a central do motor", WARNING, "Leve a um eletricista automotivo.", listOf("Conector da central do motor", "Chicote da rede", "Alimentação da central")))
        put("U0121", Entry("Sem comunicação com o ABS", WARNING, "O ABS pode estar desligado: frenagens fortes podem travar as rodas.", listOf("Fusível do ABS", "Conector do módulo ABS", "Chicote da rede")))
        put("U0155", Entry("Sem comunicação com o painel", WARNING, "Leve a um eletricista automotivo.", listOf("Conector do painel", "Chicote da rede", "Painel de instrumentos")))
    }

    /** Ranges where the code number itself names the part: injector circuits per cylinder. */
    private fun generated(code: String): Entry? {
        // P0261-P0272: injector circuit low/high, three codes per cylinder.
        if (code[0] == 'P' && code.substring(1, 3) == "02") {
            val number = code.substring(1).toIntOrNull() ?: return null
            val cylinder = when (number) {
                in 201..204 -> number - 200
                in 261..272 -> (number - 261) / 3 + 1
                else -> return null
            }
            return Entry(
                "Bico injetor do cilindro $cylinder", WARNING,
                "O motor pode falhar nesse cilindro: evite exigir do motor e leve a uma oficina logo.",
                listOf("Conector do bico injetor solto ou oxidado", "Chicote dos bicos danificado", "Bico injetor do cilindro $cylinder com defeito"),
            )
        }
        return null
    }

    /** A title for the code's system when the exact code is not in the catalog. */
    private fun family(code: String): DtcInfo {
        val system = code[0]
        val group = code[1]
        val (title, level, advice) = when {
            system == 'P' && (group == '0' || group == '2') -> Triple(powertrainGroup(code), WARNING, "Código padrão do motor que o app não descreve: mostre o relatório a uma oficina.")
            system == 'P' -> Triple("Código do fabricante (motor)", WARNING, "O significado depende da Citroën: peça a leitura com um scanner da marca.")
            system == 'C' -> Triple(if (group == '0') "Chassi (freios, ABS ou suspensão)" else "Código do fabricante (chassi)", WARNING, "Pode envolver os freios ou o ABS: leve o carro a uma oficina logo.")
            system == 'B' -> Triple(if (group == '0') "Carroceria (airbag, travas ou conforto)" else "Código do fabricante (carroceria)", INFO, "Se a luz do airbag estiver acesa, leve o carro a uma oficina.")
            else -> Triple(if (group == '0') "Rede de comunicação entre módulos" else "Código do fabricante (rede)", WARNING, "Leve a um eletricista automotivo com scanner.")
        }
        return DtcInfo(code, title, level, advice, emptyList(), known = false)
    }

    private fun powertrainGroup(code: String): String {
        if (code[1] == '2') return "Motor (código genérico P2)"
        return when (code[2]) {
            '1' -> "Medição de ar e combustível"
            '2' -> "Injeção de combustível"
            '3' -> "Ignição e falhas de combustão"
            '4' -> "Controle de emissões"
            '5' -> "Velocidade, marcha lenta e alimentação"
            '6' -> "Central do motor e saídas"
            '7', '8', '9' -> "Câmbio"
            'A', 'B', 'C' -> "Sistema híbrido"
            else -> "Motor (código genérico)"
        }
    }

    private fun unknown(code: String) = DtcInfo(
        code, "Código desconhecido", WARNING, "Mostre o relatório a uma oficina.", emptyList(), known = false,
    )
}
