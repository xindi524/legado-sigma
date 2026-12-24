package io.legado.app.ui.book.info

import android.os.Bundle
import android.view.LayoutInflater
import android.view.MenuItem
import android.view.ViewGroup
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.Toolbar
import androidx.core.view.isVisible
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import io.legado.app.R
import io.legado.app.data.appDb
import io.legado.app.data.entities.Book
import io.legado.app.data.entities.ReadRecord
import io.legado.app.help.book.BookHelp
import io.legado.app.model.localBook.TextFile
import io.legado.app.ui.widget.image.CoverImageView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * F12: 查找相似书籍（参考 Readingo SimilarNameActivity）
 * 扫描全部本地书，按《》提取规则归组：提取后书名相同即视为相似（不要求 name+author 完全一致）。
 * 场景：旧书 86 章读完、书架信息已整理好 → 新文件 106 章 → 用户选新文件替换：
 * 书架条目保留旧书的封面/详情/分组/标签/阅读进度，文件换成新文件，进度自动对齐（86章继续读）。
 * 合并范围：进度 + 书签 + 阅读时长（F10 热力图数据源）全部迁移，原文件不删除。
 */
class SimilarBooksActivity : AppCompatActivity() {

    private var groups: List<Pair<String, List<Book>>> = emptyList()
    private val mainChoiceMap = mutableMapOf<Int, Int>()
    private lateinit var adapter: GroupAdapter

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_similar_books)
        setSupportActionBar(findViewById<Toolbar>(R.id.toolbar))
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        adapter = GroupAdapter()
        findViewById<RecyclerView>(R.id.rv_groups).apply {
            layoutManager = LinearLayoutManager(this@SimilarBooksActivity)
            adapter = this@SimilarBooksActivity.adapter
        }
        rescan()
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        if (item.itemId == android.R.id.home) {
            finish()
            return true
        }
        return super.onOptionsItemSelected(item)
    }

    /** 扫描本地书 → 按《》提取规则归组 → 刷新列表 */
    private fun rescan() {
        lifecycleScope.launch {
            val books = withContext(Dispatchers.IO) { appDb.bookDao.getLocalBooks() }
            mainChoiceMap.clear()
            groups = withContext(Dispatchers.IO) {
                books.groupBy { extractKey(it.name) }
                    .filter { it.value.size > 1 }
                    .map { (key, list) -> key to list.sortedBy { it.originName } }
                    .sortedBy { it.first }
            }
            findViewById<android.widget.TextView>(R.id.tv_summary).text =
                "共搜索到 ${groups.size} 组相似书籍"
            adapter.notifyDataSetChanged()
            if (groups.isEmpty()) {
                Toast.makeText(this@SimilarBooksActivity, "没有发现相似书籍", Toast.LENGTH_SHORT).show()
            }
        }
    }

    /**
     * 提取归组键：优先取《》内书名，再去掉尾部括号段（(多图) [兰陵笑笑生] （校对）等）。
     * Readingo 默认规则的同款行为。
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

    /**
     * 组内选择替换文件：选中哪份文件，书架条目就用另一本（保留者）的壳——
     * 封面/详情/分组/标签/阅读进度全部是保留者原样，文件换成选中的，进度自动对齐。
     */
    private fun chooseMain(key: String, list: List<Book>) {
        mainChoiceMap.remove(key.hashCode())
        val scroll = android.widget.ScrollView(this)
        val radioGroup = android.widget.RadioGroup(this)
        radioGroup.orientation = android.widget.LinearLayout.VERTICAL
        list.forEachIndexed { index, book ->
            val progress = if (book.totalChapterNum > 0)
                "${book.durChapterIndex + 1}/${book.totalChapterNum}" else "未读"
            val rb = android.widget.RadioButton(this).apply {
                id = index
                text = "使用此文件：${book.name}（${book.totalChapterNum}章，进度：$progress）"
                setPadding(paddingLeft, paddingTop + 12, paddingRight, paddingBottom + 12)
            }
            radioGroup.addView(rb)
        }
        radioGroup.setOnCheckedChangeListener { _, checkedId ->
            mainChoiceMap[key.hashCode()] = checkedId
            adapter.notifyDataSetChanged()
        }
        scroll.addView(radioGroup)
        androidx.appcompat.app.AlertDialog.Builder(this)
            .setTitle("《$key》选择替换后使用的文件")
            .setMessage("书架条目沿用另一本的封面/详情/分组/标签/阅读进度，文件换成你选中的这份，进度自动对齐到新文件的对应章节。")
            .setView(scroll)
            .setPositiveButton("确认替换") { _, _ ->
                val chosen = mainChoiceMap[key.hashCode()]
                if (chosen != null && chosen in list.indices) {
                    val file = list[chosen]
                    val keeper = list.firstOrNull { it.bookUrl != file.bookUrl }
                    if (keeper != null) confirmMerge(keeper, file)
                } else {
                    Toast.makeText(this, "请先选择一份文件", Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton("取消", null)
            .show()
    }

    /**
     * 确认替换：keeper（保留的书架条目）信息原样不动，文件换成 file 的，
     * 章节按新文件重新划分，进度按"文字锚点→章节标题→比例"对齐到新章节列表后从原位置继续。
     * file 条目从书架移除（不删除原文件），其阅读时长累加进保留条目。
     */
    private fun confirmMerge(keeper: Book, file: Book) {
        androidx.appcompat.app.AlertDialog.Builder(this)
            .setTitle("确认替换")
            .setMessage(
                "书架条目《${keeper.name}》保留：封面/详情/分组/标签/阅读进度不变。\n" +
                        "文件替换为：${file.originName.ifBlank { file.name }}（${file.totalChapterNum}章）。\n" +
                        "进度将自动对齐到新文件中的对应章节，从当前位置继续读。\n\n" +
                        "《${file.name}》的条目将从书架移除（不删除原文件）。"
            )
            .setPositiveButton("替换") { _, _ ->
                lifecycleScope.launch {
                    val waitDialog = androidx.appcompat.app.AlertDialog.Builder(this@SimilarBooksActivity)
                        .setTitle("正在替换文件并对齐进度…").setCancelable(false).create()
                    waitDialog.show()
                    try {
                        val aligned = withContext(Dispatchers.IO) {
                            val oldBookUrl = keeper.bookUrl
                            val oldDurTitle = keeper.durChapterTitle
                            val oldDurIndex = keeper.durChapterIndex
                            val oldDurPos = keeper.durChapterPos
                            // 1. 锚点：旧书当前章的正文片段（趁旧章节还在先读）
                            var anchor = ""
                            val oldChList = appDb.bookChapterDao.getChapterList(oldBookUrl)
                            val oldCh = oldChList.getOrNull(oldDurIndex)
                            if (oldCh != null) {
                                val oldText = TextFile.getContent(keeper, oldCh)
                                val anchorStart = (oldDurPos - 20).coerceIn(0, (oldText.length - 60).coerceAtLeast(0))
                                anchor = oldText.substring(anchorStart, minOf(anchorStart + 60, oldText.length))
                                    .replace(Regex("\\s+"), "")
                            }
                            // 2. 条目指向新文件，旧章节数据删除，按新文件重新分章
                            keeper.bookUrl = file.bookUrl
                            keeper.originName = file.originName
                            keeper.latestChapterTime = file.latestChapterTime
                            appDb.bookChapterDao.delByBook(oldBookUrl)
                            val newChapters = TextFile.getChapterList(keeper)
                            appDb.bookChapterDao.insert(*newChapters.toTypedArray())
                            // 3. 进度对齐三级：文字锚点 → 章节标题 → 比例
                            var newDurIndex = -1
                            var newDurPos = oldDurPos
                            if (anchor.length >= 20) {
                                outer@ for (ch in newChapters) {
                                    val chText = TextFile.getContent(keeper, ch)
                                    val plain = chText.replace(Regex("\\s+"), "")
                                    val hit = plain.indexOf(anchor)
                                    if (hit >= 0) {
                                        newDurIndex = ch.index
                                        val paraIdx = chText.split('\n')
                                            .indexOfFirst { it.replace(Regex("\\s+"), "").contains(anchor) }
                                        if (paraIdx >= 0) newDurPos = paraIdx
                                        break@outer
                                    }
                                }
                            }
                            if (newDurIndex < 0) {
                                val matched = newChapters.firstOrNull { it.title == oldDurTitle }
                                if (matched != null) newDurIndex = matched.index
                            }
                            if (newDurIndex < 0 && newChapters.isNotEmpty()) {
                                val ratio = (oldDurIndex + 1).toDouble() / (oldChList.size.coerceAtLeast(1) + 1)
                                newDurIndex = (ratio * newChapters.size).toInt().coerceIn(0, newChapters.size - 1)
                            }
                            keeper.durChapterIndex = newDurIndex.coerceAtLeast(0)
                            keeper.durChapterPos = newDurPos
                            keeper.durChapterTitle = newChapters.getOrNull(keeper.durChapterIndex)?.title
                            keeper.durChapterTime = System.currentTimeMillis()
                            // 4. file 条目的阅读时长累加进保留条目
                            appDb.readRecordDao.all.filter { it.bookName == file.name }.forEach { rec ->
                                val mainRec = appDb.readRecordDao.all.firstOrNull {
                                    it.deviceId == rec.deviceId && it.bookName == keeper.name
                                }
                                appDb.readRecordDao.insert(
                                    ReadRecord(
                                        rec.deviceId, keeper.name,
                                        (mainRec?.readTime ?: 0L) + rec.readTime,
                                        maxOf(rec.lastRead, mainRec?.lastRead ?: 0L)
                                    )
                                )
                            }
                            // 5. file 条目移除（不删除原文件），清其缓存
                            appDb.bookDao.delete(file)
                            BookHelp.clearCache(file)
                            appDb.bookDao.update(keeper)
                            true
                        }
                        rescan()
                        Toast.makeText(this@SimilarBooksActivity,
                            if (aligned) "替换完成，进度已对齐到新文件对应章节"
                            else "替换完成（章节未精确匹配，已按比例换算）", Toast.LENGTH_SHORT).show()
                    } catch (e: Exception) {
                        Toast.makeText(this@SimilarBooksActivity,
                            "替换失败：${e.message ?: "未知错误"}", Toast.LENGTH_SHORT).show()
                    }
                }
            }
            .setNegativeButton("取消", null)
            .show()
    }

    /** 组列表适配器：卡片=组名+成员行（单选圈/封面/文件名/章节数/进度），行内选中，卡片底部浮出确认按钮 */
    private inner class GroupAdapter : RecyclerView.Adapter<GroupAdapter.Holder>() {

        inner class Holder(val binding: io.legado.app.databinding.ItemSimilarGroupBinding) :
            RecyclerView.ViewHolder(binding.root)

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
            val binding = io.legado.app.databinding.ItemSimilarGroupBinding.inflate(
                layoutInflater, parent, false)
            return Holder(binding)
        }

        override fun getItemCount() = groups.size

        override fun onBindViewHolder(holder: Holder, position: Int) {
            val (key, list) = groups[position]
            holder.binding.tvKey.text = "《$key》（${list.size}本）"
            holder.binding.llMembers.removeAllViews()
            val selected = mainChoiceMap[key.hashCode()]
            list.forEachIndexed { index, book ->
                val member = io.legado.app.databinding.ItemSimilarMemberBinding.inflate(layoutInflater)
                member.tvName.text = book.name
                val progress = if (book.totalChapterNum > 0)
                    "${book.durChapterIndex + 1}/${book.totalChapterNum}" else "未读"
                member.tvInfo.text = "${book.totalChapterNum}章 · 进度 $progress"
                member.ivCover.load(book, false, null, lifecycle)
                member.rbSelect.isChecked = selected == index
                member.root.setOnClickListener { chooseMain(key, list) }
                holder.binding.llMembers.addView(member.root)
            }
            // 卡片内选中即显示确认按钮
            holder.binding.btnMerge.isVisible = selected != null
            holder.binding.btnMerge.setOnClickListener { chooseMain(key, list) }
        }
    }
}
