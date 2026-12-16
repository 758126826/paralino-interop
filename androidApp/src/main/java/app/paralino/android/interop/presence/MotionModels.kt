package app.paralino.android.interop.presence

import app.paralino.android.utils.L10n

/**
 * 水平移动方式（第三十阶段 A，presence 核心）。
 *
 * 声明顺序即速度从慢到快的顺序（[UNKNOWN] 除外，固定放最后），
 * [MotionClassifier] 依赖这一顺序做迟滞判断，不要调换。
 * [label] 是界面中文文案。
 */
enum class TransportMode(val label: String) {
    STILL(L10n.t("静止")),
    WALK(L10n.t("走路")),
    RUN(L10n.t("跑步")),
    BIKE(L10n.t("骑车")),
    CAR(L10n.t("坐车")),
    RAIL(L10n.t("高铁")),
    PLANE(L10n.t("飞机")),
    UNKNOWN(L10n.t("未知")),
}

/**
 * 垂直移动方式（第三十阶段 A，presence 核心）。
 *
 * [UP_STAIRS] 与 [DOWN_STAIRS] 用于静止或走路时的持续升降，
 * [CLIMBING] 与 [DESCENDING] 用于跑步或骑车时的持续升降，
 * 无明确持续升降时为 [NONE]。[label] 是界面中文文案；
 * 拼组合文案时 [NONE] 不显示（见 [MotionState.label]）。
 */
enum class VerticalMode(val label: String) {
    NONE(L10n.t("无")),
    UP_STAIRS(L10n.t("上楼")),
    DOWN_STAIRS(L10n.t("下楼")),
    CLIMBING(L10n.t("爬山")),
    DESCENDING(L10n.t("下山")),
}

/**
 * 一次运动状态判定结果（第三十阶段 A，presence 核心）。
 *
 * [speedKmh] 是本次样本的有效速度（公里每小时）；本次样本速度
 * 缺失或精度太差时为 null，此时 [transport] 保持上一次判定。
 * [label] 是可直接展示的中文文案，例如「走路·上楼 5km/h」，
 * 无垂直状态时省略中点段，无有效速度时省略速度段。
 */
data class MotionState(
    val transport: TransportMode,
    val vertical: VerticalMode,
    val speedKmh: Float?,
    val label: String,
)
