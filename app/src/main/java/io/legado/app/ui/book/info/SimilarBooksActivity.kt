package io.legado.app.ui.book.info

import android.os.Bundle
import android.view.Menu
import android.view.MenuItem
import android.widget.ArrayAdapter
import android.widget.ListView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import io.legado.app.data.appDb
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.ReadRecord
import io.legado.app.model.localBook.LocalBook
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * F12: 查找相似书籍（参考 Readingo SimilarNameActivity）
 * 扫描全部本地书，按《》提取规则归组：提取后书名相同即视为相似（不要求 name+author 完全一致），
 * 如《金瓶梅 (多图)》与《金瓶梅 [兰陵笑笑生]》同组。
 * 用户自主选择组内保留哪一本为主书，其余书的进度按章节标题对齐迁移后从书架移除（不删除原文件）。
 */
class SimilarBooksActivity : AppCompatActivity() {

    private lateinit var listView: ListView
    private var groups: List<Pair<String, List<Book>>> = emptyList()
    private var searchText: String = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setTitle("查找相似书籍")
        listView = ListView(this)
        setContentView(listView)
        rescan()
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        menu.add("重新扫描").setShowAsAction(MenuItem.SHOW_AS_ACTION_NEVER)
        return true
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        rescan()
        return true
    }

    /** 扫描本地书 → 按《》提取规则归组 → 刷新列表 */
    private fun rescan() {
        lifecycleScope.launch {
            val books = withContext(Dispatchers.IO) { appDb.bookDao.getLocalBooks() }
            val grouped = withContext(Dispatchers.IO) {
                books.groupBy { extractKey(it.name) }
                    .filter { it.value.size > 1 }
                    .map { (key, list) -> key to list.sortedBy { it.name } }
                    .sortedBy { it.first }
            }
            groups = grouped
            val display = if (searchText.isBlank()) grouped else {
                grouped.filter { it.first.contains(searchText, true) }
            }
            val items = display.map { (key, list) ->
                "《$key》（${list.size}本）\n" + list.joinToString("\n") { book ->
                    "　· ${book.originName.ifBlank { book.name }}（${book.totalChapterNum}章）"
                }
            }
            listView.adapter = ArrayAdapter(this@SimilarBooksActivity,
                android.R.layout.simple_list_item_1, items)
            listView.setOnItemClickListener { _, _, position, _ ->
                val (key, list) = display[position]
                chooseMain(key, list)
            }
            if (display.isEmpty()) {
                Toast.makeText(this@SimilarBooksActivity, "没有发现相似书籍", Toast.LENGTH_SHORT).show()
            }
        }
    }

    /**
     * 提取归组键：优先取《》内书名，再去掉尾部括号段（(多图) [兰陵笑笑生] （校对）等）。
     * Readingo 三种规则的本质即"《》提取+括号尾巴处理"，雏形取最常用组合。
     */
    private fun extractKey(name: String): String {
        var s = Regex("《(.+?)》").find(name)?.groupValues?.get(1) ?: name
        while (true) {
            val t = s.replace(Regex("[\\s]*[(（\\[【][^)）\\]】]*[)）\\]】][\\s]*$"), "")
            if (t == s || t.isBlank()) break
            s = t
        }
        return s.trim('　', ' ', '_', '-', '·').ifBlank { name }
    }

    /** 组内选主书：对话框列出组内书籍，选中的保留，其余迁移进度并移除书架条目 */
    private fun chooseMain(key: String, list: List<Book>) {
        val items = list.map { book ->
            val progress = if (book.totalChapterNum > 0)
                "${book.durChapterIndex + 1}/${book.totalChapterNum}" else "未读"
            "保留此本：${book.originName.ifBlank { book.name }}（${book.totalChapterNum}章，进度：$progress）"
        }
        androidx.appcompat.app.AlertDialog.Builder(this)
            .setTitle("《$key》选择保留的主书")
            .setMessage("选中的书保留，其余书的进度将按章节标题对齐迁移过来，并从书架移除（不删除原文件）。")
            .setItems(items.toTypedArray()) { _, which ->
                val main = list[which]
                val slaves = list.filter { it.bookUrl != main.bookUrl }
                confirmMerge(main, slaves)
            }
            .setNegativeButton("取消", null)
            .show()
    }

    /** 确认合并 */
    private fun confirmMerge(main: Book, slaves: List<Book>) {
        androidx.appcompat.app.AlertDialog.Builder(this)
            .setTitle("确认合并")
            .setMessage(
                "保留《${main.originName.ifBlank { main.name }}》，其余 ${slaves.size} 本的进度将合并进来并从书架移除。\n原文件都不会被删除。"
            )
            .setPositiveButton("合并") { _, _ ->
                lifecycleScope.launch {
                    try {
                        val aligned = withContext(Dispatchers.IO) {
                            val mainChapters = appDb.bookChapterDao.getChapterList(main.bookUrl)
                            var matchedCount = 0
                            for (slave in slaves) {
                                val slaveChapters = appDb.bookChapterDao.getChapterList(slave.bookUrl)
                                val matched = mainChapters.firstOrNull { it.title == slave.durChapterTitle }
                                val newDurIndex = if (matched != null) {
                                    matchedCount++
                                    matched.index
                                } else if (slaveChapters.isNotEmpty() && mainChapters.isNotEmpty()) {
                                    val ratio = (slave.durChapterIndex + 1).toDouble() / (slaveChapters.size + 1)
                                    (ratio * mainChapters.size).toInt().coerceIn(0, mainChapters.size - 1)
                                } else 0
                                if (newDurIndex > main.durChapterIndex || matched != null) {
                                    main.durChapterIndex = newDurIndex
                                    main.durChapterPos = slave.durChapterPos
                                    main.durChapterTitle = mainChapters.getOrNull(newDurIndex)?.title
                                    main.durChapterTime = System.currentTimeMillis()
                                }
                                // 书签迁移：改挂主书名/作者（time 主键天然不冲突）
                                appDb.bookmarkDao.getByBook(slave.name, slave.author).forEach { mark ->
                                    appDb.bookmarkDao.insert(mark.copy(bookName = main.name, bookAuthor = main.author))
                                }
                                // 阅读时长迁移：按设备累加到主书记录（F10 热力图数据源）
                                val allRecords = appDb.readRecordDao.all
                                allRecords.filter { it.bookName == slave.name }.forEach { rec ->
                                    val mainRec = allRecords.firstOrNull {
                                        it.deviceId == rec.deviceId && it.bookName == main.name
                                    }
                                    appDb.readRecordDao.insert(
                                        ReadRecord(
                                            rec.deviceId, main.name,
                                            (mainRec?.readTime ?: 0L) + rec.readTime,
                                            maxOf(rec.lastRead, mainRec?.lastRead ?: 0L)
                                        )
                                    )
                                }
                                LocalBook.deleteBook(slave, false)
                            }
                            appDb.bookDao.update(main)
                            matchedCount > 0
                        }
                        rescan()
                        Toast.makeText(this@SimilarBooksActivity,
                            if (aligned) "合并完成，进度已按章节对齐"
                            else "合并完成（章节未精确匹配，已按比例换算）", Toast.LENGTH_SHORT).show()
                    } catch (e: Exception) {
                        Toast.makeText(this@SimilarBooksActivity,
                            "合并失败：${e.message ?: "未知错误"}", Toast.LENGTH_SHORT).show()
                    }
                }
            }
            .setNegativeButton("取消", null)
            .show()
    }
}
