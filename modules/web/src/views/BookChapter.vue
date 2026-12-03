<template>
  <div
    class="chapter-wrapper"
    :style="bodyTheme"
    :class="{ night: isNight, day: !isNight }"
    @click="showToolBar = !showToolBar"
  >
    <div class="tool-bar" :style="leftBarTheme">
      <div class="tools">
        <el-popover
          placement="right"
          :width="popupWidth"
          trigger="click"
          :show-arrow="false"
          v-model:visible="popCataVisible"
          popper-class="pop-cata"
        >
          <PopCatalog @getContent="getContent" class="popup" />
          <template #reference>
            <div class="tool-icon" :class="{ 'no-point': false }">
              <div class="iconfont">&#58905;</div>
              <div class="icon-text">目录</div>
            </div>
          </template>
        </el-popover>
        <el-popover
          placement="right"
          :width="popupWidth"
          trigger="click"
          :show-arrow="false"
          v-model:visible="readSettingsVisible"
          popper-class="pop-setting"
        >
          <read-settings class="popup" />
          <template #reference>
            <div class="tool-icon" :class="{ 'no-point': noPoint }">
              <div class="iconfont">&#58971;</div>
              <div class="icon-text">设置</div>
            </div>
          </template>
        </el-popover>
        <div class="tool-icon" @click="toShelf">
          <div class="iconfont">&#58892;</div>
          <div class="icon-text">书架</div>
        </div>
        <div class="tool-icon" :class="{ 'no-point': noPoint }" @click="jumpFromToolbar(top)">
          <div class="iconfont">&#58914;</div>
          <div class="icon-text">顶部</div>
        </div>
        <div
          class="tool-icon"
          :class="{ 'no-point': noPoint }"
          @click="jumpFromToolbar(bottom)"
        >
          <div class="iconfont">&#58915;</div>
          <div class="icon-text">底部</div>
        </div>
      </div>
    </div>
    <div class="read-bar" :style="rightBarTheme">
      <div class="tools">
        <div
          class="tool-icon"
          :class="{ 'no-point': noPoint }"
          @click="toPreChapter"
        >
          <div class="iconfont">&#58920;</div>
          <span v-if="miniInterface">上一章</span>
        </div>
        <div
          class="tool-icon"
          :class="{ 'no-point': noPoint }"
          @click="toNextChapter"
        >
          <span v-if="miniInterface">下一章</span>
          <div class="iconfont">&#58913;</div>
        </div>
      </div>
    </div>
    <div class="chapter-bar"></div>
    <div class="chapter" ref="content" :style="chapterTheme">
      <div class="content">
        <div class="top-bar" ref="top"></div>
        <div
          v-for="data in chapterData"
          :key="data.index"
          :chapterIndex="data.index"
          ref="chapter"
        >
          <chapter-content
            ref="chapterRef"
            :chapterIndex="data.index"
            :contents="data.content"
            :title="data.title"
            :spacing="store.config.spacing"
            :fontSize="fontSize"
            :fontFamily="fontFamily"
            @readedLengthChange="onReadedLengthChange"
            v-if="showContent"
          />
        </div>
        <div v-if="continuationFailed" class="chapter-retry">
          <span role="status">下一章加载失败</span>
          <el-button size="small" @click.stop="retryContinuation">重试加载下一章</el-button>
        </div>
        <div class="bottom-bar" ref="bottom"></div>
      </div>
    </div>
  </div>
</template>

<script setup lang="ts">
import jump from '@/plugins/jump'
import settings from '@/config/themeConfig'
import API, { type ReaderWebChapter, type ReaderWebParagraph } from '@api'
import { useLoading } from '@/hooks/loading'
import { useThrottleFn } from '@vueuse/shared'
import { isNullOrBlank } from '@/utils/utils'
import { initXboxGamepad } from '@/utils/xboxGamepad'

const content = ref()
// loading spinner
const { loadingWrapper } = useLoading(content, '正在获取信息')
const store = useBookStore()

const {
  catalog,
  popCataVisible,
  readSettingsVisible,
  miniInterface,
  showContent,
  bookProgress,
  theme,
  isNight,
} = storeToRefs(store)

const chapterPos = computed({
  get: () => store.readingBook.chapterPos,
  set: value => (store.readingBook.chapterPos = value),
})
const chapterIndex = computed({
  get: () => store.readingBook.chapterIndex,
  set: value => (store.readingBook.chapterIndex = value),
})
const isSeachBook = computed({
  get: () => store.readingBook.isSeachBook,
  set: value => (store.readingBook.isSeachBook = value),
})

// 当前阅读书籍readingBook持久化
watch(
  () => store.readingBook,
  book => {
    // 保存localStorage
    // localStorage.setItem(book.bookUrl, JSON.stringify(book));
    // 最近阅读
    localStorage.setItem('readingRecent', JSON.stringify(book))
    //保存 sessionStorage
    sessionStorage.setItem('chapterIndex', book.chapterIndex.toString())
    sessionStorage.setItem('chapterPos', book.chapterPos.toString())
  },
  { deep: 1 },
)

const infiniteLoading = computed(() => store.config.infiniteLoading)

// 自动翻页（滚动模式，行为对齐App端）
const autoPagePaused = ref(false)
let autoPageRaf = 0
let autoPageLastFrame = 0
let autoPageResumeTimer: number | undefined

/**
 * 自动翻页速度（毫秒/页）。防御历史配置或手改 JSON：非法值回落到默认 10 秒/页，
 * 避免 0 造成 `innerHeight / 0` 一次性滚到章末。
 */
const autoPageDurationMs = () => {
  const seconds = Number(store.config.autoPageSpeed)
  return Math.min(120, Math.max(1, Number.isFinite(seconds) ? seconds : 10)) * 1000
}

/**
 * 章末判定。要求内容超过一屏，避免首屏尚未加载时把空页面误判为已到章末。
 */
const atChapterEnd = () =>
  document.documentElement.scrollHeight > window.innerHeight + 1 &&
  window.innerHeight + window.scrollY >= document.documentElement.scrollHeight - 1

const startAutoPage = () => {
  if (autoPageRaf || !store.config.autoPage) return
  // 弹窗打开期间不启动滚动（细节5：目录/设置弹窗打开时暂停）
  if (popCataVisible.value || readSettingsVisible.value) {
    autoPagePaused.value = true
    return
  }
  autoPageLastFrame = 0
  const tick = (now: number) => {
    if (!store.config.autoPage || autoPagePaused.value) {
      autoPageRaf = 0
      return
    }
    if (autoPageLastFrame === 0) autoPageLastFrame = now
    const elapsed = now - autoPageLastFrame
    autoPageLastFrame = now
    // 与App端一致：每帧滚动 视口高度 / (速度秒数 × 1000ms) × 本帧毫秒数
    if (!pendingPage && !pageScroll) {
      window.scrollBy(0, (window.innerHeight / autoPageDurationMs()) * elapsed)
    }
    // 未开启无限加载时章末不会再有新内容：停在章末，不继续空转
    if (!infiniteLoading.value && atChapterEnd()) {
      pauseAutoPage(0)
      return
    }
    autoPageRaf = requestAnimationFrame(tick)
  }
  autoPageRaf = requestAnimationFrame(tick)
}
const stopAutoPage = () => {
  if (autoPageRaf) cancelAnimationFrame(autoPageRaf)
  autoPageRaf = 0
}
const resumeAutoPage = () => {
  if (autoPageResumeTimer) {
    window.clearTimeout(autoPageResumeTimer)
    autoPageResumeTimer = undefined
  }
  if (!store.config.autoPage) return
  autoPagePaused.value = false
  startAutoPage()
}
/**
 * 暂停自动翻页
 * @param idleResumeMs 大于0时在用户停止交互一段时间后自动恢复；0表示保持暂停直到手动恢复
 */
const pauseAutoPage = (idleResumeMs = 3000) => {
  if (autoPageResumeTimer) {
    window.clearTimeout(autoPageResumeTimer)
    autoPageResumeTimer = undefined
  }
  if (!store.config.autoPage) return
  autoPagePaused.value = true
  stopAutoPage()
  if (idleResumeMs > 0) {
    autoPageResumeTimer = window.setTimeout(resumeAutoPage, idleResumeMs)
  }
}
// 开关切换
watch(
  () => store.config.autoPage,
  on => (on ? startAutoPage() : stopAutoPage()),
)
// 打开目录/设置弹窗时暂停，关闭后恢复
watch([popCataVisible, readSettingsVisible], ([cata, settings]) => {
  if (cata || settings) {
    cancelPendingPage()
    pauseAutoPage(0)
  } else {
    resumeAutoPage()
  }
})
// 用户滚轮/触摸交互时暂停，停止操作一段时间后自动恢复（touchmove 保证长按拖动期间持续暂停）
const onUserScrollInput = () => {
  cancelPendingPage()
  pauseAutoPage()
}

// 字体
const fontFamily = computed(() => {
  if (store.config.font >= 0) {
    return settings.fonts[store.config.font]
  }
  return store.config.customFontName
})
const fontSize = computed(() => {
  return store.config.fontSize + 'px'
})

// 主题部分
const bodyColor = computed(() => settings.themes[theme.value].body)
const chapterColor = computed(() => settings.themes[theme.value].content)
const popupColor = computed(() => settings.themes[theme.value].popup)

const readWidth = computed(() => {
  if (!miniInterface.value) {
    return store.config.readWidth - 130 + 'px'
  } else {
    return window.innerWidth + 'px'
  }
})
const popupWidth = computed(() => {
  if (!miniInterface.value) {
    return store.config.readWidth - 33
  } else {
    return window.innerWidth - 33
  }
})
const bodyTheme = computed(() => {
  return {
    background: bodyColor.value,
  }
})
const chapterTheme = computed(() => {
  return {
    background: chapterColor.value,
    width: readWidth.value,
  }
})
const showToolBar = ref(false)
const leftBarTheme = computed(() => {
  return {
    background: popupColor.value,
    marginLeft: miniInterface.value
      ? 0
      : -(store.config.readWidth / 2 + 68) + 'px',
    display: miniInterface.value && !showToolBar.value ? 'none' : 'block',
  }
})
const rightBarTheme = computed(() => {
  return {
    background: popupColor.value,
    marginRight: miniInterface.value
      ? 0
      : -(store.config.readWidth / 2 + 52) + 'px',
    display: miniInterface.value && !showToolBar.value ? 'none' : 'block',
  }
})

/**
 * pc移动端判断 最大阅读宽度修正
 * 阅读宽度最小为640px 加上工具栏 68px 52px 取较大值 为 776px
 */
const onResize = () => {
  store.setMiniInterface(window.innerWidth < 776)
  const width = store.config.readWidth /**包含padding */
  checkPageWidth(width)
  scheduleContinuation()
}
/** 判断阅读宽度是否超出页面或者低于默认值640 */
const checkPageWidth = (readWidth: number) => {
  if (store.miniInterface) return
  if (readWidth < 640) store.config.readWidth = 640
  if (readWidth + 2 * 68 > window.innerWidth) store.config.readWidth -= 160
}
watch(
  () => store.config.readWidth,
  width => checkPageWidth(width),
)
// 顶部底部跳转
const top = ref<HTMLElement>()
const bottom = ref<HTMLElement>()
const jumpFromToolbar = (target: HTMLElement | undefined) => {
  if (stopLockedJump || !target) return
  onUserScrollInput()
  jumpWithKeyboardLock(target)
}

// 书架路由切换
const router = useRouter()
const toShelf = () => {
  router.push('/')
}

// 获取章节内容
const chapterData = ref<{ index: number; content: ReaderWebParagraph[]; title: string }[]>(
  [],
)
const noPoint = ref(true)
const prepareChapter = (bookUrl: string, index: number, data: ReaderWebChapter) => {
  const content = data.paragraphs.map(paragraph => ({ ...paragraph }))
  for (const paragraph of content) {
    if (/<img\b/.test(paragraph.html) && !/^\s*<img[^>]*src[^>]+>$/.test(paragraph.html)) {
      const document = new DOMParser().parseFromString(paragraph.html, 'text/html')
      for (const image of document.querySelectorAll('img[src]')) {
        image.setAttribute('src', API.getProxyImageUrl(
          bookUrl, image.getAttribute('src')!, store.config.readWidth,
        ))
      }
      paragraph.html = document.body.innerHTML
    }
  }
  return { index, content, title: data.title }
}

const getContent = (index: number, chapterPos = 0) => {
  cancelLockedJump()
  resetContinuation()
  store.setShowContent(false)
  // 正文重置后立即回到顶部，避免滚动动画与后续进度定位竞争。
  window.scrollTo({ top: 0, behavior: 'instant' })
  saveReadingBookProgressToBrowser(index, chapterPos)
  chapterData.value = []
  const bookUrl = store.readingBook.bookUrl
  const { title, index: chapterIndex } = catalog.value[index]

  loadingWrapper(
    API.getBookContent(bookUrl, chapterIndex).then(
      res => {
        if (res.data.isSuccess) {
          chapterData.value.push(prepareChapter(bookUrl, index, res.data.data))
          toChapterPos(chapterPos)
        } else {
          ElMessage({ message: res.data.errorMsg, type: 'error' })
          const content = [{ html: res.data.errorMsg, start: 0, endExclusive: 0 }]
          chapterData.value.push({ index, content, title })
        }
        store.setContentLoading(true)
        noPoint.value = false
        store.setShowContent(true)
        if (!res.data.isSuccess) {
          throw res.data
        }
      },
      err => {
        const content = [{ html: '获取章节内容失败！', start: 0, endExclusive: 0 }]
        chapterData.value.push({ index, content, title })
        store.setShowContent(true)
        throw err
      },
    ),
  )
}

// 无限加载追加正文后，继续滚到本次翻页的目标位置。
const continuationFailed = ref(false)
const pageScrollTolerance = 3
const fastPageScrollDuration = 180
let continuationRequest: AbortController | undefined
let continuationFrame = 0
let pendingPage: { target: number; waitingAt: number; duration: number } | undefined
let pageScroll: { target: number; frame: number } | undefined
let queuedPageDuration: number | undefined
let leavingReader = false
let bookshelfConfirmation: Promise<boolean> | undefined

const cancelPendingPage = () => {
  pendingPage = undefined
  queuedPageDuration = undefined
  if (pageScroll) {
    cancelAnimationFrame(pageScroll.frame)
    pageScroll = undefined
  }
}

const resetContinuation = () => {
  cancelPendingPage()
  continuationRequest?.abort()
  continuationRequest = undefined
  continuationFailed.value = false
  cancelAnimationFrame(continuationFrame)
  continuationFrame = 0
}

const nextChapterIndex = () => {
  const lastChapter = chapterData.value[chapterData.value.length - 1]
  if (lastChapter && catalog.value[lastChapter.index + 1]) return lastChapter.index + 1
}

const viewportHeight = () => document.documentElement.clientHeight
const scrollEnd = () => Math.max(
  0,
  (document.scrollingElement ?? document.documentElement).scrollHeight - viewportHeight(),
)
const scrollToPageEnd = (target: number, duration: number) => {
  if (pageScroll) cancelAnimationFrame(pageScroll.frame)
  const start = window.scrollY
  const distance = target - start
  const finish = () => {
    pageScroll = undefined
    if (pendingPage) pendingPage.waitingAt = window.scrollY
  }
  if (
    duration <= 0 || Math.abs(distance) <= pageScrollTolerance ||
    window.matchMedia('(prefers-reduced-motion: reduce)').matches
  ) {
    window.scrollTo({ top: target, behavior: 'instant' })
    finish()
    return
  }
  const startedAt = performance.now()
  const animate = (now: number) => {
    const progress = Math.min((now - startedAt) / duration, 1)
    const top = start + distance * progress * (2 - progress)
    window.scrollTo({ top, behavior: 'instant' })
    if (progress < 1) {
      pageScroll = { target, frame: requestAnimationFrame(animate) }
    } else {
      finish()
    }
  }
  pageScroll = { target, frame: requestAnimationFrame(animate) }
}

const loadContinuation = async (index: number) => {
  const request = new AbortController()
  continuationRequest = request
  const bookUrl = store.readingBook.bookUrl
  try {
    const { data } = await API.getBookContent(bookUrl, catalog.value[index].index, request.signal)
    if (request.signal.aborted) return
    if (!data.isSuccess) {
      continuationFailed.value = true
      pendingPage = undefined
      return
    }
    chapterData.value.push(prepareChapter(bookUrl, index, data.data))
    await nextTick()
  } catch {
    if (request.signal.aborted) return
    continuationFailed.value = true
    pendingPage = undefined
  } finally {
    if (continuationRequest === request) {
      continuationRequest = undefined
      scheduleContinuation()
    }
  }
}

const scheduleContinuation = () => {
  if (continuationFrame || leavingReader || !infiniteLoading.value || !showContent.value) return
  continuationFrame = requestAnimationFrame(() => {
    continuationFrame = 0
    const index = nextChapterIndex()
    const end = scrollEnd()
    if (pendingPage && (pendingPage.target <= end || index === undefined)) {
      const { target, duration } = pendingPage
      pendingPage = undefined
      scrollToPageEnd(Math.min(target, end), duration)
    }
    if (index === undefined || continuationRequest || continuationFailed.value) return
    if (pendingPage || end - window.scrollY <= 1.5 * viewportHeight()) {
      void loadContinuation(index)
    }
  })
}

const retryContinuation = () => {
  continuationFailed.value = false
  scheduleContinuation()
}

const onReaderScroll = () => {
  if (!pageScroll && pendingPage &&
      Math.abs(window.scrollY - pendingPage.waitingAt) > pageScrollTolerance) {
    cancelPendingPage()
  }
  scheduleContinuation()
}

watch([infiniteLoading, showContent], ([enabled, visible]) => {
  if (enabled && visible) scheduleContinuation()
  else resetContinuation()
})

// 章节进度跳转和计算
const chapter = ref()
const chapterRef = ref()
const toChapterPos = (pos: number) => {
  nextTick(() => {
    if (chapterRef.value.length === 1)
      chapterRef.value[0].scrollToReadedLength(pos)
  })
}

// 60秒保存一次进度
const saveBookProgressThrottle = useThrottleFn(
  () => store.saveBookProgress(),
  60000,
)

const onReadedLengthChange = (index: number, pos: number) => {
  saveReadingBookProgressToBrowser(index, pos)
  saveBookProgressThrottle()
}

// 文档标题
watchEffect(() => {
  document.title = catalog.value[chapterIndex.value]?.title || document.title
})

// 阅读记录保存浏览器
const saveReadingBookProgressToBrowser = (index: number, pos: number) => {
  // 保存pinia
  chapterIndex.value = index
  chapterPos.value = pos
}

// 进度同步
// 返回导航变化 同步请求会在获取书架前完成

/**
 * VisibilityChange https://developer.mozilla.org/zh-CN/docs/Web/API/Document/visibilitychange_event
 * 监听关闭页面 切换tab 返回桌面 等操作
 * 注意不用监听点击链接导航变化 不对Safari<14.5兼容处理
 **/
const onVisibilityChange = () => {
  const _bookProgress = bookProgress.value
  if (document.visibilityState == 'hidden' && _bookProgress) {
    store.saveBookProgress()
  }
  if (document.visibilityState === 'hidden') {
    cancelPendingPage()
    pauseAutoPage(0)
  } else {
    resumeAutoPage()
  }
}
// 定时同步

// 章节切换
const toNextChapter = () => {
  pauseAutoPage()
  store.setContentLoading(true)
  const index = chapterIndex.value + 1
  if (typeof catalog.value[index] !== 'undefined') {
    ElMessage({
      message: '下一章',
      type: 'info',
    })
    getContent(index)
    store.saveBookProgress()
  } else {
    ElMessage({
      message: '本章是最后一章',
      type: 'error',
    })
  }
}
const toPreChapter = () => {
  pauseAutoPage()
  store.setContentLoading(true)
  const index = chapterIndex.value - 1
  if (typeof catalog.value[index] !== 'undefined') {
    ElMessage({
      message: '上一章',
      type: 'info',
    })
    getContent(index)
    store.saveBookProgress()
  } else {
    ElMessage({
      message: '本章是第一章',
      type: 'error',
    })
  }
}

let stopLockedJump: (() => void) | undefined
const cancelLockedJump = () => {
  stopLockedJump?.()
  stopLockedJump = undefined
}

const pageForward = (duration: number) => {
  pauseAutoPage()
  const start = pageScroll?.target ?? window.scrollY
  const target = start + Math.max(1, viewportHeight() - 100)
  const waitingAt = Math.min(target, scrollEnd())
  if (target - waitingAt > pageScrollTolerance && nextChapterIndex() !== undefined) {
    continuationFailed.value = false
    pendingPage = { target, waitingAt, duration }
  }
  if (pageScroll?.target !== waitingAt) scrollToPageEnd(waitingAt, duration)
  scheduleContinuation()
}

const finishJump = () => {
  stopLockedJump = undefined
  if (queuedPageDuration !== undefined) {
    const duration = queuedPageDuration
    queuedPageDuration = undefined
    pageForward(duration)
  }
}

const jumpWithKeyboardLock = (target: number | HTMLElement, duration?: number) => {
  stopLockedJump = jump(target, { duration, callback: finishJump })
}

// 监听方向键
const handleKeyPress = (event: KeyboardEvent) => {
  const isChapterKey = event.key === 'ArrowLeft' || event.key === 'ArrowRight'
  if (bookshelfConfirmation || (stopLockedJump && !isChapterKey)) return
  if (['ArrowUp', 'ArrowDown', 'ArrowLeft', 'ArrowRight'].includes(event.key)) {
    pauseAutoPage()
  }
  switch (event.key) {
    case 'ArrowLeft':
      event.stopPropagation()
      event.preventDefault()
      toPreChapter()
      break
    case 'ArrowRight':
      event.stopPropagation()
      event.preventDefault()
      toNextChapter()
      break
    case 'ArrowUp':
      event.stopPropagation()
      event.preventDefault()
      if (document.documentElement.scrollTop === 0) {
        ElMessage.warning('已到达页面顶部')
      } else {
        jumpWithKeyboardLock(100 - viewportHeight(), store.config.jumpDuration)
      }
      break
    case 'ArrowDown':
      if (infiniteLoading.value) break
      event.stopPropagation()
      event.preventDefault()
      if (
        document.documentElement.clientHeight +
          document.documentElement.scrollTop ===
        document.documentElement.scrollHeight
      ) {
        ElMessage.warning('已到达页面底部')
      } else {
        jumpWithKeyboardLock(viewportHeight() - 100, store.config.jumpDuration)
      }
      break
  }
}

const onReaderKeyDown = (event: KeyboardEvent) => {
  if (bookshelfConfirmation) return
  const { key, target } = event
  const isForwardKey = key === ' ' || key === 'PageDown' || key === 'ArrowDown'
  if (
    infiniteLoading.value && isForwardKey && showContent.value && !leavingReader &&
    !event.defaultPrevented && !event.shiftKey && !event.ctrlKey && !event.altKey &&
    !event.metaKey && !event.isComposing && !popCataVisible.value && !readSettingsVisible.value &&
    !(target instanceof Element && target.closest(
      'button, input, select, textarea, a[href], summary, [contenteditable], [tabindex], [role="button"]',
    ))
  ) {
    event.preventDefault()
    if (pendingPage || (event.repeat && (key !== 'PageDown' || stopLockedJump))) return
    const duration = key === 'ArrowDown' ? store.config.jumpDuration : fastPageScrollDuration
    if (!stopLockedJump) pageForward(duration)
    else queuedPageDuration = duration
    return
  }

  if (key === 'ArrowUp' || (key === 'ArrowDown' && !infiniteLoading.value)) {
    event.preventDefault()
    event.stopPropagation()
  }
  if (['ArrowUp', 'ArrowDown', 'ArrowLeft', 'ArrowRight', 'PageUp', 'PageDown', 'Home', 'End'].includes(key) ||
      (key === ' ' && event.shiftKey)) {
    cancelPendingPage()
  }
}

onMounted(async () => {
  await store.loadWebConfig()
  if (leavingReader) return
  if (store.config.autoPage) startAutoPage()
  window.addEventListener('scroll', onReaderScroll, { passive: true })
  window.addEventListener('wheel', onUserScrollInput, { passive: true })
  window.addEventListener('touchstart', onUserScrollInput, { passive: true })
  window.addEventListener('touchmove', onUserScrollInput, { passive: true })
  window.addEventListener('pointerdown', cancelPendingPage, { passive: true })
  //获取书籍数据
  const bookUrl = sessionStorage.getItem('bookUrl')
  const name = sessionStorage.getItem('bookName')
  const author = sessionStorage.getItem('bookAuthor')
  const chapterIndex = Number(sessionStorage.getItem('chapterIndex') || 0)
  const chapterPos = Number(sessionStorage.getItem('chapterPos') || 0)
  const isSeachBook = sessionStorage.getItem('isSeachBook') === 'true'
  if (isNullOrBlank(bookUrl) || isNullOrBlank(name) || author === null) {
    ElMessage.warning('书籍信息为空，即将自动返回书架页面...')
    return setTimeout(toShelf, 500)
  }
  const book: typeof store.readingBook = {
    // @ts-expect-error: bookUrl name author is NON_Blank string here
    bookUrl,
    // @ts-expect-error: bookUrl name author is NON_Blank string here
    name,
    author,
    chapterIndex,
    chapterPos,
    isSeachBook,
  }
  onResize()
  window.addEventListener('resize', onResize)
  loadingWrapper(
    store.loadWebCatalog(book).then(chapters => {
      if (leavingReader) return
      store.setReadingBook(book)
      getContent(chapterIndex, chapterPos)
      window.addEventListener('keyup', handleKeyPress)
      window.addEventListener('keydown', onReaderKeyDown)
      // 兼容Safari < 14
      document.addEventListener('visibilitychange', onVisibilityChange)
      //第二次点击同一本书 页面标题不会变化
      document.title = '...'
      document.title = (name as string) + ' | ' + chapters[chapterIndex].title
    }),
  )
  initXboxGamepad({
    onScrollInput: () => {
      if (!leavingReader) onUserScrollInput()
    },
    onToggleCatalog: () => {
      popCataVisible.value = !popCataVisible.value
    },
  })
})

onUnmounted(() => {
  leavingReader = true
  cancelLockedJump()
  resetContinuation()
  window.removeEventListener('keyup', handleKeyPress)
  window.removeEventListener('keydown', onReaderKeyDown)
  window.removeEventListener('resize', onResize)
  window.removeEventListener('scroll', onReaderScroll)
  window.removeEventListener('wheel', onUserScrollInput)
  window.removeEventListener('touchstart', onUserScrollInput)
  window.removeEventListener('touchmove', onUserScrollInput)
  window.removeEventListener('pointerdown', cancelPendingPage)
  // 兼容Safari < 14
  document.removeEventListener('visibilitychange', onVisibilityChange)
  stopAutoPage()
  if (autoPageResumeTimer) {
    window.clearTimeout(autoPageResumeTimer)
    autoPageResumeTimer = undefined
  }
  readSettingsVisible.value = false
  popCataVisible.value = false
})

const addToBookShelfConfirm = async () => {
  const book = store.readingBook
  try {
    await ElMessageBox.confirm(`是否将《${book.name}》放入书架？`, '放入书架', {
      confirmButtonText: '确认',
      cancelButtonText: '否',
      type: 'info',
      /*
        ElMessageBox.confirm默认在触发hashChange事件时自动关闭
        按下物理返回键时触发hashChange事件
        使用router.push("/")则不会触发hashChange事件
        */
      closeOnHashChange: false,
    })
    isSeachBook.value = false
  } catch {
    const { data } = await API.deleteBook(book)
    if (!data.isSuccess) {
      ElMessage.error(data.errorMsg)
      return false
    }
  }
  sessionStorage.removeItem('isSeachBook')
  return true
}

onBeforeRouteLeave(() => {
  if (isSeachBook.value !== true) return
  cancelPendingPage()
  bookshelfConfirmation ??= addToBookShelfConfirm()
    .catch(() => false)
    .finally(() => (bookshelfConfirmation = undefined))
  return bookshelfConfirmation
})
</script>

<style lang="scss" scoped>
:deep(.pop-setting) {
  margin-left: 68px;
  top: 0;
}

:deep(.pop-cata) {
  margin-left: 10px;
}

.chapter-wrapper {
  padding: 0 4%;

  overflow-x: hidden;

  :deep(.no-point) {
    pointer-events: none;
  }

  .tool-bar {
    position: fixed;
    top: 0;
    left: 50%;
    z-index: 100;

    .tools {
      display: flex;
      flex-direction: column;

      .tool-icon {
        font-size: 18px;
        width: 58px;
        height: 48px;
        text-align: center;
        padding-top: 12px;
        cursor: pointer;
        outline: none;

        .iconfont {
          font-family: iconfont;
          width: 16px;
          height: 16px;
          font-size: 16px;
          margin: 0 auto 6px;
        }

        .icon-text {
          font-size: 12px;
        }
      }
    }
  }

  .read-bar {
    position: fixed;
    bottom: 0;
    right: 50%;
    z-index: 100;

    .tools {
      display: flex;
      flex-direction: column;

      .tool-icon {
        font-size: 18px;
        width: 42px;
        height: 31px;
        padding-top: 12px;
        text-align: center;
        align-items: center;
        cursor: pointer;
        outline: none;
        margin-top: -1px;

        .iconfont {
          font-family: iconfont;
          width: 16px;
          height: 16px;
          font-size: 16px;
          margin: 0 auto 6px;
        }
      }
    }
  }

  .chapter {
    font-family: 'Microsoft YaHei', PingFangSC-Regular, HelveticaNeue-Light,
      'Helvetica Neue Light', sans-serif;
    text-align: left;
    padding: 0 65px;
    min-height: 100vh;
    width: 670px;
    margin: 0 auto;

    .content {
      font-size: 18px;
      line-height: 1.8;
      font-family: 'Microsoft YaHei', PingFangSC-Regular, HelveticaNeue-Light,
        'Helvetica Neue Light', sans-serif;

      .bottom-bar,
      .top-bar {
        height: 64px;
      }

      .chapter-retry {
        display: flex;
        align-items: center;
        gap: 8px;
        margin-top: 16px;
      }
    }
  }
}

.day {
  :deep(.popup) {
    box-shadow:
      0 2px 4px rgba(0, 0, 0, 0.12),
      0 0 6px rgba(0, 0, 0, 0.04);
  }

  :deep(.tool-icon) {
    border: 1px solid rgba(0, 0, 0, 0.1);
    margin-top: -1px;
    color: #000;

    .icon-text {
      color: rgba(0, 0, 0, 0.4);
    }
  }

  :deep(.chapter) {
    border: 1px solid #d8d8d8;
    color: #262626;
  }
}

.night {
  :deep(.popup) {
    box-shadow:
      0 2px 4px rgba(0, 0, 0, 0.48),
      0 0 6px rgba(0, 0, 0, 0.16);
  }

  :deep(.tool-icon) {
    border: 1px solid #444;
    margin-top: -1px;
    color: #666;

    .icon-text {
      color: #666;
    }
  }

  :deep(.chapter) {
    border: 1px solid #444;
    color: #666;
  }

  :deep(.popper__arrow) {
    background: #666;
  }
}

@media screen and (max-width: 776px) {
  .chapter-wrapper {
    padding: 0;

    .tool-bar {
      left: 0;
      width: 100vw;
      margin-left: 0 !important;

      .tools {
        flex-direction: row;
        justify-content: space-between;

        .tool-icon {
          border: none;
        }
      }
    }

    .read-bar {
      right: 0;
      width: 100vw;
      margin-right: 0 !important;

      .tools {
        flex-direction: row;
        justify-content: space-between;
        padding: 0 15px;

        .tool-icon {
          border: none;
          width: auto;

          .iconfont {
            display: inline-block;
          }
        }
      }
    }

    .chapter {
      width: 100vw !important;
      padding: 0 20px;
      box-sizing: border-box;
    }
  }
}
</style>
