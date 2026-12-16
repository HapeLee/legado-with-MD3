package io.legado.app.help.readaloud.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

/**
 * 槽位表的淘汰语义。
 *
 * 只测纯结构：真实 `TextToSpeech` 在 JVM 单测里起不来，槽内实例的生命周期留给模拟器探针
 * （`SystemTtsConcurrencyProbeTest`）与 L4 验收。
 */
class SystemTtsEngineSlotsTest {

    private class Slot(val name: String)

    @Test
    fun `同一引擎返回同一槽`() {
        val slots = SystemTtsEngineSlots<Slot>(2)
        val a = Slot("a")
        assertNull(slots.put("a", a))
        assertSame(a, slots.get("a"))
        assertEquals(1, slots.size())
    }

    @Test
    fun `超过上限淘汰最久未用的槽`() {
        val slots = SystemTtsEngineSlots<Slot>(2)
        val a = Slot("a")
        val b = Slot("b")
        slots.put("a", a)
        slots.put("b", b)
        // 访问 a 后 b 成为最久未用
        slots.get("a")
        val evicted = slots.put("c", Slot("c"))
        assertSame(b, evicted)
        assertNull(slots.get("b"))
        assertSame(a, slots.get("a"))
    }

    @Test
    fun `不访问时按插入顺序淘汰`() {
        val slots = SystemTtsEngineSlots<Slot>(2)
        val a = Slot("a")
        slots.put("a", a)
        slots.put("b", Slot("b"))
        assertEquals(a, slots.put("c", Slot("c")))
    }

    @Test
    fun `clear 返回全部槽并清空`() {
        val slots = SystemTtsEngineSlots<Slot>(3)
        slots.put("a", Slot("a"))
        slots.put("b", Slot("b"))
        val all = slots.clear()
        assertEquals(2, all.size)
        assertEquals(0, slots.size())
        assertNull(slots.get("a"))
    }

    @Test
    fun `putNoEvict 不触发淘汰且可临时超过上限`() {
        val slots = SystemTtsEngineSlots<Slot>(1)
        slots.putNoEvict("a", Slot("a"))
        slots.putNoEvict("b", Slot("b"))
        assertEquals(2, slots.size())
        assertSame("a", slots.get("a")?.name)
    }

    @Test
    fun `evictFirst 只淘汰第一个满足条件的槽`() {
        val slots = SystemTtsEngineSlots<Pair<String, Boolean>>(3)
        slots.put("busy", "busy" to true)
        slots.put("idle1", "idle1" to false)
        slots.put("idle2", "idle2" to false)
        // 访问 busy 不改变成功淘汰的目标：LRU 顺序里第一个空闲的是 idle1
        slots.get("busy")
        val evicted = slots.evictFirst { !it.second }
        assertEquals("idle1", evicted?.first)
        assertEquals(null, slots.get("idle1"))
        assertSame("busy", slots.get("busy")?.first)
        assertSame("idle2", slots.get("idle2")?.first)
        slots.put("idle2", "idle2" to true)
        assertEquals(null, slots.evictFirst { !it.second })
    }

    @Test
    fun `上限为 1 时始终只留一个`() {
        val slots = SystemTtsEngineSlots<Slot>(1)
        slots.put("a", Slot("a"))
        val evicted = slots.put("b", Slot("b"))
        assertEquals("a", evicted?.name)
        assertEquals(1, slots.size())
    }
}
