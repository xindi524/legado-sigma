package io.legado.app.model.localBook

import android.net.Uri
import io.legado.app.utils.EncodingDetect
import splitties.init.appCtx
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream

/**
 * F9: 书籍元数据提取（详情页「提取元数据」入口，导入流程不调用）
 * 算法对齐 Readingo 广告检查同源思路：
 * TXT=读头部12KB→清广告串→压缩空行→取前1500字信息区→四级作者正则→书名《》→裸词有效性校验
 * EPUB=container.xml 定位 OPF→dc:title/dc:creator
 * 提取不到返回 null/空串，由上层文件名解析兜底，文件名始终显示在详情页"来源"。
 */
object BookMetaScan {

    private const val HEAD_BYTES = 12288
    private const val INFO_ZONE = 1500

    /** 信息区预清洗：广告串（Readingo 同款） */
    private val adPatterns = listOf(
        Regex("https?://\\S+"),
        Regex("\\bwww\\.\\S+"),
        Regex("QQ群[:：]?\\s*\\d+"),
        Regex("读者群[:：]?\\s*\\d+"),
        Regex("请收藏"),
        Regex("求收藏")
    )

    /** 作者提取：字数 2-20，排除各类括号引号标点 */
    private val authorRegex = Regex("作者[：:\\s]*([^\\(\\)（）》《\\[\\]【】\\-_,，。\\s]{2,20})")

    /** by 作者：中英文 2-20 字（\u4e00-\u9fff 中文区间） */
    private val byAuthorRegex = Regex("(?:^|[\\s_])by[\\s:：]*([A-Za-z0-9_\\-\u4e00-\u9fff]{2,20})")

    /** 书名：任意非贪婪《》 */
    private val bookNameRegex = Regex("《(.+?)》")

    /** 裸词黑名单（Readingo b() 校验同款）：这些词当书名=误识别 */
    private val bareWordBlacklist = setOf(
        "文案", "腹黑", "作者", "主角", "女主", "男主", "炮灰", "世界", "番外",
        "师尊", "都市", "觉醒", "快穿", "言情", "纯爱", "玄幻", "仙侠", "悬疑",
        "正文", "简介", "完结", "全本", "精校", "无错", "下载"
    )

    /** 复姓开头视为人物名而非书名 */
    private val compoundSurnames = listOf(
        "欧阳", "慕容", "上官", "东方", "皇甫", "公孙", "司空", "宇文", "司徒", "南宫"
    )

    /** 裸书名候选中的必含排除字 */
    private val bareWordForbiddenChars = setOf('的', '所')

    /** 返回 Triple(书名, 作者, 简介)，简介可能为空串；无法提取返回 null */
    fun scan(uri: Uri, fileName: String): Triple<String, String, String>? {
        return when {
            fileName.endsWith(".epub", true) -> runCatching { scanEpub(uri) }.getOrNull()
            fileName.endsWith(".txt", true) -> runCatching { scanTxt(uri, fileName) }.getOrNull()
            else -> null
        }
    }

    /** EPUB：META-INF/container.xml 定位 OPF → dc:title / dc:creator（两遍遍历） */
    private fun scanEpub(uri: Uri): Triple<String, String, String>? {
        var opfPath: String? = null
        appCtx.contentResolver.openInputStream(uri)?.use { input ->
            ZipInputStream(input).use { zip ->
                var entry: ZipEntry?
                while (opfPath == null) {
                    entry = zip.nextEntry ?: break
                    if (entry.name == "META-INF/container.xml") {
                        val xml = zip.readBytes().toString(Charsets.UTF_8)
                        opfPath = Regex("full-path=\"([^\"]+)\"").find(xml)?.groupValues?.get(1)
                    }
                }
            }
        } ?: return null
        val path = opfPath ?: return null

        var name: String? = null
        var author: String? = null
        var intro: String? = null
        appCtx.contentResolver.openInputStream(uri)?.use { input ->
            ZipInputStream(input).use { zip ->
                var entry: ZipEntry?
                while (name == null || author == null || intro == null) {
                    entry = zip.nextEntry ?: break
                    if (entry.name == path) {
                        val xml = zip.readBytes().toString(Charsets.UTF_8)
                        name = Regex("<dc:title[^>]*>([^<]+)</dc:title>")
                            .find(xml)?.groupValues?.get(1)?.trim()
                        author = Regex("<dc:creator[^>]*>([^<]+)</dc:creator>")
                            .find(xml)?.groupValues?.get(1)?.trim()
                        intro = Regex("<dc:description[^>]*>([\\s\\S]+?)</dc:description>")
                            .find(xml)?.groupValues?.get(1)?.trim()
                    }
                }
            }
        }
        if (name.isNullOrBlank() && author.isNullOrBlank()) return null
        return Triple(name ?: "", author ?: "", intro ?: "")
    }

    /** TXT：头部结构化解析（Readingo 算法移植） */
    private fun scanTxt(uri: Uri, fileName: String): Triple<String, String, String>? {
        val rawHead = readHead(uri) ?: return null

        // 预清洗：去 BOM → 删广告串 → 统一换行 → 压缩空行
        var head = rawHead.replace("\uFEFF", "")
        for (p in adPatterns) head = p.replace(head, "")
        head = head.replace("\r\n", "\n").replace("\r", "\n")
        head = Regex("\\n{2,}").replace(head, "\n").trim()
        val info = head.take(INFO_ZONE)
        val fileBase = fileName.substringBeforeLast(".")

        // 作者四级提取
        val author = sequenceOf(
            authorRegex.find(info)?.groupValues?.get(1),
            authorRegex.find(fileBase)?.groupValues?.get(1),
            byAuthorRegex.find(fileBase)?.groupValues?.get(1),
            byAuthorRegex.find(info)?.groupValues?.get(1)
        ).firstOrNull { v -> !v.isNullOrBlank() && isValidBareWord(v) }?.trim() ?: ""

        // 书名提取：文件名《》→ 信息区《》→ 文件名清洗兜底
        val name = bookNameRegex.find(fileBase)?.groupValues?.get(1)?.trim()
            ?: bookNameRegex.find(info)?.groupValues?.get(1)?.trim()
            ?: cleanBareName(fileBase)

        // 简介提取（Readingo 同款）："内容简介"/"[文案]"/"简介"标记行之后到正文起点之间的文本
        val intro = extractIntro(head)
        if (name.isBlank() && author.isBlank() && intro.isBlank()) return null
        return Triple(name, author, intro)
    }

    /** 正文起点（Readingo b 正则）：第一章/正文/(求收藏 */
    private val tocStartPatterns = listOf(
        Regex("\\n\\s*第[一二三四五六七八九十百千0-9]+[章回节]"),
        Regex("\\n\\s*正文"),
        Regex("\\n\\s*\\(.*?求收藏")
    )

    /** 简介标记 */
    private val introMarks = listOf("内容简介", "[文案]", "简介", "内容简介：", "简介：")

    /** 简介 = 标记行之后到正文起点之间的非空行拼接 */
    private fun extractIntro(head: String): String {
        var start = -1
        var markLen = 0
        for (mark in introMarks) {
            val idx = head.indexOf(mark)
            if (idx >= 0 && (start < 0 || idx < start)) {
                start = idx
                markLen = mark.length
            }
        }
        if (start < 0) return ""
        val after = head.substring(start + markLen)
        var end = after.length
        for (p in tocStartPatterns) {
            val m = p.find(after)
            if (m != null && m.range.first < end) end = m.range.first
        }
        return after.substring(0, end)
            .split('\n')
            .map { it.trim('　', ' ') }
            .filter { it.isNotBlank() }
            .joinToString("\n")
            .trim()
    }

    /** 读文件头并按检测编码解码 */
    private fun readHead(uri: Uri): String? {
        appCtx.contentResolver.openInputStream(uri)?.use { input ->
            val buffer = ByteArray(HEAD_BYTES)
            val len = input.read(buffer)
            if (len <= 0) return null
            val headBytes = buffer.copyOf(len)
            val charset = runCatching { EncodingDetect.getEncode(headBytes) }.getOrNull() ?: "UTF-8"
            val cs = runCatching { java.nio.charset.Charset.forName(charset) }.getOrDefault(Charsets.UTF_8)
            return String(headBytes, cs)
        }
        return null
    }

    /**
     * 裸词有效性校验（Readingo b() 思路）：
     * 纯中文 2-4 字的候选需要排除题材词/含"的所"字/复姓名字；
     * 其他形态（含英文、更长、带《》来源）直接放行
     */
    private fun isValidBareWord(v: String): Boolean {
        if (v.lowercase() in bareWordBlacklist) return false
        val pureCn = Regex("^[\\u4e00-\\u9fff]{2,4}$")
        if (!pureCn.matches(v)) return true
        if (v.any { it in bareWordForbiddenChars }) return false
        if (compoundSurnames.any { v.startsWith(it) }) return false
        return true
    }

    /**
     * 文件名裸书名兜底清洗（Readingo d() 思路）：
     * 去作者片段、去装饰尾巴（_|-|空格后缀）、截第一句
     */
    private fun cleanBareName(fileBase: String): String {
        var s = fileBase
        // 去掉文件名中的作者部分（作者：xx / by xx 及其后）
        s = s.replace(Regex("[（(【\\[]?(作者|by)[：:\\s].*$", RegexOption.IGNORE_CASE), "")
        // 去常见装饰后缀
        s = s.replace(Regex("[\\s_\\-]+(全本|精校|完本|无错|完结|TXT|txt).*$"), "")
        // 截第一句（在最后一个句末标点处截断，无标点全取）
        val m = Regex("[。？！!?]").find(s)
        if (m != null) s = s.substring(0, m.range.last + 1)
        s = s.trim('　', ' ', '_', '-', '·', '「', '」', '『', '』')
        return s
    }
}
