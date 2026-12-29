package br.dev.consumoev.geely

import org.json.JSONObject

/**
 * Constantes da nuvem Geely (app Geely Global / International).
 *
 * Protocolo adaptado da integração open source "Geely Connect" para Home Assistant
 * (MIT, https://github.com/YossiKon/geely-connect, derivada de nitaybz/geely-global-ha).
 * Não é oficial: a Geely pode mudar a nuvem a qualquer momento.
 */
object GeelyConfig {
    const val LOGIN_HOST = "access-app-global.geely.com"
    const val APP_HOST = "m-lcmsam-eu.geely.com"
    const val CLIENT_ID = "OOGLE0000APPE64ARM64264T31485278"
    const val DEFAULT_SERIES = "E245-J1"
    const val COUNTRY = "BR"

    // Captcha (GeeTest v4 hospedado pela Geely). Quem resolve é você, numa WebView.
    const val CAPTCHA_ID = "4c1ef89633cbab987d1ee170115a8dd4"
    const val CAPTCHA_HOST = "captcha4.geely.com"

    data class Region(
        val code: String,
        val appId: String,
        val appSecret: String,
        val certHost: String,
        val controlHost: String,
        val mintHost: String,
    )

    // Contas brasileiras costumam cair no backend da América do Norte (NA).
    val REGIONS: Map<String, Region> = mapOf(
        "NA" to Region(
            "NA", "GEELYUS", "cd3a278dc4e844ca8a1c22f7b2447a0e",
            "api.ecloudus.com", "apis.ecloudus.com", "m-lcmsam-us.geely.com",
        ),
        "EU" to Region(
            "EU", "GEELYE245", "48d6fff3ea19447bbf6f3ed76a608ff9",
            "api.ecloudeu.com", "apis.ecloudeu.com", "m-lcmsam-eu.geely.com",
        ),
    )

    /**
     * Os gateways de controle usam a PKI própria da Geely (não um CA público).
     * Por isso aceitamos só o certificado com esta chave pública (SPKI SHA-256).
     */
    val CONTROL_HOST_PINS: Map<String, String> = mapOf(
        "apis.ecloudeu.com" to "Hm0olBoClunXgMp4wFvdrr8SC5iSt+LX6iyB4N828C8=",
        "apis.ecloudus.com" to "yTrWM8YjYq6ivb6HP1usQiBdgZYGiCwR6yuQYOm2KVs=",
    )

    /** Texto de um campo, tratando ausente, null e "null" como vazio. */
    fun text(o: JSONObject?, key: String): String? {
        val v = o?.opt(key) ?: return null
        if (v == JSONObject.NULL) return null
        val t = v.toString().trim()
        return if (t.isEmpty() || t.equals("null", ignoreCase = true)) null else t
    }

    /** Região de telemática do carro, lida do registro do veículo (null se não informada). */
    fun resolveRegion(vehicle: JSONObject): String? {
        val tsp = vehicle.optJSONArray("tspInfo")
        if (tsp != null) {
            for (i in 0 until tsp.length()) {
                text(tsp.optJSONObject(i), "serviceRegion")?.let { return it.uppercase() }
            }
        }
        text(vehicle.optJSONObject("edgeInfo"), "code")?.let { return it.uppercase() }
        text(vehicle, "serviceRegion")?.let { return it.uppercase() }
        for (key in listOf("saleMarket", "tcamMarket")) {
            text(vehicle, key)?.let { return if (it.uppercase() == "AP") "APAC" else it.uppercase() }
        }
        return null
    }

    /** Os campos de região do registro, para o diagnóstico (sem VIN nem dados pessoais). */
    fun regionHints(vehicle: JSONObject): String {
        val tsp = vehicle.optJSONArray("tspInfo")
        val tspRegions = if (tsp == null) "—" else
            (0 until tsp.length()).joinToString("/") { text(tsp.optJSONObject(it), "serviceRegion") ?: "∅" }
        return "tsp=$tspRegions edge=${text(vehicle.optJSONObject("edgeInfo"), "code") ?: "∅"} " +
            "service=${text(vehicle, "serviceRegion") ?: "∅"} sale=${text(vehicle, "saleMarket") ?: "∅"} " +
            "tcam=${text(vehicle, "tcamMarket") ?: "∅"} entrega=${text(vehicle, "deliveryCountryCode") ?: "∅"}"
    }

    /** Ordem de tentativa: a região detectada (se suportada), depois NA (Brasil) e EU. */
    fun candidateRegions(detected: String?): List<String> =
        (listOfNotNull(detected?.takeIf { it in REGIONS }) + listOf("NA", "EU")).distinct()

    fun seriesCode(vehicle: JSONObject): String {
        for (key in listOf("modelCode", "seriesCode", "appModelCode", "series", "seriesName")) {
            text(vehicle, key)?.let { return it }
        }
        return DEFAULT_SERIES
    }
}
