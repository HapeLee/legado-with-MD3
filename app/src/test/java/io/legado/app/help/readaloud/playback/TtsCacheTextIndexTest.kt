package io.legado.app.help.readaloud.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * 缓存文字索引的写入、压缩与旧格式兼容。
 *
 * 这些行为直接决定缓存管理界面是否有文字可显示：索引写丢了，列表里只剩一串 md5。
 */
class TtsCacheTextIndexTest {

    @get:Rule
    val folder = TemporaryFolder()

    @Test
    fun `追加后能读回`() {
        val dir = folder.root

        assertTrue(TtsCacheTextIndex.append(dir, "a", "第一句"))
        assertTrue(TtsCacheTextIndex.append(dir, "b", "第二句"))

        assertEquals(mapOf("a" to "第一句", "b" to "第二句"), TtsCacheTextIndex.read(dir))
    }

    @Test
    fun `同一句重写以最后一次为准`() {
        val dir = folder.root

        TtsCacheTextIndex.append(dir, "a", "旧文本")
        TtsCacheTextIndex.append(dir, "a", "新文本")

        assertEquals("新文本", TtsCacheTextIndex.read(dir)["a"])
        assertEquals(1, TtsCacheTextIndex.read(dir).size)
    }

    @Test
    fun `旧版单文件 JSON 仍然读得出来`() {
        val dir = folder.root
        File(dir, TtsCacheTextIndex.FILE_NAME_JSON).writeText("{\"old\":\"旧索引文本\"}")
        TtsCacheTextIndex.append(dir, "fresh", "新索引文本")

        val index = TtsCacheTextIndex.read(dir)

        assertEquals("旧索引文本", index["old"])
        assertEquals("新索引文本", index["fresh"])
    }

    @Test
    fun `新格式同名的条目优先于旧格式`() {
        val dir = folder.root
        File(dir, TtsCacheTextIndex.FILE_NAME_JSON).writeText("{\"a\":\"旧\"}")
        TtsCacheTextIndex.append(dir, "a", "新")

        assertEquals("新", TtsCacheTextIndex.read(dir)["a"])
    }

    @Test
    fun `删除之后读不到，旧格式文件一并清掉`() {
        val dir = folder.root
        File(dir, TtsCacheTextIndex.FILE_NAME_JSON).writeText("{\"a\":\"旧\"}")
        TtsCacheTextIndex.append(dir, "b", "留着")

        assertTrue(TtsCacheTextIndex.remove(dir, "a"))

        assertFalse(TtsCacheTextIndex.read(dir).containsKey("a"))
        assertEquals("留着", TtsCacheTextIndex.read(dir)["b"])
        assertFalse(File(dir, TtsCacheTextIndex.FILE_NAME_JSON).exists())
    }

    @Test
    fun `长文本只存前两百字并带省略号`() {
        val dir = folder.root
        val long = "字".repeat(500)

        TtsCacheTextIndex.append(dir, "a", long)

        val stored = TtsCacheTextIndex.read(dir)["a"]!!
        assertEquals(TtsCacheTextIndex.MAX_TEXT_LENGTH + 1, stored.length)
        assertTrue(stored.endsWith("…"))
    }

    @Test
    fun `写入超过阈值会压缩，只留最新的条目`() {
        val dir = folder.root
        val file = File(dir, TtsCacheTextIndex.FILE_NAME_JSONL)
        // 直接铺到阈值以上（中文按 UTF-8 三字节，每行约 180 字节）
        file.writeText(
            buildString {
                repeat(TtsCacheTextIndex.DEFAULT_MAX_ENTRIES * 3) { i ->
                    append(
                        TtsCacheTextIndex.buildLine(
                            "k$i",
                            "第${i}句的合成文本占位" + "字".repeat(50),
                        )
                    )
                }
            }
        )
        assertTrue(file.length() > TtsCacheTextIndex.COMPACT_BYTES)

        TtsCacheTextIndex.append(dir, "last", "最后一句")

        val index = TtsCacheTextIndex.read(dir)
        assertTrue(index.size <= TtsCacheTextIndex.DEFAULT_MAX_ENTRIES)
        assertEquals("最后一句", index["last"])
        // 最早的那批已经被压缩掉
        assertFalse(index.containsKey("k0"))
    }

    @Test
    fun `还没有文件时读出空索引`() {
        assertEquals(emptyMap<String, String>(), TtsCacheTextIndex.read(folder.root))
    }

    /** 缓存-5：上限可配，压缩时按调用方给的值截断而不是写死常量。 */
    @Test
    fun `压缩按调用方给的上限截断`() {
        val dir = folder.root
        val file = File(dir, TtsCacheTextIndex.FILE_NAME_JSONL)
        file.writeText(
            buildString {
                repeat(500) { i ->
                    append(TtsCacheTextIndex.buildLine("k$i", "第${i}句" + "字".repeat(120)))
                }
            }
        )

        TtsCacheTextIndex.compact(file, maxEntries = 300)

        val index = TtsCacheTextIndex.read(dir)
        assertEquals(300, index.size)
        assertEquals("第499句" + "字".repeat(120), index["k499"])
        assertFalse(index.containsKey("k0"))
    }

    @Test
    fun `含引号反斜杠换行与制表符的文本能原样读回`() {
        val dir = folder.root
        val tricky = "他说\"你好\"\\路径\n第二行\t制表符\r结束"

        assertTrue(TtsCacheTextIndex.append(dir, "tricky", tricky))

        assertEquals(tricky, TtsCacheTextIndex.read(dir)["tricky"])
    }

    @Test
    fun `转义与反转义互为逆运算并支持 Unicode 转义`() {
        val raw = "a\"b\\c\nd\re\tf\u0001g"
        val line = TtsCacheTextIndex.buildLine("k", raw).trimEnd('\n')
        val (key, value) = TtsCacheTextIndex.parseLine(line)!!
        assertEquals("k", key)
        assertEquals(raw, value)
        assertEquals("A", TtsCacheTextIndex.unescape("\\u0041"))
        assertEquals("A引号\"", TtsCacheTextIndex.unescape("\\u0041引号\\\""))
    }

    @Test
    fun `残缺行被跳过而不是截断已有条目`() {
        val dir = folder.root
        val file = File(dir, TtsCacheTextIndex.FILE_NAME_JSONL)
        file.writeText(
            TtsCacheTextIndex.buildLine("ok", "正常") +
                "{\"broken\":\"没有收尾\n" +
                TtsCacheTextIndex.buildLine("next", "后续"),
        )

        val index = TtsCacheTextIndex.read(dir)

        assertEquals("正常", index["ok"])
        assertEquals("后续", index["next"])
        assertEquals(2, index.size)
    }

    @Test
    fun `并发追加不丢条目也不产生半截行`() {
        val dir = folder.root
        val threads = 4
        val perThread = 40
        val errors = java.util.concurrent.atomic.AtomicInteger()
        val workers = List(threads) { t ->
            Thread {
                repeat(perThread) { i ->
                    if (!TtsCacheTextIndex.append(dir, "k-$t-$i", "第 $t 线程第 $i 句")) {
                        errors.incrementAndGet()
                    }
                }
            }
        }
        workers.forEach { it.start() }
        workers.forEach { it.join() }

        assertEquals(0, errors.get())
        val index = TtsCacheTextIndex.read(dir)
        assertEquals(threads * perThread, index.size)
        assertEquals("第 3 线程第 39 句", index["k-3-39"])
    }

    @Test
    fun `调小上限后立即按新上限压缩索引`() {
        val dir = folder.root
        repeat(250) { i -> TtsCacheTextIndex.append(dir, "k$i", "第${i}句") }

        assertTrue(TtsCacheTextIndex.enforceLimit(dir, maxEntries = 200))

        val index = TtsCacheTextIndex.read(dir)
        assertEquals(200, index.size)
        assertTrue(index.containsKey("k249"))
        assertFalse(index.containsKey("k0"))
    }

    /** 非法上限落到默认，下端夹到 200，上端夹到 40000。 */
    @Test
    fun `非法上限被夹进可用区间`() {
        assertEquals(10_000, TtsCacheTextIndex.normalizeMaxEntries(0))
        assertEquals(10_000, TtsCacheTextIndex.normalizeMaxEntries(-5))
        assertEquals(200, TtsCacheTextIndex.normalizeMaxEntries(1))
        assertEquals(40_000, TtsCacheTextIndex.normalizeMaxEntries(99_999))
        assertEquals(5_000, TtsCacheTextIndex.normalizeMaxEntries(5_000))
    }
}
