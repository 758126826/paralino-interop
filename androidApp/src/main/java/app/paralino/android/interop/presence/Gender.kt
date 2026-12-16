package app.paralino.android.interop.presence

import app.paralino.android.utils.L10n

/**
 * 性别（第三十阶段 A，presence 核心）。
 *
 * [wire] 是稳定字符串，用于本机存储以及将来同步给对方时传输；
 * [label] 是界面中文文案。默认值 [UNSPECIFIED]（不设置），
 * 未知或缺失的 wire 值一律回落到 [UNSPECIFIED]，不抛异常。
 */
enum class Gender(val wire: String, val label: String) {
    MALE("male", L10n.t("男")),
    FEMALE("female", L10n.t("女")),
    UNSPECIFIED("unspecified", L10n.t("不设置")),
    ;

    companion object {
        /** 由 wire 字符串还原；null、空白或未知值返回 [UNSPECIFIED]。 */
        fun fromWire(wire: String?): Gender {
            val normalized = wire?.trim()?.lowercase().orEmpty()
            return entries.firstOrNull { it.wire == normalized } ?: UNSPECIFIED
        }
    }
}
