package io.legado.app.domain.model

/**
 * 换源结果列表的展示排序规则。
 *
 * 只影响已经搜索到的书源排序，不会触发重新搜索。
 */
enum class ChangeSourceSortMode(val value: Int) {
    /** 原有规则：置顶评分优先，其后按书源评分、已加载字数/章节匹配信息和书源顺序。 */
    DEFAULT(0),
    /** 按目标章节字数从多到少；尚未取得字数的书源排在最后。 */
    WORD_COUNT_DESC(1),
    /** 按搜索响应时间从少到多；响应时间未知的书源排在最后。 */
    RESPOND_TIME_ASC(2),
    /** 按书源名称 A-Z 排序（忽略大小写）。 */
    NAME_AZ(3);

    companion object {
        fun of(value: Int) = entries.firstOrNull { it.value == value } ?: DEFAULT
    }
}