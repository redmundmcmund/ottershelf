// Stable page numbers (KOReader's idea, counted in words): a page is a set number of words, so a
// place has the same number whatever the text size, margins, screen or flow. The app sends the
// number (settings.wordsPerPage, 0: off). Every linear section's words are counted once per book, in
// idle moments, in reading order; page n + 1 starts after the book's (n * wordsPerPage)th word, and its
// number stands in the right margin beside the line holding that word.
//
// A word is a run of anything but spaces with a letter or digit in it; in Chinese and Japanese,
// written without spaces, each character. Counted from the section's own document
// (createDocument), whose text is that of the one on screen.

const SVG = 'http://www.w3.org/2000/svg'
const CJK = '\\u3040-\\u30ff\\u3400-\\u4dbf\\u4e00-\\u9fff\\uf900-\\ufaff'
const TOKENS = new RegExp(`[${CJK}]|[^\\s${CJK}]+`, 'g')
const WORD = /[\p{L}\p{N}]/u
// Never read as text on the page. `rt`/`rp`: the readings over ruby text, not words of their own.
const NOT_TEXT = new Set(['script', 'style', 'noscript', 'template', 'title', 'rt', 'rp'])

const FONT_SIZE = 11
const MIN_FONT_SIZE = 8
const DIGIT_WIDTH = 0.58 // em
const PAD = 3
// A section that couldn't be read (the connection dropped, streaming) is tried again after these, ms.
const RETRY_MS = [2000, 4000, 8000, 16000, 60000]

function skipped(el) {
  return NOT_TEXT.has((el.localName ?? '').toLowerCase()) || !!el.hasAttribute?.('hidden') ||
    // Not shown in the text (ReaderStyles' CSS): their notes open in the app's sheet.
    (el.localName === 'aside' && /\bdoc-footnote\b/.test(el.getAttribute('role') ?? ''))
}

function* textNodes(doc) {
  const body = doc?.body ?? doc?.querySelector?.('body')
  if (!body) return
  // 5: elements and text; 1 accept, 2 reject (with all inside), 3 skip.
  const walker = doc.createTreeWalker(body, 5, (n) => (n.nodeType === 3 ? 1 : skipped(n) ? 2 : 3))
  while (walker.nextNode()) yield walker.currentNode
}

export function countWords(doc) {
  let words = 0
  for (const node of textNodes(doc)) {
    for (const [token] of node.nodeValue.matchAll(TOKENS)) if (WORD.test(token)) words++
  }
  return words
}

/** The [first]th word of [doc] (from 1) and every [step]th after it, as ranges. */
export function findWords(doc, first, step) {
  const found = []
  let words = 0
  let next = first
  for (const node of textNodes(doc)) {
    for (const match of node.nodeValue.matchAll(TOKENS)) {
      if (!WORD.test(match[0]) || ++words !== next) continue
      const range = doc.createRange()
      range.setStart(node, match.index)
      range.setEnd(node, match.index + match[0].length)
      found.push(range)
      next += step
    }
  }
  return found
}

const idle = () => new Promise((resolve) => requestIdleCallback(resolve, { timeout: 500 }))
const wait = (ms) => new Promise((resolve) => setTimeout(resolve, ms))

export class StablePages {
  #report
  #view = null
  #perPage = 0
  #starts = [] // words before each section; null: a section outside the reading order
  #total = null // the book's words, once all are counted
  #counting = false
  #marks = new WeakMap() // a chapter's document -> { key, marks: [{ page, range }] }
  #layer // the numbers over a paginated page
  #inText = null // the numbers in a scrolled chapter: a group in foliate's overlay, so they scroll with it
  #drawnAt = null // where the paginator was when the numbers were drawn
  #place = null // { index, range, atEnd } on screen
  #reported = null
  #frame = 0
  #followed = new WeakSet() // chapters' overlays that tell of each new layout

  /** [report]({ page, pages }) when the page on screen (its top) or the total changes; nulls while unknown. */
  constructor(parent, report) {
    this.#report = report
    this.#layer = document.createElementNS(SVG, 'svg')
    this.#layer.setAttribute('id', 'stable-pages')
    this.#layer.setAttribute('aria-hidden', 'true')
    parent.appendChild(this.#layer)
  }

  /** A book was opened in [view] (the same book again keeps its count). */
  open(view) {
    const again = this.#view?.book && this.#view.book === view.book
    this.#view = view
    this.#place = null
    if (!again) {
      this.#starts = []
      this.#total = null
    }
    view.addEventListener('load', () => this.refresh())
    view.addEventListener('create-overlay', () => this.refresh())
    view.renderer?.addEventListener('scroll', () => this.#onScroll())
    this.#count()
  }

  setWordsPerPage(words) {
    const perPage = words > 0 ? Math.round(words) : 0
    if (perPage === this.#perPage) return
    this.#perPage = perPage
    this.#count()
    this.refresh()
  }

  /** The place on screen moved: [index] its section, [range] what shows of it. */
  relocated(index, range, atEnd) {
    this.#place = { index, range, atEnd }
    if (this.#perPage) this.refresh()
  }

  /** Draws the numbers again, and reports the page, on the next frame. */
  refresh() {
    if (this.#frame) return
    this.#frame = requestAnimationFrame(() => {
      this.#frame = 0
      this.#draw()
      this.#tell()
    })
  }

  async #count() {
    const view = this.#view
    if (!view?.book?.sections || view.isFixedLayout || !this.#perPage || this.#total != null || this.#counting) return
    this.#counting = true
    const starts = []
    let words = 0
    try {
      const sections = view.book.sections
      for (let i = 0, tries = 0; i < sections.length;) {
        await idle()
        if (this.#view?.book !== view.book || !this.#perPage) return
        if (sections[i].linear === 'no') {
          starts[i++] = null
          continue
        }
        starts[i] = words
        try {
          words += countWords(await sections[i].createDocument())
        } catch (e) {
          await wait(RETRY_MS[Math.min(tries++, RETRY_MS.length - 1)])
          continue
        }
        tries = 0
        this.#starts = starts
        // The chapter on screen shows its numbers as soon as the ones before it are counted.
        if (i++ === this.#place?.index) this.refresh()
      }
      this.#total = words
      this.refresh()
    } finally {
      this.#counting = false
      // Another book, or turned off and on again, meanwhile.
      if (this.#view !== view || (this.#perPage && this.#total == null)) this.#count()
    }
  }

  /** The pages starting in section [index], in order: their number and the word each one follows. */
  #marksOf(doc, index) {
    const start = this.#starts[index]
    if (!this.#perPage || start == null || !doc) return []
    const key = `${this.#perPage}/${start}`
    let entry = this.#marks.get(doc)
    if (entry?.key !== key) {
      const page = Math.floor(start / this.#perPage) + 1
      const ranges = findWords(doc, page * this.#perPage - start, this.#perPage)
      entry = { key, marks: ranges.map((range, i) => ({ page: page + 1 + i, range })) }
      this.#marks.set(doc, entry)
    }
    // Nothing starts after the book's last word.
    return this.#total == null ? entry.marks : entry.marks.filter((m) => (m.page - 1) * this.#perPage < this.#total)
  }

  #content() {
    return this.#view?.isFixedLayout ? null : this.#view?.renderer?.getContents?.()?.[0]
  }

  /** The page the top of the screen is on, and how many there are; null until counted. */
  #current() {
    if (!this.#perPage || !this.#total || !this.#place) return null
    const { index, range, atEnd } = this.#place
    const pages = Math.ceil(this.#total / this.#perPage)
    if (atEnd) return { page: pages, pages }
    const start = this.#starts[index]
    const content = this.#content()
    if (start == null || !range || content?.index !== index) return null
    let page = Math.floor(start / this.#perPage) + 1
    try {
      for (const m of this.#marksOf(content.doc, index)) {
        if (range.comparePoint(m.range.startContainer, m.range.startOffset) >= 0) break
        page = m.page
      }
    } catch (e) { return null } // the chapter changed since: its own relocate follows
    return { page: Math.min(page, pages), pages }
  }

  #tell() {
    const now = this.#current() ?? { page: null, pages: null }
    const json = JSON.stringify(now)
    if (json === this.#reported || (this.#reported === null && now.pages == null)) return
    this.#reported = json
    this.#report(now)
  }

  #clear() {
    this.#layer.replaceChildren()
    this.#inText?.remove()
    this.#inText = null
    this.#drawnAt = null
  }

  // A page turning: its numbers go with the first move and the next page's come once it settles (foliate
  // relocates). Scrolled, they are part of the chapter and stay.
  #onScroll() {
    if (this.#drawnAt != null && Math.abs(this.#view.renderer.start - this.#drawnAt) > 1) this.#clear()
  }

  // foliate redraws a chapter's overlay after laying it out again (text size, margins, a rotation, an
  // image come in): an empty mark in it, only to be told.
  #follow(overlayer) {
    if (!overlayer || this.#followed.has(overlayer)) return
    this.#followed.add(overlayer)
    overlayer.add('stable-pages', { getClientRects: () => [] }, () => {
      this.refresh()
      return document.createElementNS(SVG, 'g')
    })
  }

  #draw() {
    this.#clear()
    const content = this.#content()
    if (this.#perPage) this.#follow(content?.overlayer)
    const marks = this.#marksOf(content?.doc, content?.index)
    if (!marks.length) return
    const { doc, overlayer } = content
    const win = doc.defaultView
    const frame = win?.frameElement?.getBoundingClientRect()
    // Lines down the page (vertical Japanese) have no right margin beside them.
    if (!frame || win.getComputedStyle(doc.body).writingMode.startsWith('vertical')) return
    const renderer = this.#view.renderer
    if (renderer.getAttribute('flow') === 'scrolled') {
      if (!overlayer?.element) return
      const group = document.createElementNS(SVG, 'g')
      const edge = doc.body.getBoundingClientRect().right
      for (const { page, range } of marks) {
        const rect = firstRect(range)
        if (rect) group.append(number(page, edge, (rect.top + rect.bottom) / 2, frame.width - edge))
      }
      overlayer.element.append(group)
      this.#inText = group
      return
    }
    const size = renderer.size
    const style = win.getComputedStyle(doc.documentElement)
    const gap = parseFloat(style.columnGap) || 0
    const columns = Math.max(1, Math.round(size / ((parseFloat(style.columnWidth) || size) + gap)))
    const pitch = size / columns
    const box = this.#layer.getBoundingClientRect()
    const left = (box.width - size) / 2 // the paginator centres its page
    const x = frame.left - box.left
    const y = frame.top - box.top
    for (const { page, range } of marks) {
      const rect = firstRect(range)
      if (!rect) continue
      const column = Math.floor((x + (rect.left + rect.right) / 2 - left) / pitch)
      if (column < 0 || column >= columns) continue
      const edge = left + (column + 1) * pitch - gap / 2
      const room = column === columns - 1 ? box.width - edge : gap
      this.#layer.append(number(page, edge, y + (rect.top + rect.bottom) / 2, room))
    }
    this.#drawnAt = renderer.start
  }
}

/** Where a word shows (the first part of one split over two lines); undefined when it's hidden. */
function firstRect(range) {
  return Array.from(range.getClientRects()).find((r) => r.width > 0 && r.height > 0)
}

/** [page]'s number in the [room] px right of [edge], centred on the line at [y]; on its side when too long to fit. */
function number(page, edge, y, room) {
  const text = String(page)
  const free = room - 2 * PAD
  const size = Math.max(MIN_FONT_SIZE, Math.min(FONT_SIZE, free / (text.length * DIGIT_WIDTH)))
  const width = text.length * DIGIT_WIDTH * size
  const x = edge + Math.min(room / 2, 2 * PAD + width / 2)
  const el = document.createElementNS(SVG, 'text')
  el.textContent = text
  el.setAttribute('x', String(x))
  el.setAttribute('y', String(y))
  if (width > free + 0.5) el.setAttribute('transform', `rotate(90 ${x} ${y})`)
  el.setAttribute('class', 'stable-page')
  // The scrolled flow's overlay is in foliate's shadow root, out of reader.css's reach.
  el.style.cssText = `font: ${size}px sans-serif; text-anchor: middle; dominant-baseline: central; fill: var(--fg); opacity: .6;`
  return el
}
