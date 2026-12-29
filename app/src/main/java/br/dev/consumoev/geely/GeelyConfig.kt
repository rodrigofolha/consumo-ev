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

    /** Região de telemática do carro, lida do registro do veículo. */
    fun resolveRegion(vehicle: JSONObject): String? {
        val tsp = vehicle.optJSONArray("tspInfo")
        if (tsp != null) {
            for (i in 0 until tsp.length()) {
                val r = tsp.optJSONObject(i)?.optString("serviceRegion").orEmpty()
                if (r.isNotBlank()) return r.uppercase()
            }
        }
        val edge = vehicle.optJSONObject("edgeInfo")?.optString("code").orEmpty()
        if (edge.isNotBlank()) return edge.uppercase()
        val top = vehicle.optString("serviceRegion")
        if (top.isNotBlank()) return top.uppercase()
        for (key in listOf("saleMarket", "tcamMarket")) {
            val m = vehicle.optString(key)
            if (m.isNotBlank()) return if (m.uppercase() == "AP") "APAC" else m.uppercase()
        }
        return null
    }

    fun seriesCode(vehicle: JSONObject): String {
        for (key in listOf("modelCode", "seriesCode", "appModelCode", "series", "seriesName")) {
            val v = vehicle.optString(key)
            if (v.isNotBlank()) return v
        }
        return DEFAULT_SERIES
    }
}
