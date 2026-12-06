package com.bang.linecount

import android.content.Context

/** ERP 上报配置 */
data class ErpCfg(
    val url: String = "",
    val machine: String = "",
    val token: String = "",
    val auto: Boolean = true
) {
    val ready: Boolean get() = url.isNotBlank() && machine.isNotBlank()
}

/**
 * 本地配置：ERP 参数、检测参数、提示开关。
 * 用 SharedPreferences，卸载前一直保留，不需要联网。
 */
object Prefs {
    private const val NAME = "bang_linecount"

    private fun p(c: Context) = c.applicationContext.getSharedPreferences(NAME, Context.MODE_PRIVATE)

    fun loadErp(c: Context): ErpCfg {
        val s = p(c)
        return ErpCfg(
            url = s.getString("erp_url", "") ?: "",
            machine = s.getString("erp_machine", "") ?: "",
            token = s.getString("erp_token", "") ?: "",
            auto = s.getBoolean("erp_auto", true)
        )
    }

    fun saveErp(c: Context, cfg: ErpCfg) {
        p(c).edit()
            .putString("erp_url", cfg.url.trim())
            .putString("erp_machine", cfg.machine.trim())
            .putString("erp_token", cfg.token.trim())
            .putBoolean("erp_auto", cfg.auto)
            .apply()
    }

    fun getString(c: Context, key: String, def: String = ""): String =
        p(c).getString(key, def) ?: def

    fun putString(c: Context, key: String, v: String) = p(c).edit().putString(key, v).apply()

    fun getFloat(c: Context, key: String, def: Float): Float = p(c).getFloat(key, def)

    fun putFloat(c: Context, key: String, v: Float) = p(c).edit().putFloat(key, v).apply()

    fun getInt(c: Context, key: String, def: Int): Int = p(c).getInt(key, def)

    fun putInt(c: Context, key: String, v: Int) = p(c).edit().putInt(key, v).apply()

    fun getBool(c: Context, key: String, def: Boolean): Boolean = p(c).getBoolean(key, def)

    fun putBool(c: Context, key: String, v: Boolean) = p(c).edit().putBoolean(key, v).apply()
}
