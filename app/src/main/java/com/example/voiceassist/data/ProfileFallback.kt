package com.example.voiceassist.data

/**
 * 启动/进入时当前 Profile 不可用的自动回退（纯逻辑，可单测）：
 * 按保存顺序尝试其余 Profile，同一轮里已失败的不再重试。
 * "不可用"的判定由调用方给出：地址无效、连不上、登录失败；空默认目录不算不可用。
 * 选中后由 MainActivity 调 SettingsStore.activate 成为新的 active——
 * 草稿、目标目录与 resume 的连接一致性判定都按 active id 寻址，不同步会成为新的 active 会在下次前台又打开坏 Profile。
 */
class ProfileFallback {
    private val tried = LinkedHashSet<String>()

    fun reset() = tried.clear()

    /** 记录 failedId 失败，返回下一个未试过的候选；全部试过（或本就没有）返回 null。 */
    fun next(profiles: List<ServerProfile>, failedId: String): ServerProfile? {
        tried += failedId
        return profiles.firstOrNull { it.id !in tried }
    }
}
