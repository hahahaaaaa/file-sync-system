<template>
  <!--
    阅读页视觉规范 v3 / 阅读页体验规范 v1.1（单文件示例：.tmp/qidian-reader.html）
    - 外层 page 底 + 800px 阅读面板（shadow-as-border），两侧留白承载 rail
    - 颜色只来自纸色明度阶（中性）+ 一支笔（--rd-accent，仅用于进度 / 当前章 / 收藏 / 焦点环）
    - 正文排版由 JS 覆写的 CSS 变量驱动：--reading-size / --lh / --ps
  -->
  <div
    ref="pageRef"
    class="novel-reader-page"
    :class="`theme-${readerSettings.theme}`"
  >
    <a class="sr-only rd-skip" href="#readerChapterTitle">跳到正文</a>

    <div class="rd-frame">
      <!-- 面板两侧的 rail 槽位：宽度写死 56px，rail 垂直居中放在槽位里。
           不用 50% / 100vw 计算定位：本项目构建链下混合单位的 calc 会算出错误偏移，
           rail 会压到正文上。槽位宽度固定后，rail 的位置只取决于面板两侧的剩余空间。 -->
      <div class="rd-rail-slot rd-rail-slot--left">
        <!-- ================= 左 rail ================= -->
        <aside class="rd-rail rd-rail--left" aria-label="阅读导航">
          <div class="rd-rail__group">
            <button type="button" class="rd-rail__btn" @click="onRailAction('shelf')">
              <LucideIcon name="Library" :size="20" />
              书架
            </button>
            <button type="button" class="rd-rail__btn" @click="onRailAction('sources')">
              <LucideIcon name="RefreshCcw" :size="20" />
              换源
            </button>
            <button type="button" class="rd-rail__btn" @click="openDrawer('toc')">
              <LucideIcon name="ListOrdered" :size="20" />
              目录
            </button>
            <button type="button" class="rd-rail__btn" @click="openDrawer('set')">
              <LucideIcon name="SlidersHorizontal" :size="20" />
              设置
            </button>
          </div>
          <div class="rd-rail__group">
            <button type="button" class="rd-rail__btn" @click="onRailAction('top')">
              <LucideIcon name="ArrowUp" :size="20" />
              顶部
            </button>
            <button type="button" class="rd-rail__btn" @click="onRailAction('bottom')">
              <LucideIcon name="ArrowDown" :size="20" />
              底部
            </button>
          </div>
        </aside>
      </div>

      <div
        class="rd-panel"
        :class="{ 'rd-toolbar-hidden': toolbarHidden }"
        @click="handlePanelClick"
      >
        <!-- ================= 顶栏 64 / 44 ================= -->
        <header class="rd-topbar">
          <button type="button" class="rd-icobtn" aria-label="返回，回到书架" @click="goBack">
            <LucideIcon name="ArrowLeft" :size="18" />
          </button>

          <div class="rd-titles">
            <p class="rd-titles__book" :title="novel?.title || '小说阅读'">{{ novel?.title || '小说阅读' }}</p>
            <p class="rd-titles__meta">
              <span class="rd-tm-long">{{ longMetaLabel }}</span>
              <span class="rd-tm-chap">本章 <span class="tabular-nums">{{ chapterPercent }}%</span></span>
            </p>
          </div>

          <span v-if="novel?.siteCode" class="rd-src">书源：{{ novel.siteCode }}</span>

          <div class="rd-topacts">
            <button
              type="button"
              class="rd-icobtn rd-topfav"
              :aria-pressed="Boolean(novel?.favorite)"
              :aria-label="novel?.favorite ? '已收藏，点击取消' : '收藏'"
              :disabled="loading.favorite"
              @click="toggleFavorite"
            >
              <LucideIcon name="Heart" :size="18" />
            </button>
            <button
              type="button"
              class="rd-icobtn rd-topfollow"
              :aria-pressed="followed"
              :aria-label="followed ? '已追更，点击取消' : '追更'"
              :disabled="followLoading"
              @click="toggleFollow"
            >
              <LucideIcon name="Rss" :size="18" />
            </button>
            <button
              type="button"
              class="rd-icobtn rd-topbookmark"
              :aria-pressed="currentBookmarked"
              aria-label="书签"
              @click="toggleBookmark"
            >
              <LucideIcon name="Bookmark" :size="18" />
            </button>
            <button
              ref="moreBtnRef"
              type="button"
              class="rd-icobtn rd-topmore"
              aria-haspopup="menu"
              :aria-expanded="moreOpen"
              aria-controls="rdMore"
              aria-label="更多"
              @click.stop="toggleMore"
            >
              <LucideIcon name="MoreHorizontal" :size="18" />
            </button>
          </div>

          <!-- 更多浮层 200 / 行高 44 -->
          <div id="rdMore" ref="moreRef" class="rd-popover" :class="{ 'is-open': moreOpen }" role="menu" aria-label="更多操作">
            <button type="button" class="rd-popover__item" role="menuitem" @click="runPopAction('search')">
              <LucideIcon name="Search" :size="18" />
              搜全书
            </button>
            <button type="button" class="rd-popover__item" role="menuitem" @click="runPopAction('info')">
              <LucideIcon name="Info" :size="18" />
              信息
            </button>
            <button type="button" class="rd-popover__item" role="menuitem" @click="runPopAction('switch')">
              <LucideIcon name="RefreshCcw" :size="18" />
              换个源
            </button>
            <button type="button" class="rd-popover__item" role="menuitem" @click="runPopAction('refresh')">
              <LucideIcon name="RotateCw" :size="18" />
              刷新
            </button>
            <hr class="rd-popover__sep">
            <button
              type="button"
              class="rd-popover__item"
              role="menuitemcheckbox"
              :aria-checked="readerSettings.theme === 'night'"
              @click="runPopAction('night')"
            >
              <LucideIcon :name="readerSettings.theme === 'night' ? 'Sun' : 'Moon'" :size="18" />
              <span>{{ readerSettings.theme === 'night' ? '日间' : '夜间' }}</span>
              <span class="rd-pswitch" aria-hidden="true" />
            </button>
            <button
              type="button"
              class="rd-popover__item"
              role="menuitemcheckbox"
              :aria-checked="ttsPlaying"
              @click="runPopAction('tts')"
            >
              <LucideIcon name="Volume2" :size="18" />
              听书
              <span class="rd-pswitch" aria-hidden="true" />
            </button>
            <hr class="rd-popover__sep">
            <button type="button" class="rd-popover__item" role="menuitem" @click="runPopAction('fav')">
              <LucideIcon name="Heart" :size="18" />
              <span>{{ novel?.favorite ? '取消收藏' : '收藏' }}</span>
            </button>
            <button
              type="button"
              class="rd-popover__item"
              role="menuitemcheckbox"
              :aria-checked="followed"
              @click="runPopAction('follow')"
            >
              <LucideIcon name="Rss" :size="18" />
              <span>{{ followed ? '取消追更' : '追更' }}</span>
              <span class="rd-pswitch" aria-hidden="true" />
            </button>
            <button type="button" class="rd-popover__item" role="menuitem" @click="runPopAction('top')">
              <LucideIcon name="ArrowUp" :size="18" />
              顶部
            </button>
            <button type="button" class="rd-popover__item" role="menuitem" @click="runPopAction('bottom')">
              <LucideIcon name="ArrowDown" :size="18" />
              底部
            </button>
          </div>
        </header>

        <!-- ================= 正文 ================= -->
        <main
          ref="readerScrollRef"
          class="rd-scroll"
          @scroll.passive="handleReaderScroll"
          @touchstart.passive="onReaderTouchStart"
          @touchend.passive="onReaderTouchEnd"
          @touchcancel.passive="onReaderTouchCancel"
          @pointerdown.passive="onReaderPointerDown"
          @pointerup.passive="onReaderPointerUp"
          @pointercancel.passive="onReaderPointerCancel"
          @mouseup="captureSelection"
        >
          <div class="rd-col">
            <div v-if="loading.initial" class="rd-state">
              <LucideIcon name="LoaderCircle" :size="22" class="animate-spin" />
              <span>{{ chapterFetchingBrowser ? '正在通过浏览器获取，约需 30 秒' : '加载中' }}</span>
            </div>

            <template v-else>
              <div v-if="chapterFetchingBrowser" class="rd-note rd-note--info">
                <LucideIcon name="LoaderCircle" :size="14" class="animate-spin" />
                <span class="rd-note__text">正在通过浏览器获取，约需 30 秒</span>
                <button type="button" class="rd-btn rd-btn--sm" @click="cancelBrowserFetch">取消</button>
              </div>
              <div v-if="browserFallbackNotice" class="rd-note rd-note--ok">
                <span class="rd-note__text">已通过浏览器回退获取本章 · 生效代理来源：浏览器会话</span>
                <button type="button" class="rd-btn rd-btn--sm" @click="browserFallbackNotice = false">知道了</button>
              </div>

              <!-- 章节加载失败：就地一条，文案 + 可操作入口 -->
              <div v-if="chapterError" class="rd-errbar" role="alert">
                <p class="rd-errbar__title">这一章没拉到</p>
                <p class="rd-errbar__desc">{{ chapterError.message }}</p>
                <div class="rd-errbar__acts">
                  <button
                    v-if="chapterError.action === 'settings'"
                    type="button"
                    class="rd-btn"
                    @click="goToSiteSettings"
                  >前往设置</button>
                  <button
                    v-else-if="chapterError.action === 'back'"
                    type="button"
                    class="rd-btn"
                    @click="goBack"
                  >返回</button>
                  <button
                    v-else
                    type="button"
                    class="rd-btn"
                    :aria-disabled="loading.chapter ? 'true' : null"
                    @click="retryChapter(chapterError.chapterId)"
                  >{{ loading.chapter ? '重试中…' : '重试' }}</button>
                  <button type="button" class="rd-btn" @click="onErrorSwitchSource">换个源</button>
                </div>
              </div>

              <article
                v-for="chapter in loadedChapters"
                :id="chapterAnchorId(chapter.id)"
                :key="chapter.id"
                class="rd-chapter"
                :data-chapter-id="chapter.id"
              >
                <header class="rd-chap-head">
                  <h1
                    :id="chapter.id === currentChapterId ? 'readerChapterTitle' : undefined"
                    class="rd-chap-title"
                    tabindex="-1"
                  >{{ chapter.title || `第 ${chapter.chapterNo} 章` }}</h1>
                  <div class="rd-chap-meta">
                    <span>本章字数：{{ chapterWordCount(chapter).toLocaleString('zh-CN') }} 字</span>
                    <span v-if="chapterPornRate(chapter)">肉量：{{ chapterPornRate(chapter) }}</span>
                    <span>共 {{ chapters.length }} 章</span>
                  </div>
                </header>
                <div class="rd-content" :style="readerContentStyle">
                  <ReaderAudioMode
                    v-if="chapter.audioUrl"
                    :audio-url="chapter.audioUrl"
                    :title="chapter.title"
                    :can-go-prev="Boolean(previousChapter)"
                    :can-go-next="Boolean(nextChapter)"
                    @prev="jumpToChapter(previousChapter)"
                    @next="jumpToChapter(nextChapter)"
                  />
                  <div
                    v-else-if="chapter.richHtml"
                    class="reader-rich"
                    v-html="chapter.richHtml"
                  />
                  <ReaderImageMode
                    v-else-if="chapter.imageUrls && chapter.imageUrls.length"
                    :images="chapter.imageUrls"
                    :resolve-url="url => imageProxyUrl(url, undefined, chapter.sourceUrl, novel?.siteCode)"
                  />
                  <template v-else>
                    <p
                      v-for="(paragraph, index) in chapter.paragraphs"
                      :id="paragraphAnchorId(chapter.id, index)"
                      :key="`${chapter.id}-${index}`"
                      class="rd-paragraph"
                      :data-chapter-id="chapter.id"
                      :data-paragraph-index="index"
                    >
                      <button v-if="chapter.illustrations[index]" type="button" class="rd-illustration"
                        aria-label="放大插图" @click.stop="previewUrl = chapter.illustrations[index]; previewOpen = true">
                        <img :src="chapter.illustrations[index]" alt="插图" loading="lazy" />
                      </button>
                      <GButton v-else-if="chapter.restoreIndex === index" size="sm" :disabled="chapter.restoring"
                        @click.stop="restoreIllustrations(chapter)">
                        {{ chapter.restoring ? '正在补图…' : '补齐本章插图（可能消耗阅读额度）' }}
                      </GButton>
                      <template v-else>{{ paragraph }}</template>
                    </p>
                    <p v-if="chapter.paragraphs.length === 0" class="rd-paragraph rd-paragraph--empty">暂无正文</p>
                  </template>
                </div>
              </article>
            </template>

            <!-- 章末翻页条 56 / 圆角 28 -->
            <nav class="rd-pager" aria-label="章末翻页">
              <button
                type="button"
                class="rd-pager__btn rd-pager__btn--prev"
                :aria-disabled="!previousChapter ? 'true' : null"
                @click="jumpToChapter(previousChapter)"
              >
                <LucideIcon name="ChevronLeft" :size="20" />
                上一章
              </button>
              <button
                type="button"
                class="rd-pager__btn rd-pager__btn--next"
                :aria-disabled="!nextChapter ? 'true' : null"
                @click="jumpToChapter(nextChapter)"
              >
                下一章
                <LucideIcon name="ChevronRight" :size="20" />
              </button>
            </nav>

            <p class="rd-hint">
              <span v-if="loading.nextChapter">正在加载下一章…</span>
              <span v-else-if="!nextChapter">已读完</span>
            </p>
          </div>
        </main>

        <!-- 选中文字后浮出的快捷动作：把这段文字加成正文替换规则（设置里可关） -->
        <button
          v-if="selectionAction"
          type="button"
          class="rd-selrule"
          :style="{ left: `${selectionAction.x}px`, top: `${selectionAction.y}px` }"
          @pointerdown.prevent
          @click="openSelectionRule"
        >
          <LucideIcon name="Plus" :size="14" />
          添加正文规则
        </button>

        <!-- ================= 手机底部四键 60 ================= -->
        <nav class="rd-tabbar" aria-label="阅读操作">
          <button type="button" class="rd-tabbar__btn" @click="openDrawer('toc')">
            <LucideIcon name="ListOrdered" :size="20" />
            <span>目录</span>
          </button>
          <button
            type="button"
            class="rd-tabbar__btn"
            :aria-disabled="!previousChapter ? 'true' : null"
            @click="jumpToChapter(previousChapter)"
          >
            <LucideIcon name="ChevronLeft" :size="20" />
            <span>上一章</span>
          </button>
          <button
            type="button"
            class="rd-tabbar__btn"
            :aria-disabled="!nextChapter ? 'true' : null"
            @click="jumpToChapter(nextChapter)"
          >
            <LucideIcon name="ChevronRight" :size="20" />
            <span>下一章</span>
          </button>
          <button type="button" class="rd-tabbar__btn" @click="openDrawer('set')">
            <LucideIcon name="SlidersHorizontal" :size="20" />
            <span>设置</span>
          </button>
        </nav>
      </div>

      <!-- ================= 右 rail ================= -->
      <div class="rd-rail-slot rd-rail-slot--right">
        <aside class="rd-rail rd-rail--right" aria-label="阅读工具">
          <div class="rd-rail__group">
            <button
              type="button"
              class="rd-rail__btn"
              :aria-pressed="currentBookmarked"
              aria-label="书签"
              @click="toggleBookmark"
            >
              <LucideIcon name="Bookmark" :size="20" />
              书签
            </button>
            <button type="button" class="rd-rail__btn" @click="onRailAction('search')">
              <LucideIcon name="Search" :size="20" />
              搜全书
            </button>
            <button type="button" class="rd-rail__btn" @click="onRailAction('info')">
              <LucideIcon name="Info" :size="20" />
              信息
            </button>
            <button type="button" class="rd-rail__btn" @click="onRailAction('refresh')">
              <LucideIcon name="RotateCw" :size="20" />
              刷新
            </button>
            <button
              type="button"
              class="rd-rail__btn"
              :aria-pressed="readerSettings.theme === 'night'"
              :aria-label="readerSettings.theme === 'night' ? '日间模式' : '夜间模式'"
              @click="toggleReaderNight"
            >
              <LucideIcon :name="readerSettings.theme === 'night' ? 'Sun' : 'Moon'" :size="20" />
              {{ readerSettings.theme === 'night' ? '日间' : '夜间' }}
            </button>
            <button
              type="button"
              class="rd-rail__btn"
              :aria-pressed="ttsPlaying"
              :aria-label="ttsPlaying ? '朗读中，点击暂停' : '听书'"
              @click="toggleTts"
            >
              <LucideIcon name="Volume2" :size="20" />
              {{ ttsPlaying ? '朗读中' : '听书' }}
            </button>
          </div>
        </aside>
      </div>
    </div>


    <!-- ================= 遮罩 + 弹层 ================= -->
    <div class="rd-backdrop" :class="{ 'is-open': drawerOpen }" @click="closeDrawer" />

    <!-- 目录：桌面右侧 400px 抽屉 / 手机底部抽屉 -->
    <section
      class="rd-dialog rd-dialog--toc"
      :class="{ 'is-open': drawer === 'toc' }"
      :aria-hidden="drawer === 'toc' ? 'false' : 'true'"
      role="dialog"
      aria-modal="true"
      aria-label="目录"
      tabindex="-1"
    >
      <div class="rd-dialog__head">
        <h2 class="rd-dialog__title">目录</h2>
        <button type="button" class="rd-icobtn" aria-label="关闭目录" @click="closeDrawer">
          <LucideIcon name="X" :size="18" />
        </button>
      </div>

      <div class="rd-toc__tools">
        <input
          v-model="chapterSearch"
          class="rd-input"
          type="search"
          placeholder="搜索章节标题"
          aria-label="搜索章节"
          @keydown.escape="chapterSearch = ''"
        >
        <button v-if="isUaaNovel" type="button" class="rd-btn" :aria-disabled="directoryRefreshing ? 'true' : null" @click="refreshDirectory">
          {{ directoryRefreshing ? '刷新中…' : '刷新目录' }}
        </button>
        <button type="button" class="rd-btn" @click="scrollToCurrentChapter">定位当前</button>
      </div>

      <div ref="chapterListRef" class="rd-toc__list">
        <template v-for="group in filteredChapterGroups" :key="group.key">
          <div v-if="group.volume" class="rd-toc__volume">
            <span class="rd-toc__volume-name">{{ group.volume }}</span>
            <span v-if="group.volumeTitle" class="rd-toc__volume-sub">{{ group.volumeTitle }}</span>
            <span class="rd-toc__volume-count">{{ group.items.length }} 章</span>
          </div>
          <button
            v-for="chapter in group.items"
            :key="chapter.id"
            type="button"
            class="rd-toc__row"
            :class="{ 'is-in-volume': Boolean(group.volume) }"
            :data-chapter-id="chapter.id"
            :aria-current="chapter.id === currentChapterId ? 'true' : 'false'"
            @click="selectChapter(chapter)"
          >
            <span class="rd-toc__name">{{ chapter.chapterNo ? `${chapter.chapterNo}. ` : '' }}{{ chapter.title || '未命名章节' }}</span>
            <span v-if="!chapterCached(chapter)" class="rd-toc__flag">未缓存</span>
            <span v-else-if="chapterUnread(chapter)" class="rd-toc__flag rd-toc__flag--unread">未查看</span>
          </button>
        </template>
        <div v-if="!filteredChapters.length" class="rd-toc__empty">没有匹配的章节</div>
      </div>

      <div class="rd-toc__foot">
        <div aria-live="polite">
          <div>已缓存 {{ cachedChapterCount }} / 共 {{ chapters.length }} 章</div>
          <div v-if="canCacheBook && cacheMessage">{{ cacheMessage }}</div>
        </div>
        <button v-if="canCacheBook && (cacheActive || cachedChapterCount < chapters.length)"
          class="rd-btn" type="button" :disabled="cacheBusy"
          @click="toggleBookCache">{{ cacheActive ? '停止缓存' : '整本缓存' }}</button>
        <span v-else-if="!canCacheBook">缓存状态每 5 秒自动同步</span>
      </div>
    </section>

    <!-- 阅读设置：桌面居中 440px / 手机底部抽屉 -->
    <section
      class="rd-dialog rd-dialog--set"
      :class="{ 'is-open': drawer === 'set' }"
      :aria-hidden="drawer === 'set' ? 'false' : 'true'"
      role="dialog"
      aria-modal="true"
      aria-label="阅读设置"
      tabindex="-1"
    >
      <div class="rd-dialog__head">
        <h2 class="rd-dialog__title">阅读设置</h2>
        <button type="button" class="rd-icobtn" aria-label="关闭设置" @click="closeDrawer">
          <LucideIcon name="X" :size="18" />
        </button>
      </div>

      <div class="rd-set">
        <div class="rd-set__row">
          <span class="rd-set__label">替换规则</span>
          <button
            type="button"
            class="rd-toggle"
            role="switch"
            :aria-checked="readerSettings.applyContentRules"
            aria-label="替换规则"
            @click="toggleContentRules"
          />
        </div>

        <div class="rd-set__row">
          <span class="rd-set__label">选中文字添加规则</span>
          <button
            type="button"
            class="rd-toggle"
            role="switch"
            :aria-checked="readerSettings.selectionRule"
            aria-label="选中文字添加正文规则"
            @click="toggleSelectionRule"
          />
        </div>
        <p class="rd-field__hint">开启后，选中正文文字会浮出「添加正文规则」，一键把这段文字加成删除规则。</p>

        <div class="rd-field">
          <div class="rd-field__head">
            <label class="rd-set__label" :for="`${uid}-fs`">字号</label>
            <span class="rd-field__val">{{ effectiveFontSize }} px</span>
          </div>
          <div class="rd-slider">
            <div class="rd-slider__track" />
            <div class="rd-slider__fill" :style="{ width: fillOf('fs', effectiveFontSize) }" />
            <input
              :id="`${uid}-fs`"
              class="rd-slider__input"
              type="range"
              min="15"
              :max="maxFontSize"
              step="1"
              :value="effectiveFontSize"
              aria-label="字号"
              @input="onFontSizeInput"
            >
          </div>
          <p class="rd-field__hint">当前约 {{ charsPerLine }} 字/行</p>
        </div>

        <div class="rd-field">
          <div class="rd-field__head">
            <label class="rd-set__label" :for="`${uid}-lh`">行高</label>
            <span class="rd-field__val">{{ Number(readerSettings.lineHeight).toFixed(1) }}</span>
          </div>
          <div class="rd-slider">
            <div class="rd-slider__track" />
            <div class="rd-slider__fill" :style="{ width: fillOf('lh', readerSettings.lineHeight) }" />
            <input
              :id="`${uid}-lh`"
              class="rd-slider__input"
              type="range"
              min="1.6"
              max="2.4"
              step="0.1"
              :value="readerSettings.lineHeight"
              aria-label="行高"
              @input="event => (readerSettings.lineHeight = Number(event.target.value))"
            >
          </div>
        </div>

        <div class="rd-field">
          <div class="rd-field__head">
            <label class="rd-set__label" :for="`${uid}-ps`">段间距</label>
            <span class="rd-field__val">{{ (readerSettings.paragraphSpacing / 10).toFixed(1) }} em</span>
          </div>
          <div class="rd-slider">
            <div class="rd-slider__track" />
            <div class="rd-slider__fill" :style="{ width: fillOf('ps', readerSettings.paragraphSpacing / 10) }" />
            <input
              :id="`${uid}-ps`"
              class="rd-slider__input"
              type="range"
              min="0"
              max="1.2"
              step="0.1"
              :value="readerSettings.paragraphSpacing / 10"
              aria-label="段间距"
              @input="onParagraphSpacingInput"
            >
          </div>
          <p v-show="readerSettings.paragraphSpacing <= 0.5" class="rd-field__hint">段间无空隙，长段落会连成一片</p>
        </div>

        <div class="rd-field">
          <span class="rd-set__label">主题</span>
          <div class="rd-seg" role="radiogroup" aria-label="主题">
            <button
              v-for="option in themeOptions"
              :key="option.value"
              type="button"
              class="rd-seg__item"
              role="radio"
              :aria-checked="readerSettings.theme === option.value"
              @click="setReaderTheme(option.value)"
            >{{ option.label }}</button>
          </div>
        </div>

        <div class="rd-field">
          <label class="rd-set__label" :for="`${uid}-profile`">浏览器会话（阅读回退）</label>
          <select
            :id="`${uid}-profile`"
            class="rd-select"
            :value="engineProfileId"
            @change="onEngineProfileChange"
          >
            <option v-if="!engineProfileOptions.length" value="">当前无在线会话</option>
            <option v-for="option in engineProfileOptions" :key="option.value" :value="option.value">
              {{ option.label }}
            </option>
          </select>
          <p v-if="!engineProfileOptions.length" class="rd-field__hint">
            当前无在线会话，请到 站点设置 → 浏览器会话 启动一个
          </p>
          <p v-else class="rd-field__hint">默认选中在线会话，保存后 60s 内生效；阅读器不展示代理明细</p>
        </div>
      </div>
    </section>

    <!-- 换源 / 书签 / 全书搜索 / 书籍信息 -->
    <ReaderSourceSwitchDialog
      v-model="sourceSwitchVisible"
      :article-id="articleId"
      :initial-keyword="novel?.title || ''"
      @switched="onSourceSwitched"
    />

    <GDialog v-model="previewOpen" title="插图" width="960px">
      <img v-if="previewOpen" :src="previewUrl" class="w-full h-auto" alt="插图" />
    </GDialog>
    <GDialog v-model="bookmarkVisible" title="书签" width="420px">
      <div class="grid gap-3">
        <GButton icon="BookmarkPlus" @click="toggleBookmark">
          为当前章{{ currentBookmarked ? '移除' : '添加' }}书签
        </GButton>
        <div class="grid max-h-[46vh] gap-1 overflow-y-auto">
          <div v-for="(item, index) in bookmarks" :key="index" class="flex items-center gap-2 rounded px-2 py-2 shadow-border-light">
            <button type="button" class="min-w-0 flex-1 truncate text-left text-sm" @click="jumpToBookmark(item)">{{ item.title }}</button>
            <GButton size="small" icon="Trash2" @click="removeBookmark(index)" />
          </div>
          <GEmpty v-if="!bookmarks.length" description="暂无书签" />
        </div>
      </div>
    </GDialog>

    <GDialog v-model="fullSearchVisible" title="全书搜索" width="480px">
      <div class="grid gap-3">
        <div class="flex gap-2">
          <GInput v-model="fullSearchKeyword" clearable placeholder="在已加载章节中搜索" @keyup.enter="runFullSearch" />
          <GButton icon="Search" @click="runFullSearch">搜索</GButton>
        </div>
        <div class="grid max-h-[46vh] gap-1 overflow-y-auto">
          <button
            v-for="(item, index) in fullSearchResults"
            :key="index"
            type="button"
            class="rounded px-2 py-2 text-left text-sm hover:bg-gray-50"
            @click="jumpToSearchResult(item)"
          >
            <span class="block truncate font-medium">{{ item.title }}</span>
            <span class="block truncate text-xs text-gray-500">{{ item.excerpt }}</span>
          </button>
          <GEmpty v-if="!fullSearchResults.length" description="输入关键字搜索已加载章节" />
        </div>
      </div>
    </GDialog>

    <GDialog v-model="infoVisible" title="书籍信息" width="420px">
      <div class="grid gap-2 text-sm">
        <p class="text-base font-semibold text-gray-900">{{ novel?.title || '—' }}</p>
        <p class="text-gray-600">作者：{{ novel?.author || '未知' }}</p>
        <p class="text-gray-600">书源：{{ novel?.siteCode || '—' }}</p>
        <p class="text-gray-600">章节：{{ chapters.length }} 章</p>
        <p class="text-gray-600">字数：{{ novel?.wordCount || 0 }}</p>
        <template v-if="supportsIllustrations(novel?.siteCode) && novel?.contentType !== 'comic'">
          <GButton v-if="!missingIds.length" :disabled="checkingImages" @click="checkIllustrations">
            {{ checkingImages ? '检查中…' : '检查全书缺失插图' }}
          </GButton>
          <GButton v-else :disabled="batchRunning" @click="fillBookIllustrations">
            {{ batchRunning ? '正在补图' : '补齐插图' }}（剩余 {{ missingIds.length }} 章）
          </GButton>
          <p v-if="missingIds.length" class="text-xs text-gray-600">
            {{ isUaaNovel ? 'UAA 章节可能消耗阅读额度。' : '请确保 Pixiv 站点会话已登录。' }}关闭窗口后，当前章节完成即停止。
          </p>
        </template>
        <p v-if="novel?.intro" class="leading-6 text-gray-600">{{ novel.intro }}</p>
      </div>
    </GDialog>

    <!-- 选中文字 → 快速添加正文规则 -->
    <GDialog v-model="selectionRuleVisible" title="添加正文规则" width="480px">
      <div class="grid gap-3">
        <label class="grid gap-1">
          <span class="text-xs text-gray-500">规则名称</span>
          <GInput v-model="selectionRuleForm.name" placeholder="如：站点宣传句" />
        </label>
        <label class="grid gap-1">
          <span class="text-xs text-gray-500">匹配内容</span>
          <textarea v-model="selectionRuleForm.pattern" rows="3" class="rd-rule-input" />
        </label>
        <label class="grid gap-1">
          <span class="text-xs text-gray-500">替换为（留空 = 删除匹配内容）</span>
          <GInput v-model="selectionRuleForm.replacement" />
        </label>
        <label class="flex items-center gap-2 text-sm text-gray-600">
          <input v-model="selectionRuleForm.isRegex" type="checkbox" />
          按正则匹配（默认按普通文字匹配，特殊符号无需转义）
        </label>
        <label class="grid gap-1">
          <span class="text-xs text-gray-500">适用站点（留空 = 全部站点）</span>
          <GInput v-model="selectionRuleForm.siteCode" placeholder="如 uaa" />
        </label>
        <p class="text-xs leading-5 text-gray-500">
          规则保存到「小说采集 → 采集规则 → 正文规则」末尾。已开启「替换规则」时会立即重新加载本章；否则重新打开章节后生效。
        </p>
      </div>
      <template #footer>
        <GButton @click="selectionRuleVisible = false">取消</GButton>
        <GButton type="primary" :loading="selectionRuleSaving" @click="submitSelectionRule">保存规则</GButton>
      </template>
    </GDialog>

    <div class="rd-toast" :class="{ 'is-open': Boolean(toastMessage) }" role="status">{{ toastMessage }}</div>
  </div>
</template>

<script setup>
import { computed, nextTick, onBeforeUnmount, onMounted, reactive, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { toast } from '@/utils/toast'
import { startBookCache } from '@/utils/bookCache'
import LucideIcon from '@/components/LucideIcon'
import { GButton, GDialog, GEmpty, GInput } from '@/components/ui'
import { crawlerApi, novelReaderApi, novelsApi, readerEngineApi, uaaReadApi } from '@/api/crawler'
import { imageProxyUrl } from '@/api/readerExtra'
import { mapChapterIllustrations, supportsIllustrations } from '@/utils/chapterIllustrations'
import { useFollow } from '@/composables/useFollow'
import { useBackGuard } from '@/composables/useBackGuard'
import { useIsMobile } from '@/composables/useIsMobile'
import { anyOverlayOpen } from '@/composables/useOverlayBehavior'
import { buildRichChapterHtml, extractImageUrls } from '@/utils/readerMedia'
import { groupChaptersByVolume } from '@/utils/chapterVolume'
import ReaderAudioMode from '@/components/reader/ReaderAudioMode.vue'
import ReaderImageMode from '@/components/reader/ReaderImageMode.vue'
import ReaderSourceSwitchDialog from '@/components/reader/ReaderSourceSwitchDialog.vue'

const route = useRoute()
const router = useRouter()
const articleId = computed(() => Number(route.params.id))
// 卸载钩子里 route.params 已经切到目标路由（可能没有 id）→ articleId 变 NaN，
// 这里记住进页面时解析出的 id，保存进度时兜底，避免发出 /novels/NaN/reading-progress
const stableArticleId = ref(articleId.value)
const resolveArticleId = () => {
  const current = articleId.value
  if (Number.isFinite(current) && current > 0) return current
  const fallback = Number(stableArticleId.value)
  return Number.isFinite(fallback) && fallback > 0 ? fallback : null
}
const novel = ref(null)
const chapters = ref([])
const loadedChapters = ref([])
const currentChapterId = ref(null)
const currentParagraphIndex = ref(0)
const currentParagraphOffset = ref(0)
const chapterSearch = ref('')
const readerScrollRef = ref(null)
const pageRef = ref(null)
const chapterListRef = ref(null)
const chapterError = ref(null)
const directoryRefreshing = ref(false)
// §4.3 浏览器回退加载态与成功提示
const browserFetchDismissed = ref(false)
const browserFallbackNotice = ref(false)
// §4.2 / G38：阅读器设置里的全局浏览器会话下拉
const engineProfileId = ref(null)
const engineProfileOptions = ref([])
// 在线阅读（UAA 按需入库）：从小说库「在线阅读」tab 跳进来时带 accountId，读章请求透传给后端
const readerAccountId = computed(() => {
  const value = Number(route.query.accountId)
  return Number.isFinite(value) && value > 0 ? value : null
})
const loading = reactive({ initial: false, nextChapter: false, saving: false, favorite: false, chapter: false })
const readerSettings = reactive(loadReaderSettings())
let saveTimer = null
let scrollTimer = null
let observer = null
let restoredProgress = null

const currentChapterIndex = computed(() => chapters.value.findIndex(chapter => chapter.id === currentChapterId.value))
const currentChapter = computed(() => chapters.value[currentChapterIndex.value] || null)
const previousChapter = computed(() => currentChapterIndex.value > 0 ? chapters.value[currentChapterIndex.value - 1] : null)
const nextChapter = computed(() => currentChapterIndex.value >= 0 ? chapters.value[currentChapterIndex.value + 1] : null)
const hasNextChapter = computed(() => {
  if (loadedChapters.value.length === 0) return false
  const last = loadedChapters.value[loadedChapters.value.length - 1]
  return chapters.value.some(chapter => chapter.id === last.id)
    && chapters.value.findIndex(chapter => chapter.id === last.id) < chapters.value.length - 1
})
const progressPercent = computed(() => {
  if (!chapters.value.length || currentChapterIndex.value < 0) return 0
  const chapterProgress = chapters.value.length <= 1 ? 1 : currentChapterIndex.value / chapters.value.length
  return Math.min(100, Math.max(0, chapterProgress * 100))
})
// 顶栏：第 N 章 · 共 M 章 · 全书 P%
const longMetaLabel = computed(() => {
  if (!chapters.value.length) return '暂无章节'
  const no = currentChapter.value?.chapterNo || currentChapterIndex.value + 1
  return `第 ${no} 章 · 共 ${chapters.value.length} 章 · 全书 ${Math.round(progressPercent.value)}%`
})
const cachedChapterCount = computed(() => chapters.value.filter(chapter => chapter.contentState !== 'PENDING').length)
// 「未缓存」= 只有目录、没有正文；「未查看」= 有正文但还没读到。
// readChapterNo 必须是响应式的：翻章 / 保存进度 / 5 秒对账都要把它往前推，
// 否则角标会一直停留在打开页面时的进度。
const chapterCached = (chapter) => chapter?.contentState !== 'PENDING'
const readChapterNo = ref(0)
const markChapterRead = (chapter) => {
  const no = Number(chapter?.chapterNo) || 0
  if (no > readChapterNo.value) readChapterNo.value = no
}
const chapterUnread = (chapter) => readChapterNo.value > 0
  && chapterCached(chapter)
  && (Number(chapter?.chapterNo) || 0) > readChapterNo.value
const filteredChapters = computed(() => {
  const keyword = chapterSearch.value.trim().toLowerCase()
  if (!keyword) return chapters.value
  return chapters.value.filter(chapter => {
    return String(chapter.chapterNo || '').includes(keyword)
      || String(chapter.title || '').toLowerCase().includes(keyword)
  })
})
// 分卷：卷名被 worker 并进该卷第一章标题，这里按卷分组展示（不改库）
const filteredChapterGroups = computed(() => groupChaptersByVolume(filteredChapters.value))

// §4.1 / §4.2：rail、翻页条、书签、全书搜索、换源、听书
const sourceSwitchVisible = ref(false)
const bookmarkVisible = ref(false)
const fullSearchVisible = ref(false)
const infoVisible = ref(false)
const fullSearchKeyword = ref('')
const fullSearchResults = ref([])
const ttsPlaying = ref(false)

// 抽屉（目录 / 设置）与「更多」浮层：同一时刻只打开一个
const drawer = ref(null)
const drawerOpen = computed(() => drawer.value !== null)
const moreOpen = ref(false)
const moreBtnRef = ref(null)
const moreRef = ref(null)
const toastMessage = ref('')
let toastTimer = null
const uid = `rd${Math.random().toString(36).slice(2, 8)}`

/* ---------- 触屏手势（交互规范 §6.2）：滑=翻章，点左右 1/3=纵向翻屏 ----------
   阈值与参考实现一致：|Δx|≥40、|Δx|>1.5|Δy|、Δt≤600ms，连翻锁 350ms。
   touch / pointer 均 passive、全程不 preventDefault；任一禁用条件命中即完全交还原生行为。
   reduced-motion 只影响动画（页面级媒体查询已关闭过场），不剥夺翻章能力。 */
const isMobile = useIsMobile()
const toolbarHidden = ref(false)
const SWIPE_MIN_DISTANCE = 40
const SWIPE_DOMINANCE = 1.5
const SWIPE_MAX_DURATION = 600
const TURN_LOCK_MS = 350
const INTERACTIVE_SELECTOR = 'button, a, input, textarea, select, [data-no-swipe]'
const panelsOpen = computed(() => drawerOpen.value || moreOpen.value
  || bookmarkVisible.value || fullSearchVisible.value || infoVisible.value
  || sourceSwitchVisible.value)
const gestureDisabled = computed(() => !isMobile.value || loading.initial || panelsOpen.value)
// anyOverlayOpen 是非响应式函数，必须在事件发生时读，不能塞进 computed 缓存。
const gestureBlocked = () => gestureDisabled.value || anyOverlayOpen()
const hasSelection = () => Boolean(document.getSelection?.()?.toString?.())
let touchStart = null
let pointerStart = null
let lastTurnAt = 0

const turnChapterByGesture = (direction) => {
  const now = Date.now()
  if (now - lastTurnAt < TURN_LOCK_MS) return
  lastTurnAt = now
  if (direction === 'next') jumpToChapter(nextChapter.value)
  else jumpToChapter(previousChapter.value)
}

const onReaderTouchStart = (event) => {
  if (gestureBlocked()) { touchStart = null; return }
  if (event.touches?.length !== 1) { touchStart = null; return }
  const touch = event.touches[0]
  touchStart = { x: touch.clientX, y: touch.clientY, t: Date.now(), target: event.target }
}

const onReaderTouchEnd = (event) => {
  const from = touchStart
  touchStart = null
  if (!from || gestureBlocked()) return
  const touch = event.changedTouches?.[0]
  if (!touch) return
  if (from.target?.closest?.(INTERACTIVE_SELECTOR)) return
  // 选区快捷键（选中文字 → 添加正文规则）：触摸设备在松手后读一次选区
  captureSelection()
  if (hasSelection()) return
  const dx = touch.clientX - from.x
  const dy = touch.clientY - from.y
  const dt = Date.now() - from.t
  if (Math.abs(dx) >= SWIPE_MIN_DISTANCE
    && Math.abs(dx) > SWIPE_DOMINANCE * Math.abs(dy)
    && dt <= SWIPE_MAX_DURATION) {
    turnChapterByGesture(dx < 0 ? 'next' : 'prev')
  }
}

const onReaderTouchCancel = () => { touchStart = null }

const onReaderPointerDown = (event) => {
  if (gestureBlocked() || event.pointerType === 'mouse') { pointerStart = null; return }
  pointerStart = { x: event.clientX, y: event.clientY, t: Date.now(), target: event.target }
}

const onReaderPointerUp = (event) => {
  const from = pointerStart
  pointerStart = null
  if (!from || gestureBlocked() || event.pointerType === 'mouse') return
  if (Math.hypot(event.clientX - from.x, event.clientY - from.y) >= 10) return
  if (Date.now() - from.t >= SWIPE_MAX_DURATION) return
  if (from.target?.closest?.(INTERACTIVE_SELECTOR)) return
  if (hasSelection()) return
  const scroller = readerScrollRef.value
  const rect = scroller?.getBoundingClientRect?.()
  if (!rect || !rect.width) return
  const x = event.clientX - rect.left
  if (x < rect.width / 3) scroller.scrollTop -= scroller.clientHeight * 0.9
  else if (x > rect.width * 2 / 3) scroller.scrollTop += scroller.clientHeight * 0.9
  else toolbarHidden.value = !toolbarHidden.value
}

const onReaderPointerCancel = () => { pointerStart = null }

// 目录 / 设置是页面自带的 .rd-dialog，不走 GDialog，需各自持有返回守卫；
// 书签 / 全书搜索 / 换源 / 信息用 GDialog，其内部已接 useBackGuard，不重复注册。
const tocVisible = computed({
  get: () => drawer.value === 'toc',
  set: value => { if (!value && drawer.value === 'toc') drawer.value = null }
})
const settingsVisible = computed({
  get: () => drawer.value === 'set',
  set: value => { if (!value && drawer.value === 'set') drawer.value = null }
})
useBackGuard(tocVisible, { id: 'novel-reader-toc' })
useBackGuard(settingsVisible, { id: 'novel-reader-settings' })

function notify(text) {
  toastMessage.value = text
  if (toastTimer) window.clearTimeout(toastTimer)
  toastTimer = window.setTimeout(() => { toastMessage.value = '' }, 1700)
}

const openDrawer = (key) => {
  moreOpen.value = false
  // 切换面板先关旧层，返回守卫保持 LIFO；programmaticBack 的 popstate 由 pendingBacks 消费。
  if (drawer.value && drawer.value !== key) drawer.value = null
  drawer.value = key
  if (key === 'set') loadEngineProfiles().catch(() => toast.error('浏览器会话列表加载失败'))
}
const closeDrawer = () => { drawer.value = null }

const toggleMore = () => { moreOpen.value = !moreOpen.value }
const closeMore = () => { moreOpen.value = false }

// 点击浮层 / 抽屉以外的区域关闭它们（按钮自身用 @click.stop 阻止冒泡）
const handlePanelClick = (event) => {
  if (moreOpen.value && !moreRef.value?.contains(event.target)) closeMore()
}

function readBookmarks() {
  try {
    return JSON.parse(localStorage.getItem(`novel-reader-bookmarks-${articleId.value}`) || '[]')
  } catch {
    return []
  }
}

const bookmarks = ref(readBookmarks())
const currentBookmarked = computed(() => bookmarks.value.some(item => item.chapterId === currentChapterId.value))

const persistBookmarks = () => {
  try {
    localStorage.setItem(`novel-reader-bookmarks-${articleId.value}`, JSON.stringify(bookmarks.value))
  } catch {
    // 隐私模式下忽略
  }
}

const toggleBookmark = () => {
  const id = currentChapterId.value
  if (!id) return
  const found = bookmarks.value.findIndex(item => item.chapterId === id)
  if (found >= 0) {
    bookmarks.value.splice(found, 1)
    notify('已移除本章书签')
  } else {
    bookmarks.value.unshift({
      chapterId: id,
      title: currentChapter.value?.title || `第 ${currentChapterIndex.value + 1} 章`,
      paragraphIndex: currentParagraphIndex.value,
      createdAt: Date.now()
    })
    notify('已为本章添加书签')
  }
  persistBookmarks()
}

const removeBookmark = index => {
  bookmarks.value.splice(index, 1)
  persistBookmarks()
}

const jumpToBookmark = async item => {
  bookmarkVisible.value = false
  const chapter = chapters.value.find(row => row.id === item.chapterId)
  if (chapter) await jumpToChapter(chapter)
  await nextTick()
  const el = document.getElementById(paragraphAnchorId(item.chapterId, item.paragraphIndex || 0))
  el?.scrollIntoView({ behavior: 'smooth', block: 'center' })
}

const runFullSearch = () => {
  const key = fullSearchKeyword.value.trim().toLowerCase()
  fullSearchResults.value = []
  if (!key) return
  for (const chapter of loadedChapters.value) {
    chapter.paragraphs.forEach((paragraph, index) => {
      if (paragraph.toLowerCase().includes(key)) {
        fullSearchResults.value.push({
          chapterId: chapter.id,
          title: chapter.title || '未命名章节',
          paragraphIndex: index,
          excerpt: paragraph.slice(0, 80)
        })
      }
    })
    if (fullSearchResults.value.length >= 100) break
  }
}

const jumpToSearchResult = async item => {
  fullSearchVisible.value = false
  if (item.chapterId !== currentChapterId.value) {
    const chapter = chapters.value.find(row => row.id === item.chapterId)
    if (chapter) await jumpToChapter(chapter)
  }
  await nextTick()
  const el = document.getElementById(paragraphAnchorId(item.chapterId, item.paragraphIndex))
  el?.scrollIntoView({ behavior: 'smooth', block: 'center' })
}

const toggleTts = () => {
  if (!('speechSynthesis' in window)) {
    toast.error('当前浏览器不支持朗读')
    return
  }
  if (ttsPlaying.value) {
    window.speechSynthesis.cancel()
    ttsPlaying.value = false
    notify('已停止朗读')
    return
  }
  const body = loadedChapters.value
    .filter(chapter => chapter.id === currentChapterId.value)
    .flatMap(chapter => chapter.paragraphs)
    .join('\n')
    .slice(0, 5000)
  if (!body.trim()) {
    toast.error('本章暂无可朗读正文')
    return
  }
  const utterance = new SpeechSynthesisUtterance(body)
  utterance.lang = 'zh-CN'
  utterance.rate = 1
  utterance.onend = () => { ttsPlaying.value = false }
  window.speechSynthesis.cancel()
  window.speechSynthesis.speak(utterance)
  ttsPlaying.value = true
  notify('开始朗读本章')
}

const onSourceSwitched = () => window.location.reload()

const onErrorSwitchSource = () => {
  chapterError.value = null
  sourceSwitchVisible.value = true
}

const onRailAction = key => {
  if (key === 'shelf') router.push({ name: 'NovelLibrary' })
  else if (key === 'sources') sourceSwitchVisible.value = true
  else if (key === 'search') fullSearchVisible.value = true
  else if (key === 'info') infoVisible.value = true
  else if (key === 'refresh') reloadLoadedChapters()
  else if (key === 'top' && readerScrollRef.value) { readerScrollRef.value.scrollTop = 0; scheduleSaveProgress(0) }
  else if (key === 'bottom' && readerScrollRef.value) readerScrollRef.value.scrollTop = readerScrollRef.value.scrollHeight
}

// 「更多」浮层里的动作：开关项（夜间 / 听书）不关闭浮层，其余执行后关闭
const runPopAction = (key) => {
  if (key === 'night') { toggleReaderNight(); return }
  if (key === 'tts') { toggleTts(); return }
  if (key === 'fav') toggleFavorite()
  else if (key === 'follow') toggleFollow()
  else if (key === 'search') fullSearchVisible.value = true
  else if (key === 'info') infoVisible.value = true
  else if (key === 'switch') sourceSwitchVisible.value = true
  else if (key === 'refresh') reloadLoadedChapters()
  else if (key === 'top' && readerScrollRef.value) { readerScrollRef.value.scrollTop = 0; scheduleSaveProgress(0) }
  else if (key === 'bottom' && readerScrollRef.value) readerScrollRef.value.scrollTop = readerScrollRef.value.scrollHeight
  closeMore()
}

/* ---------------- 排版：字号上限由列宽反推，保留用户选择 ---------------- */
const viewportWidth = ref(typeof window === 'undefined' ? 1280 : window.innerWidth)
// 列宽 = 800 − 64×2（桌面）/ 视口 − 40（手机），与 CSS 的 .rd-col 内边距同步
const columnWidth = computed(() => {
  const desktop = viewportWidth.value >= 1024
  return desktop ? 672 : Math.max(200, viewportWidth.value - 40)
})
const maxFontSize = computed(() => Math.min(26, Math.floor(columnWidth.value / 15 / 2) * 2))
const isMobileViewport = computed(() => viewportWidth.value < 1024)
const effectiveFontSize = computed(() => Math.min(readerSettings.fontSize, maxFontSize.value))
const charsPerLine = computed(() => Math.max(1, Math.floor(columnWidth.value / effectiveFontSize.value)))
// 正文排版：字号 / 行高 / 段距全部走 CSS 变量，段落只继承 .rd-content，避免被 Tailwind 预置覆盖
const readerContentStyle = computed(() => ({
  fontSize: `${effectiveFontSize.value}px`,
  lineHeight: readerSettings.lineHeight,
  '--paragraph-spacing': `${readerSettings.paragraphSpacing}px`
}))
// 拖动滑块会把字号写到用户选择上；缩窄窗口只降低生效值，不丢用户意图
const onFontSizeInput = (event) => {
  readerSettings.fontSize = Number(event.target.value)
}
const onParagraphSpacingInput = (event) => {
  readerSettings.paragraphSpacing = Math.round(Number(event.target.value) * 10 * 100) / 100
}
const fillOf = (key, value) => {
  const range = { fs: [15, maxFontSize.value], lh: [1.6, 2.4], ps: [0, 1.2] }[key]
  const [min, max] = range
  const ratio = max > min ? Math.min(1, Math.max(0, (value - min) / (max - min))) : 0
  // thumb 半径以内留半颗 thumb，视觉才对得上
  const thumb = 16
  return `calc(${thumb / 2}px + (100% - ${thumb}px) * ${ratio.toFixed(4)})`
}

const themeOptions = [
  { value: 'light', label: '白色' },
  { value: 'eye', label: '护眼' },
  { value: 'night', label: '夜间' }
]
const setReaderTheme = (theme) => {
  if (!themeOptions.some(option => option.value === theme)) return
  readerSettings.theme = theme
}
const cycleReaderTheme = () => {
  const order = themeOptions.map(option => option.value)
  const next = order[(order.indexOf(readerSettings.theme) + 1) % order.length]
  setReaderTheme(next)
}

onMounted(async () => {
  syncViewport()
  window.addEventListener('resize', syncViewport)
  document.addEventListener('keydown', handleKeydown)
  await initReader()
  ensureFollowLoaded()
  window.addEventListener('pagehide', flushProgress)
  document.addEventListener('visibilitychange', handleVisibilityChange)
})

onBeforeUnmount(() => {
  stopChapterStateSync()
  flushProgress()
  window.removeEventListener('resize', syncViewport)
  window.removeEventListener('pagehide', flushProgress)
  document.removeEventListener('keydown', handleKeydown)
  document.removeEventListener('visibilitychange', handleVisibilityChange)
  if (observer) observer.disconnect()
  if (saveTimer) window.clearTimeout(saveTimer)
  if (scrollTimer) window.clearTimeout(scrollTimer)
  if (toastTimer) window.clearTimeout(toastTimer)
  if (themeAnimTimer) window.clearTimeout(themeAnimTimer)
})

// 主题切换：只挂 200ms 的临时过渡类，避免过渡常驻整页
let themeAnimTimer = null
watch(() => readerSettings.theme, () => {
  const page = pageRef.value
  if (!page) return
  page.classList.add('rd-theme-anim')
  if (themeAnimTimer) window.clearTimeout(themeAnimTimer)
  themeAnimTimer = window.setTimeout(() => page.classList.remove('rd-theme-anim'), 200)
  nextTick(syncChapterPercent)
})

watch(readerSettings, value => {
  localStorage.setItem('novel-reader-settings', JSON.stringify(value))
}, { deep: true })

// 设置里改动字号 / 行高 / 段距后，下一帧把阅读位置往上拉回当前段落
watch(() => [readerSettings.fontSize, readerSettings.lineHeight, readerSettings.paragraphSpacing], () => {
  nextTick(updateReadingPosition)
})

const syncViewport = () => { viewportWidth.value = window.innerWidth }

// 在线阅读(LAZY)书目：打开阅读器时实时刷新目录，UAA 上新增的章节立即补进来
const isUaaNovel = computed(() => String(novel.value?.siteCode || '').toLowerCase() === 'uaa')
// reader 引擎失败码 → 错误条文案与动作；不展示 Profile 名称、CDP URL、代理地址等敏感信息
const CHAPTER_ERROR_HINTS = {
  BLOCKED: { message: '该书源需要登录 / 当前会话缺少站点 Cookie，请先到 站点设置 → 浏览器会话 完成登录', action: 'settings' },
  AUTH: { message: '该书源需要登录 / 当前会话缺少站点 Cookie，请先到 站点设置 → 浏览器会话 完成登录', action: 'settings' },
  PROFILE_UNAVAILABLE: { message: '当前无在线会话，请到会话管理启动一个', action: 'settings' },
  PROFILE_BUSY: { message: '会话正被占用，稍后重试', action: 'retry' },
  ENGINE_TIMEOUT: { message: '获取超时', action: 'retry' },
  UAA_CHAPTER_FETCHING: { message: '正在获取该章节，请稍后重试', action: 'retry' },
  UNSUPPORTED: { message: '该书源类型不受支持', action: 'back' },
  NETWORK: { message: '网络异常，请稍后重试', action: 'retry' },
  PARSE: { message: '解析失败，请稍后重试', action: 'retry' }
}
// 书源书（siteCode=rule）章节走浏览器渲染耗时较长；页面拿不到 siteCode 时统一启用长超时
const isRuleNovel = computed(() => String(novel.value?.siteCode || '').toLowerCase() === 'rule')
const browserRendered = computed(() => loadedChapters.value.some(chapter => chapter.fallback === 'browser'))
const chapterFetchingBrowser = computed(() =>
  !browserFetchDismissed.value
  && (loading.initial || loading.chapter || loading.nextChapter)
  && (isRuleNovel.value || browserRendered.value))
// A17/G38：全部 Profile，running 优先、再按 name 升序；不做名称前缀判断、不自动启停
const loadEngineProfiles = async () => {
  const [configRes, profilesRes] = await Promise.all([
    readerEngineApi.getConfig(),
    crawlerApi.listBrowserProfiles()
  ])
  const profiles = Array.isArray(profilesRes?.data)
    ? profilesRes.data
    : Array.isArray(profilesRes?.data?.items) ? profilesRes.data.items : []
  const options = [...profiles]
    .sort((a, b) => {
      const running = (b.status === 'running' ? 1 : 0) - (a.status === 'running' ? 1 : 0)
      return running !== 0 ? running : String(a.name || a.id || '').localeCompare(String(b.name || b.id || ''))
    })
    .map(profile => ({
      label: `${profile.name || profile.id}${profile.status === 'running' ? '（在线）' : ''}`,
      value: profile.id ?? profile.name
    }))
  engineProfileOptions.value = options
  const saved = configRes?.data?.browserProfileId ?? null
  engineProfileId.value = options.some(option => option.value === saved) ? saved : (options[0]?.value ?? null)
}

const saveEngineProfile = async () => {
  const res = await readerEngineApi.saveConfig({ browserProfileId: engineProfileId.value || null })
  if (res.success) notify('浏览器会话已保存，60s 内生效')
  else toast.error(res.message || '保存失败')
}

const onEngineProfileChange = (event) => {
  // 原生 select 的 value 永远是字符串：与已加载的 options 比对取回原始值（id 可能是数字）
  const raw = event.target.value
  const matched = engineProfileOptions.value.find(option => String(option.value) === raw)
  engineProfileId.value = matched ? matched.value : (raw === '' ? null : raw)
  saveEngineProfile()
}

// §4.3：取消只退出等待态，后台章节请求继续完成，避免取消后重复发起抓取
const cancelBrowserFetch = () => {
  browserFetchDismissed.value = true
  notify('已退出等待，章节仍在后台获取')
}

const goToSiteSettings = () => {
  flushProgress()
  router.push({ name: 'NovelCrawler', query: { tab: 'settings' } })
}
/**
 * 就地更新某章的缓存状态：不重新拉目录，也不复制数组，
 * 直接改 chapters 里那条对象，表格/角标会跟着响应。
 */
const markChapterState = (chapterId, contentState, wordCount) => {
  const target = chapters.value.find(chapter => chapter.id === chapterId)
  if (!target) return
  const nextState = contentState || (target.contentState === 'PENDING' ? 'READY' : target.contentState)
  if (nextState && target.contentState !== nextState) target.contentState = nextState
  if (wordCount != null) target.wordCount = wordCount
}

// 目录打开期间与服务端对账：别的端/后台预取补的正文也能在几秒内反映到角标上。
const cacheJob = ref(null)
const cacheBusy = ref(false)
const canCacheBook = computed(() => isRuleNovel.value && novel.value?.contentType?.toLowerCase() !== 'comic')
const cacheActive = computed(() => ['PENDING', 'RUNNING', 'PAUSED'].includes(cacheJob.value?.state))
const cacheMessage = computed(() => {
  if (cacheActive.value) return cacheJob.value.message
  if (cachedChapterCount.value === chapters.value.length) return '整本已缓存'
  return cacheJob.value?.state === 'SUCCESS' ? '仍有未缓存章节，可重试' : cacheJob.value?.message
})
let cacheRevision = 0
watch(articleId, () => { cacheRevision++; cacheJob.value = null })
const toggleBookCache = async () => {
  if (cacheBusy.value) return
  cacheBusy.value = true
  const id = articleId.value
  try {
    let status
    if (cacheActive.value) {
      const res = await novelsApi.stopBookCache(id)
      if (!res.success) throw new Error(res.message || '停止缓存失败')
      status = res.data
    } else {
      status = await startBookCache({
        title: novel.value?.title, articleId: id
      })
    }
    if (id === articleId.value && status) {
      cacheRevision++
      cacheJob.value = status
      await syncChapterStates()
    }
  } catch (error) {
    toast.error(error.message || '缓存操作失败')
  } finally {
    cacheBusy.value = false
  }
}

let chapterStateTimer = null
const syncChapterStates = async () => {
  const revision = cacheRevision
  if (!chapters.value.length) return
  try {
    // 顺带对账阅读进度：别的端/本端刚保存的进度会在这里推高「已读章节号」，
    // 目录角标不用刷新页面就能从「未查看」变成已读。
    const progressRes = await novelReaderApi.getProgress(articleId.value).catch(() => ({ success: false }))
    if (progressRes?.success && progressRes.data?.chapterNo) {
      readChapterNo.value = Math.max(readChapterNo.value, Number(progressRes.data.chapterNo) || 0)
    }
    const res = await novelsApi.chapterStates(articleId.value)
    if (!res.success || revision !== cacheRevision) return
    cacheJob.value = res.data?.bookCache || null
    const items = res.data?.items || []
    const stateMap = new Map(items.map(item => [item.id, item]))
    for (const chapter of chapters.value) {
      const item = stateMap.get(chapter.id)
      if (!item) continue
      if (item.contentState && chapter.contentState !== item.contentState) chapter.contentState = item.contentState
      if (item.wordCount != null) chapter.wordCount = item.wordCount
    }
  } catch {
    // 轮询失败静默：不影响阅读
  }
}
const stopChapterStateSync = () => {
  if (chapterStateTimer) {
    window.clearInterval(chapterStateTimer)
    chapterStateTimer = null
  }
}
const startChapterStateSync = () => {
  stopChapterStateSync()
  syncChapterStates()
  chapterStateTimer = window.setInterval(syncChapterStates, 5000)
}
watch(drawer, value => {
  if (value === 'toc') startChapterStateSync()
  else stopChapterStateSync()
})

// 路由复用同一个组件（/reader/A → /reader/B，如「相关推荐」直达）时必须重载，
// 否则页面还停在上一本书。先把上一本进度落库（用 stableArticleId），再清状态重读。
watch(() => route.params.id, async (next, prev) => {
  if (!next || String(next) === String(prev)) return
  await flushProgress()
  resetReaderState()
  await initReader()
})

/** 同一组件切到另一本书时，把上一本的会话状态清干净（否则会串章、串进度）。 */
const resetReaderState = () => {
  stopChapterStateSync()
  if (saveTimer) {
    window.clearTimeout(saveTimer)
    saveTimer = null
  }
  if (scrollTimer) {
    window.clearTimeout(scrollTimer)
    scrollTimer = null
  }
  if (observer) {
    observer.disconnect()
    observer = null
  }
  chapters.value = []
  loadedChapters.value = []
  currentChapterId.value = null
  currentParagraphIndex.value = 0
  currentParagraphOffset.value = 0
  chapterSearch.value = ''
  chapterError.value = null
  restoredProgress = null
  readChapterNo.value = 0
  drawer.value = null
}

const initReader = async () => {
  loading.initial = true
  stableArticleId.value = articleId.value
  try {
    const detailRes = await novelsApi.detail(articleId.value)
    if (!detailRes.success) throw new Error(detailRes.message || '获取小说详情失败')
    novel.value = detailRes.data
    // 目录刷新依赖 UAA 登录，网络抖动时会拖慢整页；放到后台跑，读完再自己刷新目录
    if (isUaaNovel.value) {
      refreshOnlineCatalog({ silent: true }).then(data => {
        if (data && (data.createdChapters ?? 0) > 0) novelsApi.chapters(articleId.value)
          .then(res => { if (res.success) chapters.value = res.data || [] })
      })
    }
    const [chaptersRes, progressRes] = await Promise.all([
      novelsApi.chapters(articleId.value),
      novelReaderApi.getProgress(articleId.value).catch(() => ({ success: false }))
    ])
    if (!chaptersRes.success) throw new Error(chaptersRes.message || '获取章节目录失败')
    chapters.value = chaptersRes.data || []
    restoredProgress = progressRes.success ? progressRes.data : null
    readChapterNo.value = Number(restoredProgress?.chapterNo) || 0
    const targetChapter = resolveInitialChapter()
    if (targetChapter) {
      await loadChapter(targetChapter, { replace: true })
      currentChapterId.value = targetChapter.id
      markChapterRead(targetChapter)
      await nextTick()
      setupObserver()
      // 第一次读这本书（或换了章）时没有段落进度：定位到「章首」而不是第 0 段，
      // 否则 scrollIntoView(段落, block:start) 会把章节标题顶出视口，一进来就只剩正文第一行。
      const hasParagraphProgress = restoredProgress
        && Number(restoredProgress.chapterId) === Number(targetChapter.id)
        && restoredProgress.paragraphIndex != null
      restoreScrollPosition(
        targetChapter.id,
        hasParagraphProgress ? Number(restoredProgress.paragraphIndex) : -1,
        hasParagraphProgress ? Number(restoredProgress.paragraphOffset || 0) : 0
      )
      preloadAdjacentChapters()
    }
  } catch (error) {
    toast.error(error.message || '阅读页加载失败')
  } finally {
    loading.initial = false
  }
}

// 拉一次 UAA 最新目录（后端只把新增章节补成 PENDING 壳，不动已读正文）
const refreshOnlineCatalog = async ({ silent = false, force = false } = {}) => {
  if (directoryRefreshing.value) return null
  directoryRefreshing.value = true
  try {
    const payload = readerAccountId.value ? { accountId: readerAccountId.value } : {}
    const res = await uaaReadApi.refreshCatalog(articleId.value, payload, force)
    if (!res.success) throw new Error(res.message || '刷新目录失败')
    const created = res.data?.createdChapters ?? 0
    if (created > 0 && !silent) toast.success(`目录已刷新，新增 ${created} 章`)
    return res.data
  } catch (error) {
    if (!silent) toast.error(error.message || '刷新目录失败')
    return null
  } finally {
    directoryRefreshing.value = false
  }
}

const refreshDirectory = async () => {
  const data = await refreshOnlineCatalog({ force: true })
  if (!data) return
  const res = await novelsApi.chapters(articleId.value)
  if (res.success) chapters.value = res.data || []
  if ((data.createdChapters ?? 0) === 0) toast.success('目录已是最新')
}

const resolveInitialChapter = () => {
  if (!chapters.value.length) return null
  const queryChapterId = Number(route.query.chapterId)
  if (queryChapterId) {
    return chapters.value.find(chapter => chapter.id === queryChapterId) || chapters.value[0]
  }
  if (restoredProgress?.chapterId) {
    return chapters.value.find(chapter => chapter.id === restoredProgress.chapterId)
      || chapters.value.find(chapter => chapter.chapterNo === restoredProgress.chapterNo)
      || chapters.value[0]
  }
  return chapters.value[0]
}

const previewOpen = ref(false)
const previewUrl = ref('')

const mapIllustrations = (chapter, paragraphs, images) =>
  mapChapterIllustrations(chapter, paragraphs, images, novel.value?.siteCode, imageProxyUrl)

const missingIds = ref([])
const checkingImages = ref(false)
const batchRunning = ref(false)
let scanVersion = 0
const resetIllustrations = () => {
  scanVersion++
  missingIds.value = []
}
watch(articleId, resetIllustrations)
watch(infoVisible, visible => { if (!visible) resetIllustrations() })
onBeforeUnmount(resetIllustrations)

const checkIllustrations = async () => {
  checkingImages.value = true
  const version = scanVersion
  try {
    const res = await novelsApi.missingIllustrations(articleId.value)
    if (version !== scanVersion) return
    if (!res.success) throw new Error(res.message || '检查失败')
    missingIds.value = res.data || []
    if (!missingIds.value.length) toast.success('未发现缺失插图的章节')
  } catch (error) {
    toast.error(error.message || '检查失败')
  } finally {
    checkingImages.value = false
  }
}

const fillBookIllustrations = async () => {
  const version = scanVersion
  batchRunning.value = true
  try {
    while (missingIds.value.length && version === scanVersion) {
      const id = missingIds.value[0]
      const chapter = loadedChapters.value.find(item => item.id === id) || { id }
      if (!await restoreIllustrations(chapter) || version !== scanVersion) return
      missingIds.value.shift()
    }
    if (version === scanVersion) toast.success('全书插图已补齐')
  } finally {
    batchRunning.value = false
  }
}

const restoreIllustrations = async (chapter) => {
  if (chapter.restoring) return
  chapter.restoring = true
  try {
    const params = { applyContentRules: readerSettings.applyContentRules }
    if (readerAccountId.value) params.accountId = readerAccountId.value
    const res = await novelsApi.restoreIllustrations(articleId.value, chapter.id, params)
    if (!res.success) throw new Error(res.message || '补图失败')
    if (!chapter.paragraphs) return true
    const content = res.data || {}
    const paragraphs = splitParagraphs(content.contentText || content.contentMarkdown || '')
    const mapped = mapIllustrations({ ...chapter, ...content }, paragraphs, content.images)
    if (!Object.keys(mapped.illustrations).length) throw new Error('插图位置不匹配，请检查正文规则')
    Object.assign(chapter, content, mapped, { paragraphs, richHtml: '', imageUrls: [] })
    return true
  } catch (error) {
    toast.error(error.message || '补图失败')
  } finally {
    chapter.restoring = false
  }
}

const loadChapter = async (chapter, options = {}) => {
  if (!chapter || loadedChapters.value.some(item => item.id === chapter.id)) return
  const params = { applyContentRules: readerSettings.applyContentRules }
  if (readerAccountId.value) params.accountId = readerAccountId.value
  const res = await novelsApi.chapter(articleId.value, chapter.id, params, 120000)
  if (!res.success) {
    // 失败码来自 reader 引擎 / UAA 按需入库；按错误码给出可操作提示，其它沿用后端文案
    const errorCode = res.errorCode || null
    const hint = CHAPTER_ERROR_HINTS[errorCode]
    chapterError.value = {
      chapterId: chapter.id,
      message: hint?.message || res.message || '获取章节正文失败',
      errorCode,
      action: hint?.action || 'retry'
    }
    throw new Error(chapterError.value.message)
  }
  chapterError.value = null
  browserFetchDismissed.value = false
  const content = res.data || {}
  // 图片章节：优先用后端按 object key 解析的地址（HTML 已迁移清空时仍能出图）
  const paragraphs = splitParagraphs(content.contentText || content.contentMarkdown || '')
  const mapped = mapIllustrations({ ...chapter, ...content }, paragraphs, content.images)
  const objectImages = (content.images || [])
    .filter(item => item && item.url)
    .map(item => item.url)
  // 本次请求可能刚刚按需补齐了正文：立刻把目录里那一条的状态改掉，
  // 否则「未缓存」角标要整页刷新才消失。
  markChapterState(chapter.id, content.contentState, content.wordCount)
  if (content.fallback === 'browser') browserFallbackNotice.value = true
  const hydrated = {
    ...chapter,
    ...content,
    fallback: content.fallback || null,
    // G30/G31：音频章节用 audioUrl 播放，图片章节从 content_html 提取图片页
    audioUrl: content.audioUrl || null,
    ...mapped,
    imageUrls: mapped.inline || (isUaaNovel.value && paragraphs.length && objectImages.length)
      ? [] : objectImages.length ? objectImages : extractImageUrls(content.contentHtml || ''),
    // 正文内嵌图片按原位置渲染；外链图片走后端代理，不直连源站
    richHtml: mapped.inline ? '' : buildRichChapterHtml(content.contentHtml || '', {
      chapterId: chapter.id,
      resolveUrl: url => imageProxyUrl(url, undefined, chapter.sourceUrl, novel.value?.siteCode)
    }),
    paragraphs
  }
  if (options.replace) {
    loadedChapters.value = [hydrated]
  } else if (options.prepend) {
    loadedChapters.value = [hydrated, ...loadedChapters.value]
  } else {
    loadedChapters.value = [...loadedChapters.value, hydrated]
  }
}

const retryChapter = async (chapterId) => {
  const targetId = chapterId ?? chapterError.value?.chapterId ?? currentChapterId.value
  const chapter = chapters.value.find(item => item.id === targetId)
  if (!chapter || loading.chapter) return
  const keepParagraph = currentParagraphIndex.value
  loadedChapters.value = loadedChapters.value.filter(item => item.id !== targetId)
  chapterError.value = null
  loading.chapter = true
  try {
    await loadChapter(chapter, { replace: loadedChapters.value.length === 0 })
    await nextTick()
    setupObserver()
    restoreScrollPosition(chapter.id, keepParagraph, currentParagraphOffset.value)
    notify('已重新取回本章')
  } catch {
    // 失败信息已经在 loadChapter 里写进 chapterError，由错误条展示
  } finally {
    loading.chapter = false
  }
}

const reloadLoadedChapters = async () => {
  if (!currentChapter.value) return
  const keepParagraph = currentParagraphIndex.value
  loadedChapters.value = []
  chapterError.value = null
  try {
    await loadChapter(currentChapter.value, { replace: true })
    await nextTick()
    setupObserver()
    restoreScrollPosition(currentChapter.value.id, keepParagraph, currentParagraphOffset.value)
    notify('已重新取回本章')
  } catch {
    // 错误条展示失败原因
  }
}

const toggleFavorite = async () => {
  if (!novel.value || loading.favorite) return
  loading.favorite = true
  try {
    const res = novel.value.favorite
      ? await novelsApi.unfavorite(articleId.value)
      : await novelsApi.favorite(articleId.value)
    if (res.success) {
      novel.value = {
        ...novel.value,
        favorite: Boolean(res.data?.favorite),
        favoritedAt: res.data?.favoritedAt || null
      }
      notify(novel.value.favorite ? '已加入书架' : '已取消收藏')
    } else {
      toast.error(res.message || '更新收藏失败')
    }
  } finally {
    loading.favorite = false
  }
}

// 追更：与「小说采集 → 追更管理」「小说详情」共用同一份订阅缓存
const {
  isFollowed: isNovelFollowed,
  isPending: isFollowPending,
  toggle: toggleFollowState,
  ensureLoaded: ensureFollowLoaded
} = useFollow()
const followed = computed(() => isNovelFollowed(articleId.value))
const followLoading = computed(() => isFollowPending(articleId.value))

const toggleFollow = async () => {
  if (!articleId.value || followLoading.value) return
  await toggleFollowState(articleId.value)
}

const loadNextChapter = async () => {
  if (!hasNextChapter.value || loading.nextChapter) return
  const last = loadedChapters.value[loadedChapters.value.length - 1]
  const index = chapters.value.findIndex(chapter => chapter.id === last.id)
  const next = chapters.value[index + 1]
  if (!next) return
  loading.nextChapter = true
  try {
    await loadChapter(next)
    await nextTick()
    setupObserver()
  } catch (error) {
    toast.error(error.message || '加载下一章失败')
  } finally {
    loading.nextChapter = false
  }
}

const preloadAdjacentChapters = () => {
  if (nextChapter.value) {
    loadChapter(nextChapter.value).then(() => nextTick(setupObserver)).catch(() => {})
  }
}

const jumpToChapter = async (chapter) => {
  if (!chapter) return
  if (!loadedChapters.value.some(item => item.id === chapter.id)) {
    try {
      await loadChapter(chapter, { replace: true })
      await nextTick()
      setupObserver()
    } catch {
      // 失败原因由错误条展示，停留在当前章
      return
    }
  }
  currentChapterId.value = chapter.id
  currentParagraphIndex.value = 0
  currentParagraphOffset.value = 0
  markChapterRead(chapter)
  updateRouteChapter(chapter.id)
  await nextTick()
  // 翻章瞬时归位到章首（不做平滑滚动）
  document.getElementById(chapterAnchorId(chapter.id))?.scrollIntoView({ block: 'start' })
  updateReadingPosition()
  scheduleSaveProgress(0)
  preloadAdjacentChapters()
}

const selectChapter = async (chapter) => {
  closeDrawer()
  await jumpToChapter(chapter)
}

const handleReaderScroll = () => {
  // 滚动时选区位置已失效，收起快捷动作
  if (selectionAction.value) selectionAction.value = null
  syncChapterPercent()
  if (scrollTimer) window.clearTimeout(scrollTimer)
  scrollTimer = window.setTimeout(() => {
    updateReadingPosition()
    maybeLoadNextFromScroll()
    scheduleSaveProgress()
  }, 120)
}

const maybeLoadNextFromScroll = () => {
  const el = readerScrollRef.value
  if (!el || loading.nextChapter) return
  if (el.scrollTop + el.clientHeight >= el.scrollHeight - 720) {
    loadNextChapter()
  }
}

const setupObserver = () => {
  if (observer) observer.disconnect()
  const root = readerScrollRef.value
  if (!root) return
  observer = new IntersectionObserver(entries => {
    const visible = entries
      .filter(entry => entry.isIntersecting)
      .sort((a, b) => b.intersectionRatio - a.intersectionRatio)[0]
    if (!visible) return
    const chapterId = Number(visible.target.dataset.chapterId)
    const paragraphIndex = Number(visible.target.dataset.paragraphIndex || 0)
    if (chapterId && chapterId !== currentChapterId.value) {
      currentChapterId.value = chapterId
      const reached = chapters.value.find(item => item.id === chapterId)
      if (reached) markChapterRead(reached)
      updateRouteChapter(chapterId)
      scheduleSaveProgress(0)
    }
    currentParagraphIndex.value = Number.isFinite(paragraphIndex) ? paragraphIndex : 0
  }, { root, threshold: [0.25, 0.5, 0.75] })
  root.querySelectorAll('.rd-paragraph').forEach(node => observer.observe(node))
}

// 恢复阅读位置：先定位到段落，再补上段内偏移，做到「章节内部的那一行」而不是只回到段首。
// paragraphIndex < 0 或 (0,0) 都表示「还没往后读」：落到章节锚点，让章节标题一起显示。
const restoreScrollPosition = (chapterId, paragraphIndex, paragraphOffset = 0) => {
  const atChapterHead = paragraphIndex < 0 || (paragraphIndex === 0 && paragraphOffset <= 0)
  const apply = () => {
    const target = atChapterHead
      ? document.getElementById(chapterAnchorId(chapterId))
      : (document.getElementById(paragraphAnchorId(chapterId, paragraphIndex))
        || document.getElementById(chapterAnchorId(chapterId)))
    if (!target) return false
    target.scrollIntoView({ block: 'start' })
    const root = readerScrollRef.value
    if (root && !atChapterHead && paragraphOffset > 0) {
      root.scrollTop += paragraphOffset
    }
    return true
  }
  if (apply()) return
  // 正文/字体还在渲染时元素可能还没挂上，重试几次
  let attempts = 0
  const timer = window.setInterval(() => {
    attempts += 1
    if (apply() || attempts > 8) window.clearInterval(timer)
  }, 120)
}

// 滚动时记录「当前段落 + 段内像素偏移」，用于下次精确回到同一行。
const updateReadingPosition = () => {
  const root = readerScrollRef.value
  if (!root) return
  const paragraphs = root.querySelectorAll('.rd-paragraph[data-paragraph-index]')
  if (!paragraphs.length) return
  const rootTop = root.getBoundingClientRect().top
  let current = null
  paragraphs.forEach((element) => {
    if (element.getBoundingClientRect().top - rootTop <= 8) current = element
  })
  if (!current) return
  currentParagraphIndex.value = Number(current.dataset.paragraphIndex) || 0
  currentParagraphOffset.value = Math.max(0, Math.round(rootTop - current.getBoundingClientRect().top))
}

// 顶栏「本章 %」：当前章正文在滚动区里的阅读进度
const chapterPercent = ref(0)
const syncChapterPercent = () => {
  const el = readerScrollRef.value
  if (!el) return
  const chapterEl = currentChapterId.value ? document.getElementById(chapterAnchorId(currentChapterId.value)) : null
  if (!chapterEl) {
    const max = el.scrollHeight - el.clientHeight
    chapterPercent.value = max > 0 ? Math.round(Math.min(1, Math.max(0, el.scrollTop / max)) * 100) : 0
    return
  }
  const rootRect = el.getBoundingClientRect()
  const rect = chapterEl.getBoundingClientRect()
  const total = Math.max(1, rect.height)
  const read = Math.min(total, Math.max(0, rootRect.top - rect.top))
  chapterPercent.value = Math.round((read / total) * 100)
}
watch(readerScrollRef, () => nextTick(syncChapterPercent))
watch(currentChapterId, () => nextTick(syncChapterPercent))
watch(loadedChapters, () => nextTick(syncChapterPercent))

// 「定位当前」只滚动目录列表到当前章节，不关闭目录。
const scrollToCurrentChapter = async () => {
  const scrollListToCurrent = () => {
    const list = chapterListRef.value
    if (!list) return false
    const target = list.querySelector(`[data-chapter-id="${currentChapterId.value}"]`)
    if (!target) return false
    const listRect = list.getBoundingClientRect()
    const targetRect = target.getBoundingClientRect()
    list.scrollTop += targetRect.top - listRect.top - list.clientHeight / 2 + targetRect.height / 2
    return true
  }
  if (scrollListToCurrent()) return
  // 搜索词把当前章节过滤掉时，先清空搜索再定位
  if (chapterSearch.value) {
    chapterSearch.value = ''
    await nextTick()
    scrollListToCurrent()
  }
}

const scheduleSaveProgress = (delay = 8000) => {
  if (saveTimer) window.clearTimeout(saveTimer)
  saveTimer = window.setTimeout(saveProgress, delay)
}

const flushProgress = () => {
  if (saveTimer) {
    window.clearTimeout(saveTimer)
    saveTimer = null
  }
  return saveProgress()
}

const saveProgress = async () => {
  if (!currentChapterId.value || loading.saving) return
  const targetArticleId = resolveArticleId()
  if (!targetArticleId) return
  const chapter = chapters.value.find(item => item.id === currentChapterId.value)
  if (!chapter) return
  loading.saving = true
  try {
    await novelReaderApi.saveProgress(targetArticleId, {
      chapterId: chapter.id,
      chapterNo: chapter.chapterNo,
      progressPercent: progressPercent.value,
      paragraphIndex: currentParagraphIndex.value,
      paragraphOffset: currentParagraphOffset.value,
      contentHash: chapter.contentHash,
      clientUpdatedAt: new Date().toISOString()
    })
  } catch {
    cachePendingProgress(chapter)
  } finally {
    loading.saving = false
  }
}

const cachePendingProgress = (chapter) => {
  const targetArticleId = resolveArticleId()
  if (!targetArticleId) return
  localStorage.setItem(`novel-reader-pending:${targetArticleId}`, JSON.stringify({
    chapterId: chapter.id,
    chapterNo: chapter.chapterNo,
    progressPercent: progressPercent.value,
    paragraphIndex: currentParagraphIndex.value,
    paragraphOffset: 0,
    contentHash: chapter.contentHash,
    clientUpdatedAt: new Date().toISOString()
  }))
}

const handleVisibilityChange = () => {
  if (document.visibilityState === 'hidden') {
    flushProgress()
  }
}

const updateRouteChapter = (chapterId) => {
  // 翻章只覆盖当前历史记录，保留进入时携带的 accountId 等 query
  router.replace({
    name: 'NovelReader',
    params: { id: articleId.value },
    query: { ...route.query, chapterId }
  })
}

const splitParagraphs = (text) => {
  return String(text || '')
    .replace(/\r\n/g, '\n')
    .split(/\n{1,}/)
    .map(item => item.trim())
    .filter(Boolean)
}

const chapterAnchorId = (chapterId) => `chapter-${chapterId}`
const paragraphAnchorId = (chapterId, index) => `chapter-${chapterId}-p-${index}`

const chapterWordCount = (chapter) => String((chapter?.paragraphs || []).join('')).replace(/\s/g, '').length
const chapterPornRate = (chapter) => {
  if ((chapter?.sourceSite || novel.value?.siteCode) === 'pixiv') return ''
  const rate = Number(chapter?.pornRate)
  return Number.isFinite(rate) && rate > 0 ? `${rate.toFixed(2).replace(/\.?0+$/, '')}%` : ''
}

const toggleReaderNight = () => {
  readerSettings.theme = readerSettings.theme === 'night' ? 'eye' : 'night'
}

const toggleContentRules = async () => {
  readerSettings.applyContentRules = !readerSettings.applyContentRules
  await reloadLoadedChapters()
}

/* ---------------- 选中文字 → 添加正文规则 ---------------- */
const selectionAction = ref(null) // { x, y, text }
const selectionRuleVisible = ref(false)
const selectionRuleSaving = ref(false)
const selectionRuleForm = reactive({
  name: '',
  pattern: '',
  replacement: '',
  isRegex: false,
  siteCode: ''
})

const toggleSelectionRule = () => {
  readerSettings.selectionRule = !readerSettings.selectionRule
  if (!readerSettings.selectionRule) selectionAction.value = null
}

/** 正文里松手后读一次选区：命中正文段落才浮出按钮。 */
const captureSelection = () => {
  if (!readerSettings.selectionRule) {
    selectionAction.value = null
    return
  }
  window.setTimeout(() => {
    const selection = window.getSelection?.()
    const text = String(selection?.toString?.() || '').trim()
    if (!selection || !text || text.length < 2 || text.length > 300) {
      selectionAction.value = null
      return
    }
    const node = selection.anchorNode
    const element = node?.nodeType === 3 ? node.parentElement : node
    if (!element?.closest?.('.rd-content')) {
      selectionAction.value = null
      return
    }
    let rect = null
    try {
      rect = selection.getRangeAt(0).getBoundingClientRect()
    } catch {
      rect = null
    }
    if (!rect || (!rect.width && !rect.height)) {
      selectionAction.value = null
      return
    }
    const half = 66
    const x = Math.min(Math.max(12, rect.left + rect.width / 2 - half), window.innerWidth - half * 2 - 12)
    const y = Math.max(12, rect.top - 44)
    selectionAction.value = { x, y, text }
  }, 10)
}

const openSelectionRule = () => {
  if (!selectionAction.value) return
  const text = selectionAction.value.text
  selectionRuleForm.name = text.length > 14 ? `${text.slice(0, 14)}…` : text
  selectionRuleForm.pattern = text
  selectionRuleForm.replacement = ''
  // 选中的是普通句子：默认按字面量匹配，避免用户不懂正则时被特殊符号坑
  selectionRuleForm.isRegex = false
  selectionRuleForm.siteCode = novel.value?.siteCode || ''
  selectionAction.value = null
  window.getSelection?.()?.removeAllRanges?.()
  selectionRuleVisible.value = true
}

const submitSelectionRule = async () => {
  const pattern = selectionRuleForm.pattern.trim()
  if (!pattern) {
    toast.error('匹配内容不能为空')
    return
  }
  selectionRuleSaving.value = true
  try {
    const payload = {
      name: selectionRuleForm.name.trim() || pattern.slice(0, 14),
      group: '正文选中生成',
      isEnabled: true,
      isRegex: selectionRuleForm.isRegex,
      pattern,
      replacement: selectionRuleForm.replacement,
      scope: 'content',
      scopeContent: true,
      scopeTitle: false,
      siteCode: selectionRuleForm.siteCode.trim(),
      order: 1000
    }
    const res = await crawlerApi.createRule('replace', payload)
    if (!res.success) {
      toast.error(res.message || '保存规则失败')
      return
    }
    toast.success('正文规则已保存')
    selectionRuleVisible.value = false
    if (readerSettings.applyContentRules) await reloadLoadedChapters()
  } catch (error) {
    toast.error(error.message || '保存规则失败')
  } finally {
    selectionRuleSaving.value = false
  }
}

/* ---------------------------------------------------------------- 键盘 */
function isTypingTarget(el) {
  if (!el) return false
  const tag = el.tagName
  return tag === 'INPUT' || tag === 'SELECT' || tag === 'TEXTAREA' || el.isContentEditable
}

function handleKeydown(event) {
  if (event.key === 'Escape') {
    if (moreOpen.value) { closeMore(); event.preventDefault(); return }
    if (drawer.value === 'toc' && chapterSearch.value) {
      chapterSearch.value = ''
      event.preventDefault()
      return
    }
    if (drawer.value) { closeDrawer(); event.preventDefault() }
    return
  }
  if (isTypingTarget(event.target)) return
  // 弹层打开时禁用全局翻章键
  if (drawerOpen.value || bookmarkVisible.value || fullSearchVisible.value || infoVisible.value || sourceSwitchVisible.value) return

  const scroller = readerScrollRef.value
  const line = effectiveFontSize.value * readerSettings.lineHeight

  switch (event.key) {
    case 'ArrowRight': case 'j': case 'J':
      jumpToChapter(nextChapter.value)
      event.preventDefault()
      break
    case 'ArrowLeft': case 'k': case 'K':
      jumpToChapter(previousChapter.value)
      event.preventDefault()
      break
    case 'ArrowDown':
      if (scroller) scroller.scrollTop += line
      event.preventDefault()
      break
    case 'ArrowUp':
      if (scroller) scroller.scrollTop -= line
      event.preventDefault()
      break
    case 'PageDown':
      if (scroller) scroller.scrollTop += scroller.clientHeight * 0.9
      event.preventDefault()
      break
    case 'PageUp':
      if (scroller) scroller.scrollTop -= scroller.clientHeight * 0.9
      event.preventDefault()
      break
    case 'Home':
      if (scroller) scroller.scrollTop = 0
      event.preventDefault()
      break
    case 'End':
      if (scroller) scroller.scrollTop = scroller.scrollHeight
      event.preventDefault()
      break
    case '/':
      openDrawer('toc')
      event.preventDefault()
      break
    case 'd': case 'D':
      openDrawer('toc')
      break
    case 's': case 'S':
      openDrawer('set')
      break
    case 't': case 'T':
      cycleReaderTheme()
      break
  }
}

const READER_SETTINGS_VERSION = 2

function loadReaderSettings() {
  // 排版基准对齐示例规范：桌面 18px / 行高 1.8 / 段距 0.6em（16px×0.6≈10px）
  // 注意：这里不能用 isMobileViewport（computed 在下方才声明，setup 期调用会撞 TDZ），直接读宽度。
  const narrow = typeof window !== 'undefined' && window.innerWidth < 1024
  const defaults = {
    version: READER_SETTINGS_VERSION,
    fontSize: narrow ? 19 : 18,
    lineHeight: 1.8,
    paragraphSpacing: 10,
    theme: 'eye',
    applyContentRules: false,
    selectionRule: true
  }
  try {
    const stored = JSON.parse(localStorage.getItem('novel-reader-settings') || '{}')
    if (stored.version === READER_SETTINGS_VERSION) return { ...defaults, ...stored }
    // v1 → v2：沿用主题与内容规则偏好，字号/行高/段距回到新的排版基准
    return {
      ...defaults,
      theme: stored.theme || defaults.theme,
      applyContentRules: Boolean(stored.applyContentRules),
      selectionRule: stored.selectionRule !== false
    }
  } catch {
    return defaults
  }
}

// 返回一律按进入层级原路回退：小说库 / 小说采集 / 在线搜索都能回到各自的来源页。
// 只有「直接打开阅读页、刷新后无上一条历史」才兜底到小说库，不再硬编码 NovelCrawler。
const goBack = () => {
  flushProgress()
  const back = String(window.history.state?.back || '')
  if (back && back.startsWith('/')) {
    router.back()
    return
  }
  router.replace({ name: 'NovelLibrary' })
}
</script>

<style scoped>
/* ============================================================
   配色：纸色明度阶（中性）+ 一支笔（--rd-accent）
   accent 只用于：进度 / 当前章标记 / 收藏实心 / 焦点环
   ============================================================ */
.novel-reader-page,
.theme-light {
  --rd-page: #fafafa;
  --rd-surface: #ffffff;
  --rd-fill: #f2f2f2;
  --rd-hover: #f5f5f5;
  --rd-selected: #efefef;
  --rd-divider: #e6e6e6;
  --rd-line-strong: #d4d4d4;
  --rd-text: #171717;
  --rd-muted: #6b6b6b;
  --rd-faint: #9a9a9a;
  --rd-accent: #0068d6;
  --rd-selection: rgba(23, 23, 23, 0.22);
  --rd-danger: #b42318;
  --rd-danger-bg: rgba(180, 35, 24, 0.06);
  --rd-mask: rgba(0, 0, 0, 0.28);
  --rd-ok-bg: rgba(23, 23, 23, 0.05);
  --rd-selector-bg: var(--rd-text);
  --rd-selector-text: var(--rd-surface);
  color-scheme: light;
}

.theme-eye {
  --rd-page: #dfdac9;
  --rd-surface: #f2efe5;
  --rd-fill: #e9e5d8;
  --rd-hover: #ece8db;
  --rd-selected: #e4dfd0;
  --rd-divider: #d7d0bd;
  --rd-line-strong: #c9c0a9;
  --rd-text: #25221b;
  --rd-muted: #655c4b;
  --rd-faint: #9a8f7b;
  --rd-accent: #0068d6;
  --rd-selection: rgba(37, 34, 27, 0.22);
  --rd-danger: #b42318;
  --rd-danger-bg: rgba(180, 35, 24, 0.07);
  --rd-mask: rgba(0, 0, 0, 0.28);
  --rd-ok-bg: rgba(37, 34, 27, 0.06);
  --rd-selector-bg: var(--rd-text);
  --rd-selector-text: var(--rd-surface);
  color-scheme: light;
}

.theme-night {
  --rd-page: #0c0d0f;
  --rd-surface: #15171a;
  --rd-fill: #1d2023;
  --rd-hover: #1e2125;
  --rd-selected: #25292d;
  --rd-divider: #2a2d31;
  --rd-line-strong: #3a3e43;
  --rd-text: #e7e5e0;
  --rd-muted: #9c9e9f;
  --rd-faint: #6c6f72;
  --rd-accent: #77b3f8;
  --rd-selection: rgba(231, 229, 224, 0.22);
  --rd-danger: #f0958c;
  --rd-danger-bg: rgba(240, 149, 140, 0.14);
  --rd-mask: rgba(0, 0, 0, 0.56);
  --rd-ok-bg: rgba(231, 229, 224, 0.08);
  --rd-selector-bg: var(--rd-text);
  --rd-selector-text: var(--rd-surface);
  color-scheme: dark;
}

.novel-reader-page {
  --rd-font: system-ui, -apple-system, 'Segoe UI',
    'PingFang SC', 'HarmonyOS Sans SC', 'MiSans',
    'Source Han Sans SC', 'Noto Sans SC',
    'Microsoft YaHei', 'Hiragino Sans GB', sans-serif;
  --rd-r-btn: 6px;
  --rd-r-rail: 8px;
  --rd-r-md: 8px;
  --rd-r-dialog: 10px;
  --rd-r-pager: 28px;
  --rd-z-sticky: 10;
  --rd-z-pop: 30;
  --rd-z-mask: 40;
  --rd-z-dialog: 50;
  --rd-z-toast: 60;
  /* 阅读参数由模板内联样式驱动；这里给安全默认值 */
  --paragraph-spacing: 10px;
  /* 正文容器只承载字号 / 行高 / 段距；横向内边距在 .rd-paragraph 上补齐（见下） */
  --rd-col-pad: 64px;

  /* App.vue 的 main 是「height:auto + overflow-y:auto + padding:24px」的普通块容器，
     任何基于它来算高度的写法（负 margin / 百分比 / 绝对定位）都会被重复计算 padding、
     或者被它自己的滚动裁掉顶栏。阅读页要独占「工具栏以下」的整屏，
     所以直接改成固定定位覆盖层：left 让开左侧栏 280px、top 让开顶栏 64px，
     与滚动无关，也不会出现外层滚动条或面板被顶栏遮挡。 */
  position: fixed;
  top: 64px;
  right: 0;
  bottom: 0;
  left: 280px;
  display: flex;
  justify-content: center;
  width: auto;
  height: auto;
  min-height: 0;
  margin: 0;
  z-index: 5;
  color: var(--rd-text);
  background: var(--rd-page) !important;
  font-family: var(--rd-font);
  /* 内部面板纵向堆叠：把阅读面板移出根盒的「在流」高度，根盒只占工具栏下方一整屏。
     外层 main 是 overflow-y:auto 的滚动容器，若根盒跟着 900px 面板撑高，
     窄窗口下会多出一个外层滚动条，把面板往上一顶、露出底部空白。 */
  overflow: hidden;
  -webkit-font-smoothing: antialiased;
  -moz-osx-font-smoothing: grayscale;
}

@media (max-width: 768px) {
  .novel-reader-page {
    /* 手机：没有左侧栏，App.vue 换成 max-md:h-14 顶栏 */
    top: 56px;
    left: 0;
  }
}
.novel-reader-page ::selection {
  background: var(--rd-selection);
  color: inherit;
}

/* 主题切换瞬间的 160ms 过渡 */
.rd-theme-anim,
.rd-theme-anim *,
.rd-theme-anim *::before,
.rd-theme-anim *::after {
  transition: color 0.16s cubic-bezier(0.2, 0, 0, 1),
    border-color 0.16s cubic-bezier(0.2, 0, 0, 1),
    background-color 0.16s cubic-bezier(0.2, 0, 0, 1);
}

.novel-reader-page :focus-visible {
  outline: 2px solid var(--rd-accent);
  outline-offset: 2px;
}

.rd-skip {
  position: absolute;
  left: 8px;
  top: 8px;
  z-index: var(--rd-z-toast);
  padding: 8px 12px;
  border-radius: var(--rd-r-btn);
  background: var(--rd-surface);
  color: var(--rd-text);
  font-size: 13.5px;
  text-decoration: none;
  box-shadow: 0 0 0 1px var(--rd-divider);
  transform: translateY(-200%);
}
.rd-skip:focus {
  transform: translateY(0);
}

/* ------------------------------------------------ 外层与面板 */
/* 外层：三段式 [左 rail 槽位 56][面板 800][右 rail 槽位 56]，整体居中。
   槽位宽度固定，rail 的位置只由槽位决定，不依赖 50% / 100vw 之类的混合计算。 */
.rd-frame {
  display: flex;
  justify-content: center;
  align-items: stretch;
  width: 100%;
  height: 100vh;
  height: 100dvh;
  max-height: 100%;
  background: var(--rd-page);
}

.rd-rail-slot {
  display: none;
  flex: none;
  width: 56px;
  align-items: center;
  justify-content: center;
}

.rd-panel {
  position: relative;
  display: grid;
  grid-template-rows: auto minmax(0, 1fr) auto;
  width: 800px;
  max-width: 100%;
  height: 100%;
  min-height: 0;
  background: var(--rd-surface);
  border-radius: 0;
  box-shadow: 0 0 0 1px var(--rd-divider);
}

/* ------------------------------------------------ 顶栏 64 */
.rd-topbar {
  position: relative;
  z-index: var(--rd-z-sticky);
  display: grid;
  grid-template-columns: 32px minmax(0, 1fr) auto auto;
  align-items: center;
  gap: 8px;
  height: 64px;
  padding: 0 24px;
  background: var(--rd-surface);
  box-shadow: 0 1px 0 0 var(--rd-divider);
}

.rd-titles {
  min-width: 0;
}
.rd-titles__book {
  margin: 0;
  font-size: 15px;
  font-weight: 500;
  line-height: 1.4;
  color: var(--rd-text);
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}
.rd-titles__meta {
  margin: 2px 0 0;
  font-size: 13px;
  line-height: 1.4;
  color: var(--rd-muted);
  font-variant-numeric: tabular-nums;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}
.rd-titles__meta .rd-tm-chap::before {
  content: ' · ';
}

.rd-src {
  font-size: 13.5px;
  color: var(--rd-muted);
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
  max-width: 180px;
}

.rd-topacts {
  display: flex;
  align-items: center;
  gap: 8px;
}

/* 图标按钮 32×32 / 圆角 6 / 图标 18 */
.rd-icobtn {
  display: grid;
  place-items: center;
  width: 32px;
  height: 32px;
  padding: 0;
  border: 0;
  border-radius: var(--rd-r-btn);
  background: transparent;
  color: var(--rd-muted);
  cursor: pointer;
  transition: background-color 0.16s, color 0.16s;
}
.rd-icobtn:hover {
  background: var(--rd-hover);
  color: var(--rd-text);
}
.rd-icobtn:active {
  background: var(--rd-selected);
  color: var(--rd-text);
}
.rd-icobtn:disabled {
  opacity: 0.5;
  cursor: default;
}

/* 收藏 = 实心（顶栏与「更多」同一状态同一表达） */
.rd-topfav[aria-pressed='true'] {
  color: var(--rd-accent);
}
.rd-topfav[aria-pressed='true'] :deep(svg) {
  fill: var(--rd-accent);
}
/* 追更 = 同色不填充（Rss 图标填充后辨识度差） */
.rd-topfollow[aria-pressed='true'] {
  color: var(--rd-accent);
}

/* ≥1024：书签 / 更多由 rail 与浮层承载，顶栏只保留「收藏 / 追更」 */
.rd-topbookmark,
.rd-topmore {
  display: grid;
}

/* ------------------------------------------------ 更多浮层 200 */
.rd-popover {
  position: absolute;
  top: calc(100% - 6px);
  right: 20px;
  z-index: var(--rd-z-pop);
  width: 200px;
  padding: 4px;
  background: var(--rd-surface);
  border-radius: var(--rd-r-md);
  box-shadow: 0 0 0 1px var(--rd-divider), 0 12px 32px -12px var(--rd-mask);
  opacity: 0;
  visibility: hidden;
  transform: translateY(-8px);
  transition: opacity 0.16s cubic-bezier(0.2, 0, 0, 1),
    transform 0.16s cubic-bezier(0.2, 0, 0, 1),
    visibility 0s 0.16s;
}
.rd-popover.is-open {
  opacity: 1;
  visibility: visible;
  transform: translateY(0);
  transition: opacity 0.16s cubic-bezier(0.2, 0, 0, 1),
    transform 0.16s cubic-bezier(0.2, 0, 0, 1),
    visibility 0s;
}
.rd-popover__item {
  display: flex;
  align-items: center;
  gap: 10px;
  width: 100%;
  height: 40px;
  padding: 0 10px;
  border: 0;
  border-radius: var(--rd-r-btn);
  background: transparent;
  color: var(--rd-text);
  font-size: 13.5px;
  text-align: left;
  cursor: pointer;
}
.rd-popover__item:hover {
  background: var(--rd-hover);
}
.rd-popover__item :deep(svg) {
  flex: none;
  color: var(--rd-muted);
}
.rd-pswitch {
  position: relative;
  flex: none;
  margin-left: auto;
  width: 32px;
  height: 18px;
  border-radius: 9px;
  background: var(--rd-line-strong);
  transition: background-color 0.16s cubic-bezier(0.2, 0, 0, 1);
}
.rd-pswitch::after {
  content: '';
  position: absolute;
  top: 2px;
  left: 2px;
  width: 14px;
  height: 14px;
  border-radius: 50%;
  background: var(--rd-surface);
  transition: transform 0.16s cubic-bezier(0.2, 0, 0, 1);
}
.rd-popover__item[aria-checked='true'] .rd-pswitch {
  background: var(--rd-text);
}
.rd-popover__item[aria-checked='true'] .rd-pswitch::after {
  transform: translateX(14px);
}
.rd-popover__sep {
  height: 1px;
  margin: 4px 0;
  border: 0;
  background: var(--rd-divider);
}

/* ------------------------------------------------ 阅读滚动区 */
/* 滚动条不占布局（位置感由顶栏「本章 %」承担） */
.rd-scroll {
  overflow-y: auto;
  overflow-x: hidden;
  overscroll-behavior-x: none;
  touch-action: pan-y;
  scroll-behavior: auto;
  scrollbar-width: none;
  -ms-overflow-style: none;
}
.rd-scroll::-webkit-scrollbar {
  width: 0;
  height: 0;
}

/* 正文列：800 − 64×2 = 672px。
   注意：.rd-col 内没有外层 padding —— 正文的 .rd-content 承载内联 fontSize / lineHeight，
   Tailwind 本仓库未关闭 preflight，px-16 / px-5 与 text-[13.5px] 会被 .rd-content 的内联
   font-size 覆盖成正文大小；所以列的内边距与栏宽收敛都放在各章节段落上。 */
.rd-col {
  width: 100%;
}
.rd-chap-head,
.rd-paragraph,
.reader-rich,
.rd-state,
.rd-note,
.rd-errbar {
  padding-left: var(--rd-col-pad);
  padding-right: var(--rd-col-pad);
}

/* 翻页条 / 提示单独留出列内边距，不再依赖 .rd-col 的 padding */
.rd-state {
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 8px;
  min-height: 360px;
  font-size: 13.5px;
  color: var(--rd-muted);
}

/* ------------------------------------------------ 提示条 */
.rd-note {
  display: flex;
  align-items: center;
  gap: 8px;
  margin: 16px 0 0;
  padding: 10px 12px;
  border-radius: var(--rd-r-btn);
  background: var(--rd-fill);
  color: var(--rd-muted);
  font-size: 12.5px;
}
.rd-note__text {
  flex: 1;
  min-width: 0;
}

/* ------------------------------------------------ 错误条 */
.rd-errbar {
  margin: 24px 0 0;
  padding: 20px;
  border-radius: var(--rd-r-btn);
  background: var(--rd-danger-bg);
  box-shadow: inset 2px 0 0 var(--rd-danger);
}
.rd-errbar__title {
  margin: 0;
  font-size: 15px;
  font-weight: 500;
  line-height: 1.4;
  color: var(--rd-danger);
}
.rd-errbar__desc {
  margin: 6px 0 0;
  font-size: 13.5px;
  line-height: 1.6;
  color: var(--rd-muted);
}
.rd-errbar__acts {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
  margin-top: 12px;
}

/* 描边按钮 */
.rd-btn {
  height: 32px;
  padding: 0 12px;
  border: 0;
  border-radius: var(--rd-r-btn);
  background: transparent;
  color: var(--rd-text);
  font-family: inherit;
  font-size: 13.5px;
  font-weight: 500;
  cursor: pointer;
  box-shadow: 0 0 0 1px var(--rd-divider);
  white-space: nowrap;
}
.rd-btn:hover {
  background: var(--rd-hover);
}
.rd-btn:active {
  background: var(--rd-selected);
}
.rd-btn[aria-disabled='true'] {
  color: var(--rd-faint);
  pointer-events: none;
  cursor: default;
}
.rd-btn--sm {
  height: 28px;
  font-size: 12.5px;
}

/* ------------------------------------------------ 章节头 */
.rd-chap-head {
  padding-top: 48px;
}
.rd-chap-title {
  margin: 0;
  font-size: 23.4px;
  font-weight: 500;
  line-height: 1.45;
  letter-spacing: 0;
  color: var(--rd-text);
  word-break: break-word;
}
.rd-chap-title:focus:not(:focus-visible) {
  outline: none;
}
.rd-chap-title:focus-visible {
  outline-offset: 4px;
}
.rd-chap-meta {
  display: flex;
  flex-wrap: wrap;
  gap: 4px 18px;
  margin: 10px 0 22px;
  font-size: 13px;
  line-height: 1.5;
  color: var(--rd-muted);
  font-variant-numeric: tabular-nums;
}

/* ------------------------------------------------ 正文 */
/* 关键：内联的 fontSize / lineHeight 只写在 .rd-content 上，段落一律继承，
   不给段落单独设字号，否则「字号 / 行高」滑块不再生效（旧版既有行为）。 */
.rd-content {
  color: var(--rd-text);
  text-align: justify;
  text-justify: inter-ideograph;
  /* Tailwind 的 preflight 里 p 默认 margin:0 且会吃掉自定义首行缩进，这里显式兜住 */
  font-size: inherit;
  line-height: inherit;
}
.rd-paragraph {
  margin: 0 0 var(--paragraph-spacing);
  text-indent: 2em;
  text-align: justify;
  text-justify: inter-ideograph;
  letter-spacing: 0;
  hanging-punctuation: none;
  word-break: break-word;
  overflow-wrap: break-word;
}
.rd-illustration {
  display: block;
  margin: 0 auto;
  padding: 0;
  border: 0;
  background: transparent;
  cursor: zoom-in;
  max-width: 100%;
}
.rd-illustration img {
  display: block;
  max-width: 100%;
  max-height: 75vh;
  border-radius: 8px;
}
.rd-paragraph:last-child {
  margin-bottom: 0;
}
.rd-paragraph--empty {
  color: var(--rd-muted);
}
/* 富文本正文（含内嵌图片）同样继承正文字号 / 行高 */
.reader-rich :deep(p) {
  margin: 0 0 var(--paragraph-spacing);
  text-indent: 2em;
  text-align: justify;
  text-justify: inter-ideograph;
  word-break: break-word;
  overflow-wrap: break-word;
}
.reader-rich :deep(p:last-child) {
  margin-bottom: 0;
}
.reader-rich :deep(br) {
  line-height: 0;
}
.reader-rich :deep(img) {
  display: block;
  max-width: 100%;
  height: auto;
  margin: 12px auto;
}
.reader-rich :deep(a) {
  color: var(--rd-accent);
}

/* ------------------------------------------------ 章末翻页条 56 / 28 */
.rd-pager {
  display: grid;
  grid-template-columns: 1fr 1fr;
  height: 56px;
  margin: 40px var(--rd-col-pad) 8px;
  border-radius: var(--rd-r-pager);
  box-shadow: 0 0 0 1px var(--rd-divider);
}
.rd-pager__btn {
  position: relative;
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 0 24px;
  border: 0;
  background: transparent;
  color: var(--rd-muted);
  font-family: inherit;
  font-size: 12.5px;
  line-height: 1.5;
  cursor: pointer;
  transition: background-color 0.16s, color 0.16s;
}
.rd-pager__btn--prev {
  justify-content: flex-start;
  border-radius: var(--rd-r-pager) 0 0 var(--rd-r-pager);
}
.rd-pager__btn--next {
  justify-content: flex-end;
  border-radius: 0 var(--rd-r-pager) var(--rd-r-pager) 0;
}
.rd-pager__btn + .rd-pager__btn::before {
  content: '';
  position: absolute;
  left: 0;
  top: 16px;
  bottom: 16px;
  width: 1px;
  background: var(--rd-divider);
}
.rd-pager__btn :deep(svg) {
  flex: none;
  color: var(--rd-faint);
}
.rd-pager__btn:hover {
  background: var(--rd-hover);
  color: var(--rd-text);
}
.rd-pager__btn:hover :deep(svg) {
  color: var(--rd-muted);
}
.rd-pager__btn:active {
  background: var(--rd-selected);
}
.rd-pager__btn[aria-disabled='true'] {
  color: var(--rd-faint);
  pointer-events: none;
  cursor: default;
}

.rd-hint {
  min-height: 20px;
  margin: 0 var(--rd-col-pad);
  padding: 20px 0 40px;
  text-align: center;
  font-size: 12.5px;
  color: var(--rd-muted);
}

/* ------------------------------------------------ 手机底部四键 60 */
.rd-tabbar {
  display: none;
  grid-template-columns: repeat(4, 1fr);
  padding-bottom: env(safe-area-inset-bottom);
  background: var(--rd-surface);
  box-shadow: 0 -1px 0 0 var(--rd-divider);
}
.rd-tabbar__btn {
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 3px;
  min-height: 60px;
  border: 0;
  background: transparent;
  color: var(--rd-muted);
  font-family: inherit;
  font-size: 10.5px;
  letter-spacing: 0.05em;
  cursor: pointer;
}
.rd-tabbar__btn:active {
  background: var(--rd-selected);
  color: var(--rd-text);
}
.rd-tabbar__btn[aria-disabled='true'] {
  color: var(--rd-faint);
  pointer-events: none;
}

/* ------------------------------------------------ 左右 rail（槽位内居中） */
/* rail 放在面板两侧固定的 56px 槽位里（.rd-rail-slot），横向位置只由槽位决定，
   不用 50% / 100vw 之类的混合单位计算：本项目构建链下那类 calc 会算出错误偏移，rail 会压到正文上。 */
.rd-rail {
  position: relative;
  z-index: var(--rd-z-sticky);
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 16px;
  align-self: center;
}
.rd-rail__group {
  display: flex;
  flex-direction: column;
  gap: 4px;
}
.rd-rail__btn {
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 4px;
  width: 56px;
  height: 56px;
  padding: 0;
  border: 0;
  border-radius: var(--rd-r-rail);
  background: transparent;
  color: var(--rd-muted);
  font-family: inherit;
  font-size: 10.5px;
  line-height: 1.2;
  letter-spacing: 0.05em;
  cursor: pointer;
  transition: background-color 0.16s cubic-bezier(0.2, 0, 0, 1),
    color 0.16s cubic-bezier(0.2, 0, 0, 1);
}
.rd-rail__btn:hover {
  background: var(--rd-hover);
  color: var(--rd-text);
}
.rd-rail__btn:active {
  background: var(--rd-selected);
  color: var(--rd-text);
}
/* 开关类（书签 / 夜间 / 听书）用墨色实心表达，永不上 accent 以外的第二色 */
.rd-rail__btn[aria-pressed='true'] {
  color: var(--rd-text);
}
.rd-rail__btn[aria-pressed='true'] :deep(svg) {
  fill: currentColor;
}

/* ------------------------------------------------ 遮罩与弹层 */
.rd-backdrop {
  position: fixed;
  inset: 0;
  z-index: var(--rd-z-mask);
  background: var(--rd-mask);
  opacity: 0;
  visibility: hidden;
  transition: opacity 0.16s cubic-bezier(0.2, 0, 0, 1), visibility 0s 0.16s;
}
.rd-backdrop.is-open {
  opacity: 1;
  visibility: visible;
  transition: opacity 0.16s cubic-bezier(0.2, 0, 0, 1), visibility 0s;
}

.rd-dialog {
  position: fixed;
  z-index: var(--rd-z-dialog);
  display: flex;
  flex-direction: column;
  background: var(--rd-surface);
  border-radius: var(--rd-r-dialog);
  box-shadow: 0 0 0 1px var(--rd-divider), 0 24px 64px -16px var(--rd-mask);
  opacity: 0;
  visibility: hidden;
  transition: opacity 0.16s cubic-bezier(0.2, 0, 0, 1),
    transform 0.16s cubic-bezier(0.2, 0, 0, 1),
    visibility 0s 0.16s;
}
.rd-dialog.is-open {
  opacity: 1;
  visibility: visible;
  transition: opacity 0.16s cubic-bezier(0.2, 0, 0, 1),
    transform 0.16s cubic-bezier(0.2, 0, 0, 1),
    visibility 0s;
}
.rd-dialog:focus {
  outline: none;
}
.rd-dialog--toc {
  top: 0;
  right: 0;
  bottom: 0;
  width: 400px;
  border-radius: var(--rd-r-dialog) 0 0 var(--rd-r-dialog);
  transform: translateX(8px);
}
.rd-dialog--toc.is-open {
  transform: translateX(0);
}
.rd-dialog--set {
  top: 50%;
  left: 50%;
  width: 440px;
  max-height: 82vh;
  transform: translate(-50%, calc(-50% + 8px));
}
.rd-dialog--set.is-open {
  transform: translate(-50%, -50%);
}

.rd-dialog__head {
  flex: none;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  height: 56px;
  padding: 0 20px;
  box-shadow: 0 1px 0 0 var(--rd-divider);
}
.rd-dialog__title {
  margin: 0;
  font-size: 15px;
  font-weight: 500;
  line-height: 1.4;
}

/* ------------------------------------------------ 目录 */
.rd-toc__tools {
  flex: none;
  display: grid;
  grid-template-columns: minmax(0, 1fr) auto auto;
  gap: 8px;
  padding: 12px 20px;
}
.rd-input {
  width: 100%;
  height: 32px;
  padding: 0 10px;
  border: 0;
  border-radius: var(--rd-r-btn);
  background: var(--rd-hover);
  color: var(--rd-text);
  font-family: inherit;
  font-size: 13.5px;
}
.rd-input::placeholder {
  color: var(--rd-faint);
}
.rd-input:focus {
  background: var(--rd-surface);
  outline: 2px solid var(--rd-accent);
  outline-offset: -1px;
}

.rd-toc__list {
  flex: 1 1 auto;
  min-height: 0;
  overflow-y: auto;
  overscroll-behavior: contain;
  scrollbar-width: thin;
  scrollbar-color: var(--rd-divider) transparent;
}
.rd-toc__row {
  position: relative;
  display: flex;
  align-items: center;
  gap: 8px;
  width: 100%;
  height: 52px;
  padding: 0 20px;
  border: 0;
  background: transparent;
  color: var(--rd-text);
  font-family: inherit;
  font-size: 13.5px;
  line-height: 1.4;
  text-align: left;
  cursor: pointer;
}
/* 分卷标题：卷名进正文标题后，目录里需要一条能扫读的分组条 */
.rd-toc__volume {
  display: flex;
  align-items: baseline;
  gap: 6px;
  padding: 10px 20px 4px;
  color: var(--rd-text);
}
.rd-toc__volume-name {
  font-size: 12.5px;
  font-weight: 600;
  letter-spacing: 0.02em;
}
.rd-toc__volume-sub {
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  font-size: 12px;
  color: var(--rd-muted, #8a8a8a);
}
.rd-toc__volume-count {
  margin-left: auto;
  flex-shrink: 0;
  font-size: 11px;
  color: var(--rd-muted, #8a8a8a);
  font-variant-numeric: tabular-nums;
}
.rd-toc__row.is-in-volume {
  padding-left: 28px;
}
.rd-toc__row:hover {
  background: var(--rd-hover);
}
.rd-toc__row:focus-visible {
  outline-offset: -2px;
}
.rd-toc__row[aria-current='true'] {
  background: var(--rd-selected);
  font-weight: 500;
}
.rd-toc__row[aria-current='true']::before {
  content: '';
  position: absolute;
  left: 0;
  top: 50%;
  width: 2px;
  height: 28px;
  border-radius: 1px;
  background: var(--rd-accent);
  transform: translateY(-50%);
}
.rd-toc__name {
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.rd-toc__flag--unread {
  opacity: .72;
}
.rd-toc__flag {
  flex: none;
  margin-left: auto;
  font-size: 11.5px;
  color: var(--rd-muted);
  font-variant-numeric: tabular-nums;
}
.rd-toc__empty {
  padding: 24px 20px;
  font-size: 12.5px;
  color: var(--rd-muted);
}
.rd-toc__foot {
  flex: none;
  display: flex;
  align-items: center;
  overflow-wrap: anywhere;
  justify-content: space-between;
  gap: 12px;
  padding: 12px 20px 16px;
  font-size: 11.5px;
  color: var(--rd-muted);
  font-variant-numeric: tabular-nums;
  box-shadow: 0 -1px 0 0 var(--rd-divider);
}

/* ------------------------------------------------ 设置 */
.rd-set {
  display: grid;
  gap: 20px;
  min-height: 0;
  padding: 24px;
  overflow-y: auto;
  scrollbar-width: thin;
  scrollbar-color: var(--rd-divider) transparent;
}
.rd-set__row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
}
.rd-set__label {
  font-size: 13.5px;
  color: var(--rd-text);
}
.rd-field {
  display: grid;
  gap: 8px;
}
.rd-field__head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
}
.rd-field__val {
  font-size: 11.5px;
  color: var(--rd-muted);
  font-variant-numeric: tabular-nums;
}
.rd-field__hint {
  margin: 0;
  font-size: 11.5px;
  line-height: 1.6;
  color: var(--rd-muted);
}

.rd-select {
  width: 100%;
  height: 32px;
  padding: 0 8px;
  border: 0;
  border-radius: var(--rd-r-btn);
  background: var(--rd-hover);
  color: var(--rd-text);
  font-family: inherit;
  font-size: 13.5px;
}

/* 滑块：轨道自绘，已填用墨色（参数不是位置） */
.rd-slider {
  position: relative;
  display: flex;
  align-items: center;
  height: 20px;
  min-width: 0;
}
.rd-slider__track {
  position: absolute;
  left: 0;
  right: 0;
  height: 4px;
  border-radius: 2px;
  background: var(--rd-divider);
}
.rd-slider__fill {
  position: absolute;
  left: 0;
  top: 50%;
  height: 4px;
  border-radius: 2px;
  background: var(--rd-text);
  transform: translateY(-50%);
  pointer-events: none;
}
.rd-slider__input {
  position: relative;
  display: block;
  width: 100%;
  height: 20px;
  margin: 0;
  padding: 0;
  border: 0;
  background: transparent;
  cursor: pointer;
  -webkit-appearance: none;
  appearance: none;
}
.rd-slider__input:focus-visible {
  outline-offset: 4px;
}
.rd-slider__input::-webkit-slider-runnable-track {
  height: 20px;
  border: 0;
  background: transparent;
}
.rd-slider__input::-webkit-slider-thumb {
  width: 16px;
  height: 16px;
  margin-top: 2px;
  border: 0;
  border-radius: 50%;
  background: var(--rd-surface);
  box-shadow: 0 0 0 1px var(--rd-line-strong);
  -webkit-appearance: none;
}
.rd-slider__input::-moz-range-track {
  height: 20px;
  border: 0;
  background: transparent;
}
.rd-slider__input::-moz-range-thumb {
  width: 16px;
  height: 16px;
  border: 0;
  border-radius: 50%;
  background: var(--rd-surface);
  box-shadow: 0 0 0 1px var(--rd-line-strong);
}
.rd-slider__input::-moz-focus-outer {
  border: 0;
}

/* 分段控件：选中 = 墨块抬起 */
.rd-seg {
  display: inline-grid;
  grid-auto-flow: column;
  gap: 2px;
  justify-self: start;
  padding: 3px;
  border-radius: var(--rd-r-btn);
  background: var(--rd-hover);
}
.rd-seg__item {
  height: 28px;
  padding: 0 14px;
  border: 0;
  border-radius: var(--rd-r-btn);
  background: transparent;
  color: var(--rd-muted);
  font-family: inherit;
  font-size: 13.5px;
  line-height: 1;
  cursor: pointer;
}
.rd-seg__item:hover {
  color: var(--rd-text);
}
.rd-seg__item:focus-visible {
  outline-offset: -1px;
}
.rd-seg__item[aria-checked='true'] {
  background: var(--rd-selector-bg);
  color: var(--rd-selector-text);
  font-weight: 500;
}

/* 开关：开 = 轨道墨色，关 = 轨道 line-strong */
.rd-toggle {
  position: relative;
  flex: none;
  width: 32px;
  height: 18px;
  padding: 0;
  border: 0;
  border-radius: 9px;
  background: var(--rd-line-strong);
  cursor: pointer;
  transition: background-color 0.16s;
}
.rd-toggle::after {
  content: '';
  position: absolute;
  top: 2px;
  left: 2px;
  width: 14px;
  height: 14px;
  border-radius: 50%;
  background: var(--rd-surface);
  box-shadow: 0 0 0 1px var(--rd-divider);
  transition: transform 0.16s cubic-bezier(0.2, 0, 0, 1);
}
.rd-toggle[aria-checked='true'] {
  background: var(--rd-text);
}
.rd-toggle[aria-checked='true']::after {
  transform: translateX(14px);
}

/* ------------------------------------------------ 选中文字快捷动作 */
.rd-selrule {
  position: fixed;
  z-index: var(--rd-z-toast, 60);
  display: inline-flex;
  align-items: center;
  gap: 4px;
  height: 36px;
  padding: 0 12px;
  border: 0;
  border-radius: var(--rd-r-btn);
  background: var(--rd-text);
  color: var(--rd-surface);
  font-family: inherit;
  font-size: 12.5px;
  line-height: 1;
  white-space: nowrap;
  box-shadow: 0 6px 18px rgba(0, 0, 0, 0.18);
  cursor: pointer;
}
.rd-selrule:hover {
  opacity: 0.9;
}
.rd-rule-input {
  width: 100%;
  resize: vertical;
  border: 1px solid var(--rd-divider);
  border-radius: 6px;
  padding: 8px 10px;
  font-family: 'Geist Mono', ui-monospace, SFMono-Regular, Menlo, monospace;
  font-size: 12.5px;
  line-height: 1.6;
  color: inherit;
  background: transparent;
}
.rd-rule-input:focus {
  outline: 2px solid var(--rd-accent);
  outline-offset: -1px;
}

/* ------------------------------------------------ 提示 */
.rd-toast {
  position: fixed;
  left: 50%;
  bottom: 88px;
  z-index: var(--rd-z-toast);
  max-width: calc(100vw - 32px);
  padding: 8px 14px;
  border-radius: var(--rd-r-btn);
  background: var(--rd-text);
  color: var(--rd-surface);
  font-size: 12.5px;
  line-height: 1.5;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
  opacity: 0;
  visibility: hidden;
  transform: translate(-50%, 6px);
  transition: opacity 0.16s, transform 0.16s, visibility 0s 0.16s;
}
.rd-toast.is-open {
  opacity: 1;
  visibility: visible;
  transform: translate(-50%, 0);
  transition: opacity 0.16s, transform 0.16s, visibility 0s;
}

/* ------------------------------------------------ 断点降级 */
@media (min-width: 712px) and (max-width: 1023px) {
  /* 712 = 672 + 20×2：内容列在自然宽度到顶时收敛 */
  .rd-col {
    max-width: 712px;
    margin-inline: auto;
  }
}

/* < 1024：手机形态 —— 面板全宽、20px 边距、44px 顶栏、60px 四键、无 rail */
@media (max-width: 1023px) {
  .rd-panel {
    width: 100%;
    box-shadow: none;
  }
  .rd-topbar {
    grid-template-columns: 32px minmax(0, 1fr) auto;
    height: 44px;
    padding: 0 12px;
    gap: 8px;
  }
  .rd-titles__book {
    font-size: 14px;
  }
  .rd-titles__meta {
    font-size: 10.5px;
    margin-top: 1px;
  }
  .rd-titles__meta .rd-tm-long {
    display: none;
  }
  .rd-titles__meta .rd-tm-chap::before {
    content: none;
  }
  .rd-src {
    display: none;
  }
  .rd-topfav,
  .rd-topfollow {
    display: none;
  }
  .novel-reader-page {
    --rd-col-pad: 20px;
    /* 正文定位使用 scrollIntoView，禁止它连带滚动抽屉所在的外层。 */
    overflow: clip;
  }
  .rd-chap-head {
    padding-top: 40px;
  }
  .rd-pager {
    /* 窄屏由底部导航负责翻章。 */
    display: none;
  }
  .rd-tabbar {
    display: grid;
  }
  .rd-popover {
    right: 12px;
  }
  .rd-toast {
    bottom: 80px;
  }

  /* 以顶栏下方的阅读区为定位基准，浏览器地址栏伸缩时随容器变化。 */
  .rd-backdrop,
  .rd-dialog {
    position: absolute;
  }
  .rd-dialog--toc,
  .rd-dialog--set {
    top: auto;
    right: 0;
    bottom: 0;
    left: 0;
    width: auto;
    max-height: 94%;
    transform: none;
    border-radius: var(--rd-r-dialog) var(--rd-r-dialog) 0 0;
    padding-bottom: env(safe-area-inset-bottom);
  }
  .rd-dialog--toc.is-open,
  .rd-dialog--set.is-open {
    transform: none;
  }
  .rd-dialog__head {
    height: 48px;
    padding: 0 16px;
  }
  .rd-dialog__head .rd-icobtn {
    width: 44px;
    height: 44px;
  }
  .rd-toc__tools {
    padding: 8px 12px;
    gap: 6px;
  }
  .rd-toc__tools > * {
    min-width: 0;
    min-height: 44px;
    padding-inline: 6px;
  }
  .rd-toc__row {
    height: 48px;
    padding: 0 16px;
  }
  .rd-toc__foot {
    padding: 12px 16px 16px;
  }
  .rd-set {
    grid-template-columns: minmax(0, 1fr);
    padding: 16px;
    gap: 16px;
    overscroll-behavior: contain;
  }
}

/* ≥1024：顶栏只留「收藏」，书签 / 更多交给 rail 与浮层 */
@media (min-width: 1024px) {
  .rd-topbookmark {
    display: none;
  }
}

/* ≥1460：面板 800 + 两侧 rail 槽位 56 + 间距 24 放得下时才显示 rail；
   更窄时交给顶栏「更多」按钮与手机底栏，避免 rail 挤到正文。 */
@media (min-width: 1460px) {
  .rd-rail-slot {
    display: flex;
  }
  .rd-topmore {
    display: none;
  }
}

/* 点屏幕中间 1/3 切工具栏：仅在 ≤768 生效，手势本身也只在 isMobile 下接管。 */
@media (max-width: 768px) {
  .rd-panel.rd-toolbar-hidden .rd-topbar,
  .rd-panel.rd-toolbar-hidden .rd-tabbar {
    display: none;
  }
}

@media (prefers-reduced-motion: reduce) {
  .novel-reader-page *,
  .novel-reader-page *::before,
  .novel-reader-page *::after {
    transition-duration: 0s !important;
    animation-duration: 0s !important;
  }
}
</style>
