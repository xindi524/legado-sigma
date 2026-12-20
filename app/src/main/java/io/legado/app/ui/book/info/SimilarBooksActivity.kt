package io.legado.app.ui.book.info

import android.os.Bundle
import android.view.LayoutInflater
import android.view.MenuItem
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.Toolbar
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import io.legado.app.R
import io.legado.app.data.appDb
import io.legado.app.data.entities.Book
import io.legado.app.model.localBook.LocalBook
import io.legado.app.model.localBook.TextFile
import io.legado.app.ui.widget.image.CoverImageView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * F12: 查找相似书籍（参考 Readingo SimilarNameActivity）
 * 扫描全部本地书，按《》提取规则归组：提取后书名相同即视为相似（不要求 name+author 完全一致），
 * 如《金瓶梅 (多图)》与《金瓶梅 [兰陵笑笑生]》同组。
 * 用户自主选择组内保留哪一本为主书，其余书的进度/书签/阅读时长全部迁移后从书架移除（不删除原文件）。
 */
class SimilarBooksActivity : AppCompatActivity() {

    private var groups: List<Pair<String, List<Book>>> = emptyList()
    private var mainChoice = -1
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

    /** 组内选主书：自绘 RadioGroup（系统单选在部分主题下不可靠），列表显示书架书名 */
    private fun chooseMain(key: String, list: List<Book>) {
        mainChoice = -1
        val scroll = android.widget.ScrollView(this)
        val radioGroup = android.widget.RadioGroup(this)
        radioGroup.orientation = android.widget.LinearLayout.VERTICAL
        list.forEachIndexed { index, book ->
            val progress = if (book.totalChapterNum > 0)
                "${book.durChapterIndex + 1}/${book.totalChapterNum}" else "未读"
            val rb = android.widget.RadioButton(this).apply {
                id = index
                text = "${book.name}（${book.totalChapterNum}章，进度：$progress）"
                setPadding(paddingLeft, paddingTop + 12, paddingRight, paddingBottom + 12)
            }
            radioGroup.addView(rb)
        }
        radioGroup.setOnCheckedChangeListener { _, checkedId -> mainChoice = checkedId }
        scroll.addView(radioGroup)
        androidx.appcompat.app.AlertDialog.Builder(this)
            .setTitle("《$key》选择保留的主书")
            .setMessage("选中的书保留，其余书的进度/书签/阅读时长将迁移过来，并从书架移除（不删除原文件）。")
            .setView(scroll)
            .setPositiveButton("确认合并") { _, _ ->
                if (mainChoice >= 0 && mainChoice < list.size) {
                    confirmMerge(list[mainChoice], list.filterIndexed { i, _ -> i != mainChoice })
                } else {
                    Toast.makeText(this@SimilarBooksActivity, "请先选择一本保留的书", Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton("取消", null)
            .show()
    }

    /** 确认合并 */
    private fun confirmMerge(main: Book, slaves: List<Book>) {
        androidx.appcompat.app.AlertDialog.Builder(this)
            .setTitle("确认合并")
            .setMessage(
                "保留《${main.name}》，其余 ${slaves.size} 本的进度/书签/阅读时长将合并进来并从书架移除。\n原文件都不会被删除。"
            )
            .setPositiveButton("合并") { _, _ ->
                lifecycleScope.launch {
                    try {
                        val aligned = withContext(Dispatchers.IO) {
                            val mainChapters = appDb.bookChapterDao.getChapterList(main.bookUrl)
                            var matchedCount = 0
                            for (slave in slaves) {
                                // 主书详情沿用被替换书的封面/简介/作者（书名不变，保证书签/时长挂载一致）
                                main.author = slave.author
                                main.coverUrl = slave.coverUrl ?: main.coverUrl
                                main.customCoverUrl = slave.customCoverUrl ?: main.customCoverUrl
                                main.intro = slave.intro ?: main.intro
                                main.customIntro = slave.customIntro ?: main.customIntro
                                val slaveChapters = appDb.bookChapterDao.getChapterList(slave.bookUrl)
                                // 进度对齐三级：文字锚点（Readingo 同款思路，最准）→ 章节标题 → 比例换算
                                var newDurIndex = -1
                                var newDurPos = slave.durChapterPos
                                // 一级：文字锚点——从书当前读的正文片段在主书全文中搜索落点
                                val slaveCh = slaveChapters.getOrNull(slave.durChapterIndex)
                                if (slaveCh != null) {
                                    val slaveText = TextFile.getContent(slave, slaveCh)
                                    val anchorStart = (slave.durChapterPos - 20).coerceIn(0, (slaveText.length - 60).coerceAtLeast(0))
                                    val anchor = slaveText.substring(anchorStart, minOf(anchorStart + 60, slaveText.length))
                                        .replace(Regex("\\s+"), "")
                                    if (anchor.length >= 20) {
                                        outer@ for (ch in mainChapters) {
                                            val chText = TextFile.getContent(main, ch)
                                            val plain = chText.replace(Regex("\\s+"), "")
                                            val hit = plain.indexOf(anchor)
                                            if (hit >= 0) {
                                                newDurIndex = ch.index
                                                // 锚点命中的段落号作为段内位置
                                                val paraIdx = chText.split('\n')
                                                    .indexOfFirst { it.replace(Regex("\\s+"), "").contains(anchor) }
                                                if (paraIdx >= 0) newDurPos = paraIdx
                                                matchedCount++
                                                break@outer
                                            }
                                        }
                                    }
                                }
                                // 二级：章节标题精确匹配
                                if (newDurIndex < 0) {
                                    val matched = mainChapters.firstOrNull { it.title == slave.durChapterTitle }
                                    if (matched != null) {
                                        newDurIndex = matched.index
                                        matchedCount++
                                    }
                                }
                                // 三级：比例换算
                                if (newDurIndex < 0 && slaveChapters.isNotEmpty() && mainChapters.isNotEmpty()) {
                                    val ratio = (slave.durChapterIndex + 1).toDouble() / (slaveChapters.size + 1)
                                    newDurIndex = (ratio * mainChapters.size).toInt().coerceIn(0, mainChapters.size - 1)
                                }
                                // 进度取最深（章节号最大者），精确匹配也不回退已有进度
                                if (newDurIndex > main.durChapterIndex) {
                                    main.durChapterIndex = newDurIndex
                                    main.durChapterPos = newDurPos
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
                                        io.legado.app.data.entities.ReadRecord(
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

    /** 组列表适配器：卡片=组名+成员行（封面/文件名/章节数/进度），点击卡片进入选主书 */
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
            for (book in list) {
                val member = io.legado.app.databinding.ItemSimilarMemberBinding.inflate(layoutInflater)
                member.tvName.text = book.name
                val progress = if (book.totalChapterNum > 0)
                    "${book.durChapterIndex + 1}/${book.totalChapterNum}" else "未读"
                member.tvInfo.text = "${book.totalChapterNum}章 · 进度 $progress"
                member.ivCover.load(book, false, null, lifecycle)
                holder.binding.llMembers.addView(member.root)
                member.root.setOnClickListener { chooseMain(key, list) }
            }
            holder.binding.root.setOnClickListener { chooseMain(key, list) }
        }
    }
}
