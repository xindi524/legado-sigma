package io.legado.app.help.book

import android.widget.TextView
import androidx.core.view.isGone
import androidx.core.view.isVisible
import io.legado.app.constant.EventBus
import io.legado.app.data.appDb
import io.legado.app.data.entities.Book
import io.legado.app.utils.GSON
import io.legado.app.utils.postEvent

/**
 * F8 书籍状态标记：未读/在读/读完/搁置/弃读/N刷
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

    const val KEY_STATUS = "readStatus"
    const val KEY_MANUAL = "readStatusManual"

    val statusValues = intArrayOf(UNREAD, READING, FINISHED, ON_HOLD, DROPPED, REREAD)
    val filterLabels = listOf("全部", "未读", "在读", "读完", "搁置", "弃读", "N刷")
    val settingLabels = listOf("自动检测", "未读", "在读", "读完", "搁置", "弃读", "N刷")

    fun label(status: Int): String = when (status) {
        UNREAD -> "未读"
        READING -> "在读"
        FINISHED -> "读完"
        ON_HOLD -> "搁置"
        DROPPED -> "弃读"
        REREAD -> "N刷"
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

/** 按阅读进度推断状态：0章0位置=未读，读到末章=读完，其余=在读 */
fun Book.autoDetectReadStatus(): Int {
    val total = simulatedTotalChapterNum()
    return when {
        durChapterIndex <= 0 && durChapterPos <= 0 -> BookStatus.UNREAD
        total >= 2 && durChapterIndex >= total - 1 -> BookStatus.FINISHED
        else -> BookStatus.READING
    }
}

/** 当前有效状态：手动锁定时用手动值，否则实时按进度推断 */
fun Book.getReadStatus(): Int {
    val manualValue = variableMap[BookStatus.KEY_STATUS]?.toIntOrNull()
    if (isReadStatusManual() && manualValue != null && manualValue in BookStatus.statusValues) {
        return manualValue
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

/** 阅读进度保存时同步自动状态（仅未手动锁定时，且状态变化才写 variable） */
fun Book.syncAutoReadStatus() {
    if (isReadStatusManual()) return
    val detected = autoDetectReadStatus()
    if (variableMap[BookStatus.KEY_STATUS]?.toIntOrNull() != detected) {
        variableMap[BookStatus.KEY_STATUS] = detected.toString()
        variable = GSON.toJson(variableMap)
    }
}

fun List<Book>.filterByReadStatus(filter: Int): List<Book> =
    if (filter == BookStatus.FILTER_ALL) this else filter { it.getReadStatus() == filter }

/** 书架条目状态角标：未读为默认态不显示 */
fun TextView.bindReadStatus(book: Book) {
    val status = book.getReadStatus()
    val text = BookStatus.label(status)
    if (status == BookStatus.UNREAD || text.isEmpty()) {
        isGone = true
    } else {
        this.text = text
        isVisible = true
    }
}
