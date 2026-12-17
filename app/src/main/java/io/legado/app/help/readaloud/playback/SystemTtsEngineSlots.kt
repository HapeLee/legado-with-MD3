package io.legado.app.help.readaloud.playback

/**
 * 系统引擎槽位表。按引擎各占一槽，超过上限按最久未用淘汰。
 *
 * 为什么需要它：`SystemTtsFileSynthesizer` 原先只有一个实例字段，换引擎必须先
 * `shutdown()` 旧实例再新建。用户若在两个系统引擎之间混用音色，相邻两句就会
 * 「销毁 + 重建」各一次，重建要等 `OnInitListener`（上限 10s），听感是读一句停一下。
 *
 * `LinkedHashMap(accessOrder = true)` 的访问顺序天然就是 LRU：`get` 会把该键移到队尾，
 * 所以不需要额外记录时间戳。
 */
internal class SystemTtsEngineSlots<T : Any>(private val maxSlots: Int = DEFAULT_MAX_SLOTS) {

    private val slots = LinkedHashMap<String, T>(8, 0.75f, true)

    @Synchronized
    fun get(key: String): T? = slots[key]

    /**
     * 登记一个槽，返回被淘汰的槽（调用方负责关闭）。
     *
     * 返回而不是就地回调，是为了让关闭动作发生在锁外：关闭一个槽要等它正在进行的
     * 合成结束，持着这张表的锁去等会连带卡住其它引擎。
     */
    @Synchronized
    fun put(key: String, value: T): T? {
        slots[key] = value
        if (slots.size <= maxSlots) return null
        val eldest = slots.keys.first()
        return slots.remove(eldest)
    }

    /**
     * 登记一个槽但不做淘汰；容量由调用方按「只淘汰空闲槽」的口径自己控制。
     */
    @Synchronized
    fun putNoEvict(key: String, value: T) {
        slots[key] = value
    }

    /** 按 LRU 顺序淘汰第一个满足 [predicate] 的槽并返回，没有可淘汰的返回 null。 */
    @Synchronized
    fun evictFirst(predicate: (T) -> Boolean): T? {
        val key = slots.entries.firstOrNull { predicate(it.value) }?.key ?: return null
        return slots.remove(key)
    }

    @Synchronized
    fun all(): List<T> = slots.values.toList()

    /** 取走全部槽并清空，用于服务停止时全关。 */
    @Synchronized
    fun clear(): List<T> {
        val copy = slots.values.toList()
        slots.clear()
        return copy
    }

    @Synchronized
    fun size(): Int = slots.size

    companion object {
        /** 一个引擎槽背后是一条 binder 连接与一个引擎进程，槽数不能随引擎数增长。 */
        const val DEFAULT_MAX_SLOTS = 3
    }
}
