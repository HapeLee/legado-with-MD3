package io.legado.app.domain.model

/**
 * 换源时把当前章节对齐到目标书源目录的规则。
 *
 * - [PROGRESS]：沿用原有「按目录比例/序号 + 邻近章节名相似度」的目录进度规则。
 * - [TITLE]：以当前章节标题为主进行全书目录模糊匹配（章节号支持阿拉伯数字与汉字），
 *   匹配不到可信章节时自动回退到 [PROGRESS]。
 */
enum class ChapterMatchMode(val value: Int) {
    PROGRESS(0),
    TITLE(1);

    companion object {
        fun of(value: Int) = entries.firstOrNull { it.value == value } ?: PROGRESS
    }
}
