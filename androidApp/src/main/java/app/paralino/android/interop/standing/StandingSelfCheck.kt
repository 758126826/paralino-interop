package app.paralino.android.interop.standing

import app.paralino.android.utils.L10n

import android.content.Context
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * 长期授权自检报告（第二十八阶段问题 2）：签名、验签、落盘读回、
 * 免弹判定干跑、relay 同步五项逐项给结果，界面可看、失败给具体原因。
 * 报告落盘保存最近一次，管理页与设置页都显示「最近自检」，
 * 不再出现点了开通没反应、也不知道卡在哪一步的情况。
 */
data class StandingSelfCheckItem(
    val name: String,
    val ok: Boolean,
    val detail: String,
)

data class StandingSelfCheckReport(
    val checkedAtMs: Long,
    /** 自检针对的对方设备；null = 只查本机身份与服务器连通。 */
    val peerDeviceId: String?,
    val grantVersion: Long?,
    val items: List<StandingSelfCheckItem>,
) {
    val allOk: Boolean get() = items.all { it.ok }

    /** 一行摘要，如「自检通过（5 项）· 14:03」或「自检未通过：验签、同步」。 */
    val summaryText: String
        get() {
            val failed = items.filter { !it.ok }.map { it.name }
            val time = java.text.SimpleDateFormat("HH:mm", java.util.Locale.CHINA)
                .format(java.util.Date(checkedAtMs))
            return if (failed.isEmpty()) {
                L10n.tp(L10n.t("自检全部通过（"), (items.size), L10n.t(" 项）· "), (time))
            } else {
                L10n.tp(L10n.t("自检未通过："), (failed.joinToString("、")), " · ", (time))
            }
        }

    /** 逐项明细（弹窗展示用）。 */
    val detailText: String
        get() = items.joinToString("\n") { item ->
            (if (item.ok) "✓ " else "✗ ") + item.name + "：" + item.detail
        }

    fun toJson(): JsonObject = buildJsonObject {
        put("checkedAtMs", checkedAtMs)
        peerDeviceId?.let { put("peerDeviceId", it) }
        grantVersion?.let { put("grantVersion", it) }
        put(
            "items",
            JsonArray(items.map { item ->
                buildJsonObject {
                    put("name", item.name)
                    put("ok", item.ok)
                    put("detail", item.detail)
                }
            }),
        )
    }

    companion object {
        fun fromJson(obj: JsonObject): StandingSelfCheckReport? = runCatching {
            val items = (obj["items"] as? JsonArray).orEmpty().mapNotNull { element ->
                val item = element as? JsonObject ?: return@mapNotNull null
                StandingSelfCheckItem(
                    name = (item["name"] as? JsonPrimitive)?.content ?: return@mapNotNull null,
                    ok = (item["ok"] as? JsonPrimitive)?.content == "true",
                    detail = (item["detail"] as? JsonPrimitive)?.content ?: "",
                )
            }
            StandingSelfCheckReport(
                checkedAtMs = (obj["checkedAtMs"] as? JsonPrimitive)
                    ?.content?.toLongOrNull() ?: return null,
                peerDeviceId = (obj["peerDeviceId"] as? JsonPrimitive)?.content,
                grantVersion = (obj["grantVersion"] as? JsonPrimitive)
                    ?.content?.toLongOrNull(),
                items = items,
            )
        }.getOrNull()
    }
}

/** 最近一次自检报告的落盘（按对方设备 + 全局最近各一份）。 */
internal object StandingSelfCheckStore {

    private const val PREFS_NAME = "interop_standing_selfcheck"
    private const val KEY_LATEST = "latest"

    fun save(context: Context, report: StandingSelfCheckReport) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val text = report.toJson().toString()
        val editor = prefs.edit().putString(KEY_LATEST, text)
        report.peerDeviceId?.let { editor.putString("peer:$it", text) }
        editor.apply()
    }

    fun load(context: Context, peerDeviceId: String?): StandingSelfCheckReport? {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val text = (peerDeviceId?.let { prefs.getString("peer:$it", null) })
            ?: prefs.getString(KEY_LATEST, null)
            ?: return null
        val parsed = runCatching {
            Json.parseToJsonElement(text) as? JsonObject
        }.getOrNull() ?: return null
        return StandingSelfCheckReport.fromJson(parsed)
    }
}
