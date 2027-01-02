package io.legado.app.help.book

import android.widget.TextView
import androidx.core.view.isGone
import androidx.core.view.isVisible
import io.legado.app.constant.EventBus
import io.legado.app.data.appDb
import io.legado.app.data.entities.Book
import io.legado.app.help.config.AppConfig
import io.legado.app.lib.theme.ThemeStore
import io.legado.app.utils.GSON
import io.legado.app.utils.postEvent

/**
 * F8 书籍状态标记：未读/在读/读完/搁置/弃读/N刷/自定义
 * 状态存放在 Book.variableMap，免数据库迁移；手动设置优先，未手动设置时按阅读进度自动推断。
 */
object BookStatus {
    const val FILTER_ALL = -1
    const val STATUS_AUTO = -1
    const val UNREAD = 0
    const val READING = 1
    const val FINISHED = 2
    const val ON_HOLD = 3
    const val DROPPED = 4
    const val REREAD = 5
    const val CUSTOM = 6

    const val KEY_STATUS = "readStatus"
    const val KEY_MANUAL = "readStatusManual"
    const val KEY_CUSTOM = "readStatusCustom"

    val statusValues = intArrayOf(UNREAD, READING, FINISHED, ON_HOLD, DROPPED, REREAD, CUSTOM)
    val filterLabels = listOf("全部", "未读", "在读", "读完", "搁置", "弃读", "N刷", "自定义")
    val settingLabels = listOf("自动检测", "未读", "在读", "读完", "搁置", "弃读", "N刷", "自定义…")

    fun label(status: Int): String = when (status) {
        UNREAD -> "未读"
        READING -> "在读"
        FINISHED -> "读完"
        ON_HOLD -> "搁置"
        DROPPED -> "弃读"
        REREAD -> "N刷"
        CUSTOM -> "自定义"
        else -> ""
    }

    /** 筛选弹窗选项下标 → 状态值（0=全部） */
    fun filterFromIndex(index: Int): Int =
        if (index <= 0) FILTER_ALL else statusValues.getOrElse(index - 1) { FILTER_ALL }

    /** 设置弹窗选项下标 → 状态值（0=自动检测） */
    fun settingFromIndex(index: Int): Int =
        if (index <= 0) STATUS_AUTO else statusValues.getOrElse(index - 1) { UNREAD }
}

/** 是否由用户手动锁定状态（自动检测不会覆盖） */
fun Book.isReadStatusManual(): Boolean = variableMap[BookStatus.KEY_MANUAL] == "1"

/** 自定义状态文本 */
fun Book.getCustomReadStatusLabel(): String =
    variableMap[BookStatus.KEY_CUSTOM]?.trim().orEmpty()

/** 当前状态展示文本（自定义态取用户输入文字） */
fun Book.getReadStatusLabel(): String {
    val status = getReadStatus()
    return if (status == BookStatus.CUSTOM) {
        getCustomReadStatusLabel().ifEmpty { BookStatus.label(status) }
    } else {
        BookStatus.label(status)
    }
}

/**
 * 按阅读进度推断状态：0章0位=未读，读到最后一章的最后一页=读完，其余=在读。
 * atLastPage 由阅读页传入（当前页无下一页且已是最后一章）。
 */
fun Book.autoDetectReadStatus(atLastPage: Boolean = false): Int {
    if (durChapterIndex <= 0 && durChapterPos <= 0) return BookStatus.UNREAD
    if (atLastPage) return BookStatus.FINISHED
    return BookStatus.READING
}

/** 当前有效状态：手动锁定时用手动值，否则用进度同步过的状态（老书即时推断兜底） */
fun Book.getReadStatus(): Int {
    val stored = variableMap[BookStatus.KEY_STATUS]?.toIntOrNull()
    if (isReadStatusManual()) {
        if (stored != null && stored in BookStatus.statusValues) return stored
    } else if (stored != null && stored in BookStatus.statusValues) {
        return stored
    }
    return autoDetectReadStatus()
}

/** 写入状态；STATUS_AUTO 表示恢复自动检测 */
fun Book.setReadStatus(status: Int, manual: Boolean = true) {
    if (status == BookStatus.STATUS_AUTO) {
        variableMap.remove(BookStatus.KEY_STATUS)
        variableMap.remove(BookStatus.KEY_MANUAL)
    } else {
        variableMap[BookStatus.KEY_STATUS] = status.toString()
        if (manual) {
            variableMap[BookStatus.KEY_MANUAL] = "1"
        } else {
            variableMap.remove(BookStatus.KEY_MANUAL)
        }
    }
    variable = GSON.toJson(variableMap)
}

/** 手动设置状态并落库、刷新书架 */
fun Book.saveReadStatus(status: Int, manual: Boolean = true) {
    setReadStatus(status, manual)
    appDb.bookDao.update(this)
    postEvent(EventBus.BOOKSHELF_REFRESH, "")
    postEvent(EventBus.BOOK_STATUS_FILTER_CHANGED, "")
}

/** 手动设置自定义状态文本并落库、刷新书架 */
fun Book.saveCustomReadStatus(text: String) {
    variableMap[BookStatus.KEY_CUSTOM] = text.trim()
    saveReadStatus(BookStatus.CUSTOM, manual = true)
}

/** 阅读进度保存时同步自动状态（仅未手动锁定时，且状态变化才写 variable） */
fun Book.syncAutoReadStatus(atLastPage: Boolean = false) {
    if (isReadStatusManual()) return
    val detected = autoDetectReadStatus(atLastPage)
    if (variableMap[BookStatus.KEY_STATUS]?.toIntOrNull() != detected) {
        variableMap[BookStatus.KEY_STATUS] = detected.toString()
        variable = GSON.toJson(variableMap)
    }
}

fun List<Book>.filterByReadStatus(filter: Int): List<Book> =
    if (filter == BookStatus.FILTER_ALL) this else filter { it.getReadStatus() == filter }

/** 书架条目状态角标：未读为默认态不显示；颜色跟随当前主题强调色 */
fun TextView.bindReadStatus(book: Book) {
    if (!AppConfig.showReadStatusOnCover) {
        isGone = true
        return
    }
    val status = book.getReadStatus()
    val text = book.getReadStatusLabel()
    if (status == BookStatus.UNREAD || text.isEmpty()) {
        isGone = true
    } else {
        this.text = text
        setTextColor(ThemeStore.accentColor(context))
        isVisible = true
    }
}
