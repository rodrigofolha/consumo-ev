package br.dev.consumoev.geely

import android.content.Context
import android.content.SharedPreferences
import java.util.UUID

/** Dados da conta Geely guardados na área privada do app (sem backup na nuvem). */
class GeelyStore(ctx: Context) {
    private val p: SharedPreferences = ctx.getSharedPreferences("geely", Context.MODE_PRIVATE)

    private fun str(key: String): String? = p.getString(key, null)
    private fun put(key: String, value: String?) {
        p.edit().putString(key, value).apply()
    }

    var email: String?
        get() = str("email")
        set(v) = put("email", v)
    var token: String?
        get() = str("token")
        set(v) = put("token", v)
    var userId: String?
        get() = str("userId")
        set(v) = put("userId", v)
    var vin: String?
        get() = str("vin")
        set(v) = put("vin", v)
    var series: String?
        get() = str("series")
        set(v) = put("series", v)
    var region: String?
        get() = str("region")
        set(v) = put("region", v)
    var deviceId: String?
        get() = str("deviceId")
        set(v) = put("deviceId", v)
    var certPem: String?
        get() = str("certPem")
        set(v) = put("certPem", v)
    var keyPkcs8: String?
        get() = str("keyPkcs8")
        set(v) = put("keyPkcs8", v)

    /** Identificadores desta instalação, para a Geely tratar o app como outro aparelho. */
    val idfa: String
        get() = str("idfa") ?: UUID.randomUUID().toString().uppercase().also { put("idfa", it) }
    val idfv: String
        get() = str("idfv") ?: UUID.randomUUID().toString().uppercase().also { put("idfv", it) }

    val loggedIn: Boolean get() = !token.isNullOrBlank() && !userId.isNullOrBlank()
    val ready: Boolean get() = loggedIn && !vin.isNullOrBlank() && !certPem.isNullOrBlank() && !keyPkcs8.isNullOrBlank()

    fun clearAccount() {
        val keepIdfa = idfa
        val keepIdfv = idfv
        p.edit().clear().putString("idfa", keepIdfa).putString("idfv", keepIdfv).apply()
    }
}
