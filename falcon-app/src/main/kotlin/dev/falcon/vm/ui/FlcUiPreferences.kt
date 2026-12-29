package dev.falcon.vm.ui

import android.content.Context
import dev.falcon.vm.FlcGuestSurfaceView.TopEdgeConflictPolicy

/**
 * FlcUiPreferences —— 持久化宿主界面偏好（外观模式、主色调、顶边防冲突策略、返回键默认归属、
 * 输入法模式、默认 120Hz 刷新率与悬浮球贴边位置）。仅存放在 App 私有 SharedPreferences 中。
 */
object FlcUiPreferences {
    private const val PREF_NAME = "flc_ui_prefs"
    private const val KEY_COLOR_MODE = "theme_mode"
    private const val KEY_KEY_COLOR = "key_color"
    private const val KEY_TOP_EDGE = "top_edge_policy"
    private const val KEY_BACK_MODE = "default_back_mode"
    private const val KEY_IME_MODE = "ime_mode"
    private const val KEY_PACE_HZ = "preferred_refresh_hz"
    private const val KEY_TOP_GUIDE_COUNT = "top_guide_shown_count"
    private const val KEY_BALL_RIGHT = "ball_side_right"
    private const val KEY_BALL_Y_FRAC = "ball_y_fraction"

    const val DEFAULT_REFRESH_HZ = 120

    /** 悬浮球短按切换的系统返回键归属 */
    enum class BackMode(val prefValue: String, val label: String, val badge: String) {
        GUEST("guest", "虚拟机返回", "虚"),
        HOST("host", "宿主机返回", "宿");

        fun toggled(): BackMode = if (this == GUEST) HOST else GUEST

        companion object {
            fun fromPref(value: String?): BackMode =
                entries.firstOrNull { it.prefValue == value } ?: GUEST
        }
    }

    /** 中文输入法通道模式：宿主机中文桥接或交由虚拟机原生处理 */
    enum class ImeMode(val prefValue: String, val label: String, val shortLabel: String) {
        HOST_BRIDGE("host_bridge", "宿主中文桥接", "宿主中文"),
        GUEST_NATIVE("guest_native", "虚拟机原生", "虚拟原生");

        fun toggled(): ImeMode = if (this == HOST_BRIDGE) GUEST_NATIVE else HOST_BRIDGE

        companion object {
            fun fromPref(value: String?): ImeMode =
                entries.firstOrNull { it.prefValue == value } ?: HOST_BRIDGE
        }
    }

    private fun sp(ctx: Context) = ctx.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)

    fun getColorMode(ctx: Context): FlcColorMode =
        FlcColorMode.fromPref(sp(ctx).getString(KEY_COLOR_MODE, FlcColorMode.SYSTEM.prefValue))

    fun setColorMode(ctx: Context, mode: FlcColorMode) {
        sp(ctx).edit().putString(KEY_COLOR_MODE, mode.prefValue).apply()
    }

    fun getKeyColor(ctx: Context): FlcKeyColor =
        FlcKeyColor.fromPref(sp(ctx).getString(KEY_KEY_COLOR, FlcKeyColor.BLUE.prefValue))

    fun setKeyColor(ctx: Context, keyColor: FlcKeyColor) {
        sp(ctx).edit().putString(KEY_KEY_COLOR, keyColor.prefValue).apply()
    }

    fun getTopEdgePolicy(ctx: Context): TopEdgeConflictPolicy =
        TopEdgeConflictPolicy.fromPref(
            sp(ctx).getString(KEY_TOP_EDGE, TopEdgeConflictPolicy.SPLIT_LEFT_HOST_RIGHT_GUEST.prefValue)
        )

    fun setTopEdgePolicy(ctx: Context, policy: TopEdgeConflictPolicy) {
        sp(ctx).edit().putString(KEY_TOP_EDGE, policy.prefValue).apply()
    }

    fun getDefaultBackMode(ctx: Context): BackMode =
        BackMode.fromPref(sp(ctx).getString(KEY_BACK_MODE, BackMode.GUEST.prefValue))

    fun setDefaultBackMode(ctx: Context, mode: BackMode) {
        sp(ctx).edit().putString(KEY_BACK_MODE, mode.prefValue).apply()
    }

    fun getImeMode(ctx: Context): ImeMode =
        ImeMode.fromPref(sp(ctx).getString(KEY_IME_MODE, ImeMode.HOST_BRIDGE.prefValue))

    fun setImeMode(ctx: Context, mode: ImeMode) {
        sp(ctx).edit().putString(KEY_IME_MODE, mode.prefValue).apply()
    }

    /** 默认目标刷新率为 120Hz，运行时由 FlcDisplayPaceController 按物理上限钳制 */
    fun getPreferredRefreshHz(ctx: Context): Int {
        val raw = sp(ctx).getInt(KEY_PACE_HZ, DEFAULT_REFRESH_HZ)
        return if (raw <= 0) DEFAULT_REFRESH_HZ else raw
    }

    fun setPreferredRefreshHz(ctx: Context, hz: Int) {
        val clean = if (hz <= 0) DEFAULT_REFRESH_HZ else hz
        sp(ctx).edit().putInt(KEY_PACE_HZ, clean).apply()
    }

    fun getTopGuideShownCount(ctx: Context): Int = sp(ctx).getInt(KEY_TOP_GUIDE_COUNT, 0)

    fun incrementTopGuideShownCount(ctx: Context) {
        val next = getTopGuideShownCount(ctx) + 1
        sp(ctx).edit().putInt(KEY_TOP_GUIDE_COUNT, next).apply()
    }

    fun isBallSideRight(ctx: Context): Boolean = sp(ctx).getBoolean(KEY_BALL_RIGHT, true)

    fun getBallYFraction(ctx: Context): Float = sp(ctx).getFloat(KEY_BALL_Y_FRAC, 0.56f).coerceIn(0.14f, 0.86f)

    fun saveBallPosition(ctx: Context, rightSide: Boolean, yFraction: Float) {
        sp(ctx).edit()
            .putBoolean(KEY_BALL_RIGHT, rightSide)
            .putFloat(KEY_BALL_Y_FRAC, yFraction.coerceIn(0.14f, 0.86f))
            .apply()
    }
}
