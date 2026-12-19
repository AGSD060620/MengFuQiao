package com.ricardo.mengfuqiao.ui.passwords

import android.graphics.BitmapFactory
import android.util.Base64
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** 常用应用/公司图标库：品牌色 + 标志字，离线内置，不联网、不占包体。 */
data class BrandIcon(
    val name: String,
    val mark: String,
    val colorHex: Long,
    val category: String,
    val aliases: List<String> = emptyList()
)

object BrandIcons {
    val ALL: List<BrandIcon> = listOf(
        BrandIcon("Google", "G", 0xFF4285F4, "邮箱", listOf("谷歌", "gmail")),
        BrandIcon("OpenAI", "AI", 0xFF10A37F, "其他", listOf("chatgpt", "gpt")),
        BrandIcon("Binance", "◆", 0xFFF0B90B, "金融", listOf("币安")),
        BrandIcon("微信", "微", 0xFF07C160, "社交", listOf("wechat")),
        BrandIcon("QQ", "Q", 0xFF12B7F5, "社交"),
        BrandIcon("支付宝", "支", 0xFF1677FF, "金融", listOf("alipay")),
        BrandIcon("淘宝", "淘", 0xFFFF5000, "购物", listOf("taobao")),
        BrandIcon("天猫", "猫", 0xFFFF0036, "购物"),
        BrandIcon("京东", "京", 0xFFE1251B, "购物", listOf("jd")),
        BrandIcon("拼多多", "拼", 0xFFE02E24, "购物"),
        BrandIcon("Bilibili", "B", 0xFFFB7299, "视频", listOf("b站", "哔哩")),
        BrandIcon("抖音", "抖", 0xFF161823, "视频", listOf("tiktok")),
        BrandIcon("快手", "快", 0xFFFF4906, "视频"),
        BrandIcon("小红书", "红", 0xFFFF2442, "社交"),
        BrandIcon("微博", "微", 0xFFE6162D, "社交", listOf("weibo")),
        BrandIcon("知乎", "知", 0xFF0066FF, "社交"),
        BrandIcon("GitHub", "GH", 0xFF24292F, "开发", listOf("github")),
        BrandIcon("GitLab", "GL", 0xFFFC6D26, "开发"),
        BrandIcon("Steam", "S", 0xFF171A21, "游戏"),
        BrandIcon("Apple", "", 0xFF000000, "其他", listOf("苹果", "icloud", "apple id")),
        BrandIcon("Microsoft", "M", 0xFF00A4EF, "其他", listOf("微软", "outlook", "hotmail")),
        BrandIcon("Netflix", "N", 0xFFE50914, "视频", listOf("奈飞")),
        BrandIcon("X", "X", 0xFF000000, "社交", listOf("twitter", "推特")),
        BrandIcon("Telegram", "✈", 0xFF229ED9, "社交", listOf("电报", "tg")),
        BrandIcon("Discord", "D", 0xFF5865F2, "社交"),
        BrandIcon("WhatsApp", "W", 0xFF25D366, "社交"),
        BrandIcon("Facebook", "f", 0xFF1877F2, "社交", listOf("脸书")),
        BrandIcon("Instagram", "◎", 0xFFE1306C, "社交", listOf("ins")),
        BrandIcon("YouTube", "▶", 0xFFFF0000, "视频", listOf("油管")),
        BrandIcon("Amazon", "a", 0xFFFF9900, "购物", listOf("亚马逊")),
        BrandIcon("PayPal", "P", 0xFF003087, "金融"),
        BrandIcon("OKX", "OK", 0xFF000000, "金融", listOf("欧易")),
        BrandIcon("Coinbase", "C", 0xFF0052FF, "金融"),
        BrandIcon("工商银行", "工", 0xFFC7000B, "银行", listOf("工行", "icbc")),
        BrandIcon("建设银行", "建", 0xFF003B8E, "银行", listOf("建行", "ccb")),
        BrandIcon("农业银行", "农", 0xFF009174, "银行", listOf("农行", "abc")),
        BrandIcon("中国银行", "中", 0xFFA6093D, "银行", listOf("中行", "boc")),
        BrandIcon("招商银行", "招", 0xFFC7000B, "银行", listOf("招行", "cmb")),
        BrandIcon("交通银行", "交", 0xFF003087, "银行", listOf("交行")),
        BrandIcon("邮储银行", "邮", 0xFF007A3D, "银行"),
        BrandIcon("网易邮箱", "易", 0xFFD43D33, "邮箱", listOf("163", "126")),
        BrandIcon("QQ邮箱", "Q", 0xFF12B7F5, "邮箱"),
        BrandIcon("美团", "美", 0xFFFFC300, "生活"),
        BrandIcon("饿了么", "饿", 0xFF0097FF, "生活"),
        BrandIcon("滴滴", "滴", 0xFFFF7D41, "出行"),
        BrandIcon("高德地图", "高", 0xFF00A8E8, "出行"),
        BrandIcon("百度", "度", 0xFF2932E1, "其他", listOf("baidu")),
        BrandIcon("华为", "华", 0xFFCF0A2C, "其他", listOf("huawei")),
        BrandIcon("小米", "米", 0xFFFF6900, "其他", listOf("xiaomi", "mi")),
        BrandIcon("vivo", "v", 0xFF415FFF, "其他"),
        BrandIcon("OPPO", "O", 0xFF1BAA54, "其他"),
        BrandIcon("腾讯视频", "腾", 0xFFFF7A00, "视频"),
        BrandIcon("爱奇艺", "奇", 0xFF00BE06, "视频"),
        BrandIcon("网易云音乐", "云", 0xFFEC4141, "音乐"),
        BrandIcon("QQ音乐", "音", 0xFF31C27C, "音乐"),
        BrandIcon("12306", "铁", 0xFF2B7CD3, "出行", listOf("铁路")),
        BrandIcon("学信网", "学", 0xFF1B6AC9, "教育"),
        // ---- 阶段4 补齐常见缺口 ----
        BrandIcon("企业微信", "企", 0xFF2F6BFF, "工作", listOf("wecom")),
        BrandIcon("钉钉", "钉", 0xFF1677FF, "工作", listOf("dingtalk")),
        BrandIcon("飞书", "飞", 0xFF3370FF, "工作", listOf("lark", "feishu")),
        BrandIcon("闲鱼", "闲", 0xFFFFE60F, "购物", listOf("xianyu")),
        BrandIcon("携程", "携", 0xFF2577E3, "出行", listOf("ctrip", "trip.com")),
        BrandIcon("去哪儿", "哪", 0xFF00AFC7, "出行", listOf("qunar")),
        BrandIcon("中国移动", "移", 0xFF0085D0, "通讯", listOf("移动", "cmcc", "10086")),
        BrandIcon("中国联通", "联", 0xFFD6000F, "通讯", listOf("联通", "10010")),
        BrandIcon("中国电信", "电", 0xFF004EA2, "通讯", listOf("电信", "10000")),
        BrandIcon("平安银行", "平", 0xFFFF6900, "银行", listOf("平安", "pingan")),
        BrandIcon("浦发银行", "浦", 0xFF003087, "银行", listOf("浦发", "spdb")),
        BrandIcon("中信银行", "信", 0xFFC7000B, "银行", listOf("中信")),
        BrandIcon("民生银行", "民", 0xFF007A3D, "银行", listOf("民生")),
        BrandIcon("光大银行", "光", 0xFF6C2BD9, "银行", listOf("光大")),
        BrandIcon("兴业银行", "兴", 0xFF003B8E, "银行", listOf("兴业")),
        BrandIcon("Claude", "C", 0xFFD97757, "其他", listOf("anthropic")),
        BrandIcon("DeepSeek", "D", 0xFF4D6BFE, "其他", listOf("深度求索")),
        BrandIcon("豆包", "豆", 0xFF3B5BFF, "其他"),
        BrandIcon("通义千问", "通", 0xFF6C3CE9, "其他", listOf("通义", "qwen")),
        BrandIcon("夸克", "夸", 0xFF2B5CFF, "其他", listOf("quark")),
        BrandIcon("Spotify", "S", 0xFF1DB954, "音乐"),
        BrandIcon("Reddit", "R", 0xFFFF4500, "社交"),
        BrandIcon("Snapchat", "S", 0xFFF7D117, "社交"),
        BrandIcon("优酷", "优", 0xFF00A0E9, "视频", listOf("youku")),
        BrandIcon("芒果TV", "芒", 0xFFFF7A00, "视频", listOf("芒果")),
        BrandIcon("喜马拉雅", "喜", 0xFFF86442, "音乐", listOf("ximalaya")),
        BrandIcon("顺丰", "顺", 0xFF1A1A1A, "生活", listOf("顺丰速运", "sf-express")),
        BrandIcon("菜鸟", "菜", 0xFF1677FF, "生活", listOf("菜鸟裹裹")),
        BrandIcon("BOSS直聘", "B", 0xFF00BEBD, "工作", listOf("boss", "直聘")),
        BrandIcon("智联招聘", "智", 0xFF2B7CD3, "工作", listOf("智联")),
        BrandIcon("贝壳找房", "贝", 0xFF00AE66, "生活", listOf("贝壳", "链家")),
        BrandIcon("学习强国", "强", 0xFFC7000B, "教育"),
        BrandIcon("其他", "钥", 0xFF5D5D5D, "其他")
    )

    /**
     * 按标题匹配品牌：取命中的最长名称/别名，避免「企业微信」误配「微信」、
     * 「QQ邮箱」误配「QQ」等前缀包含误判。
     */
    fun match(title: String): BrandIcon? {
        val t = title.trim().lowercase()
        if (t.isEmpty()) return null
        var best: BrandIcon? = null
        var bestLen = 0
        for (b in ALL) {
            val terms = listOf(b.name) + b.aliases
            for (term in terms) {
                val needle = term.lowercase()
                if (needle.isNotEmpty() && t.contains(needle) && needle.length > bestLen) {
                    best = b
                    bestLen = needle.length
                }
            }
        }
        return best
    }
}

@Composable
fun BrandIconView(title: String, fallbackColorHex: String?, size: Dp = 52.dp, iconBase64: String? = null) {
    val customBitmap = androidx.compose.runtime.remember(iconBase64) {
        iconBase64?.let {
            runCatching {
                val bytes = Base64.decode(it, Base64.NO_WRAP)
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
            }.getOrNull()
        }
    }
    if (customBitmap != null) {
        Image(
            bitmap = customBitmap,
            contentDescription = title,
            contentScale = ContentScale.Crop,
            modifier = Modifier.size(size).clip(RoundedCornerShape(size / 4))
        )
        return
    }
    val brand = BrandIcons.match(title)
    val bg = brand?.let { Color(it.colorHex) }
        ?: fallbackColorHex?.removePrefix("#")?.toLongOrNull(16)?.let { Color(0xFF000000 or it) }
        ?: Color(0xFF5D5D5D)
    val mark = brand?.mark?.ifEmpty { "" }
        ?: title.trim().take(1).uppercase().ifEmpty { "钥" }
    Box(
        modifier = Modifier.size(size).clip(RoundedCornerShape(size / 4)).background(bg),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = mark,
            color = Color.White,
            fontWeight = FontWeight.Bold,
            fontSize = (size.value * if (mark.length > 1) 0.34f else 0.44f).sp
        )
    }
}
