package com.ricardo.mengfuqiao.ui.passwords

import android.graphics.BitmapFactory
import android.util.Base64
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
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

/**
 * 常用应用/公司图标库：真实品牌 logo 离线内置（Simple Icons CC0 +
 * theSVG MIT 图标库，商标仅作标识用途），无 logo 时回退品牌色标志字。
 * 编号（id）为稳定标识：备份保存编号，导入后按编号对应恢复图标。
 */
data class BrandIcon(
    /** 稳定图标编号：写入备份，永不重排/复用；新增品牌只追加新编号 */
    val id: Int,
    val name: String,
    val mark: String,
    val colorHex: Long,
    val category: String,
    val aliases: List<String> = emptyList(),
    /** 真实品牌 logo 的图标库 slug（见 BrandLogoData），为空时用品牌色标志字 */
    val slug: String? = null
)

object BrandIcons {
    val ALL: List<BrandIcon> = listOf(
        BrandIcon(1001, "Google", "G", 0xFF4285F4, "邮箱", listOf("谷歌", "gmail"), slug = "google"),
        BrandIcon(1002, "OpenAI", "AI", 0xFF10A37F, "其他", listOf("chatgpt", "gpt"), slug = "openai-chatgpt/mono"),
        BrandIcon(1003, "Binance", "◆", 0xFFF0B90B, "金融", listOf("币安"), slug = "binance"),
        BrandIcon(1004, "微信", "微", 0xFF07C160, "社交", listOf("wechat"), slug = "wechat"),
        BrandIcon(1005, "QQ", "Q", 0xFF12B7F5, "社交", slug = "qq"),
        BrandIcon(1006, "支付宝", "支", 0xFF1677FF, "金融", listOf("alipay"), slug = "alipay"),
        BrandIcon(1007, "淘宝", "淘", 0xFFFF5000, "购物", listOf("taobao"), slug = "taobao"),
        BrandIcon(1008, "天猫", "猫", 0xFFFF0036, "购物"),
        BrandIcon(1009, "京东", "京", 0xFFE1251B, "购物", listOf("jd")),
        BrandIcon(1010, "拼多多", "拼", 0xFFE02E24, "购物"),
        BrandIcon(1011, "Bilibili", "B", 0xFFFB7299, "视频", listOf("b站", "哔哩"), slug = "bilibili"),
        BrandIcon(1012, "抖音", "抖", 0xFF161823, "视频", listOf("tiktok"), slug = "tiktok"),
        BrandIcon(1013, "快手", "快", 0xFFFF4906, "视频", slug = "kuaishou"),
        BrandIcon(1014, "小红书", "红", 0xFFFF2442, "社交", slug = "xiaohongshu"),
        BrandIcon(1015, "微博", "微", 0xFFE6162D, "社交", listOf("weibo"), slug = "sinaweibo"),
        BrandIcon(1016, "知乎", "知", 0xFF0066FF, "社交", slug = "zhihu"),
        BrandIcon(1017, "GitHub", "GH", 0xFF24292F, "开发", listOf("github"), slug = "github"),
        BrandIcon(1018, "GitLab", "GL", 0xFFFC6D26, "开发", slug = "gitlab"),
        BrandIcon(1019, "Steam", "S", 0xFF171A21, "游戏", slug = "steam"),
        BrandIcon(1020, "Apple", "", 0xFF000000, "其他", listOf("苹果", "icloud", "apple id"), slug = "apple"),
        BrandIcon(1021, "Microsoft", "M", 0xFF00A4EF, "其他", listOf("微软", "outlook", "hotmail"), slug = "microsoft"),
        BrandIcon(1022, "Netflix", "N", 0xFFE50914, "视频", listOf("奈飞"), slug = "netflix"),
        BrandIcon(1023, "X", "X", 0xFF000000, "社交", listOf("twitter", "推特"), slug = "x"),
        BrandIcon(1024, "Telegram", "✈", 0xFF229ED9, "社交", listOf("电报", "tg"), slug = "telegram"),
        BrandIcon(1025, "Discord", "D", 0xFF5865F2, "社交", slug = "discord"),
        BrandIcon(1026, "WhatsApp", "W", 0xFF25D366, "社交", slug = "whatsapp"),
        BrandIcon(1027, "Facebook", "f", 0xFF1877F2, "社交", listOf("脸书"), slug = "facebook"),
        BrandIcon(1028, "Instagram", "◎", 0xFFE1306C, "社交", listOf("ins"), slug = "instagram"),
        BrandIcon(1029, "YouTube", "▶", 0xFFFF0000, "视频", listOf("油管"), slug = "youtube"),
        BrandIcon(1030, "Amazon", "a", 0xFFFF9900, "购物", listOf("亚马逊"), slug = "amazon"),
        BrandIcon(1031, "PayPal", "P", 0xFF003087, "金融", slug = "paypal"),
        BrandIcon(1032, "OKX", "OK", 0xFF000000, "金融", listOf("欧易"), slug = "okx"),
        BrandIcon(1033, "Coinbase", "C", 0xFF0052FF, "金融", slug = "coinbase"),
        BrandIcon(1034, "工商银行", "工", 0xFFC7000B, "银行", listOf("工行", "icbc")),
        BrandIcon(1035, "建设银行", "建", 0xFF003B8E, "银行", listOf("建行", "ccb")),
        BrandIcon(1036, "农业银行", "农", 0xFF009174, "银行", listOf("农行", "abc")),
        BrandIcon(1037, "中国银行", "中", 0xFFA6093D, "银行", listOf("中行", "boc")),
        BrandIcon(1038, "招商银行", "招", 0xFFC7000B, "银行", listOf("招行", "cmb")),
        BrandIcon(1039, "交通银行", "交", 0xFF003087, "银行", listOf("交行")),
        BrandIcon(1040, "邮储银行", "邮", 0xFF007A3D, "银行"),
        BrandIcon(1041, "网易邮箱", "易", 0xFFD43D33, "邮箱", listOf("163", "126"), slug = "netease-cloud-music"),
        BrandIcon(1042, "QQ邮箱", "Q", 0xFF12B7F5, "邮箱"),
        BrandIcon(1043, "美团", "美", 0xFFFFC300, "生活", slug = "meituan"),
        BrandIcon(1044, "饿了么", "饿", 0xFF0097FF, "生活"),
        BrandIcon(1045, "滴滴", "滴", 0xFFFF7D41, "出行"),
        BrandIcon(1046, "高德地图", "高", 0xFF00A8E8, "出行"),
        BrandIcon(1047, "百度", "度", 0xFF2932E1, "其他", listOf("baidu"), slug = "baidu"),
        BrandIcon(1048, "华为", "华", 0xFFCF0A2C, "其他", listOf("huawei"), slug = "huawei"),
        BrandIcon(1049, "小米", "米", 0xFFFF6900, "其他", listOf("xiaomi", "mi"), slug = "xiaomi"),
        BrandIcon(1050, "vivo", "v", 0xFF415FFF, "其他", slug = "vivo"),
        BrandIcon(1051, "OPPO", "O", 0xFF1BAA54, "其他", slug = "oppo"),
        BrandIcon(1052, "腾讯视频", "腾", 0xFFFF7A00, "视频"),
        BrandIcon(1053, "爱奇艺", "奇", 0xFF00BE06, "视频"),
        BrandIcon(1054, "网易云音乐", "云", 0xFFEC4141, "音乐", slug = "neteasecloudmusic"),
        BrandIcon(1055, "QQ音乐", "音", 0xFF31C27C, "音乐"),
        BrandIcon(1056, "12306", "铁", 0xFF2B7CD3, "出行", listOf("铁路"), slug = "china-railway"),
        BrandIcon(1057, "学信网", "学", 0xFF1B6AC9, "教育"),
        BrandIcon(1058, "企业微信", "企", 0xFF2F6BFF, "工作", listOf("wecom")),
        BrandIcon(1059, "钉钉", "钉", 0xFF1677FF, "工作", listOf("dingtalk")),
        BrandIcon(1060, "飞书", "飞", 0xFF3370FF, "工作", listOf("lark", "feishu"), slug = "lark-badge"),
        BrandIcon(1061, "闲鱼", "闲", 0xFFFFE60F, "购物", listOf("xianyu")),
        BrandIcon(1062, "携程", "携", 0xFF2577E3, "出行", listOf("ctrip", "trip.com")),
        BrandIcon(1063, "去哪儿", "哪", 0xFF00AFC7, "出行", listOf("qunar")),
        BrandIcon(1064, "中国移动", "移", 0xFF0085D0, "通讯", listOf("移动", "cmcc", "10086")),
        BrandIcon(1065, "中国联通", "联", 0xFFD6000F, "通讯", listOf("联通", "10010")),
        BrandIcon(1066, "中国电信", "电", 0xFF004EA2, "通讯", listOf("电信", "10000")),
        BrandIcon(1067, "平安银行", "平", 0xFFFF6900, "银行", listOf("平安", "pingan")),
        BrandIcon(1068, "浦发银行", "浦", 0xFF003087, "银行", listOf("浦发", "spdb")),
        BrandIcon(1069, "中信银行", "信", 0xFFC7000B, "银行", listOf("中信")),
        BrandIcon(1070, "民生银行", "民", 0xFF007A3D, "银行", listOf("民生")),
        BrandIcon(1071, "光大银行", "光", 0xFF6C2BD9, "银行", listOf("光大")),
        BrandIcon(1072, "兴业银行", "兴", 0xFF003B8E, "银行", listOf("兴业")),
        BrandIcon(1073, "Claude", "C", 0xFFD97757, "其他", listOf("anthropic"), slug = "claude"),
        BrandIcon(1074, "DeepSeek", "D", 0xFF4D6BFE, "其他", listOf("深度求索"), slug = "deepseek"),
        BrandIcon(1075, "豆包", "豆", 0xFF3B5BFF, "其他", slug = "doubao/color"),
        BrandIcon(1076, "通义千问", "通", 0xFF6C3CE9, "其他", listOf("通义", "qwen"), slug = "qwen"),
        BrandIcon(1077, "夸克", "夸", 0xFF2B5CFF, "其他", listOf("quark")),
        BrandIcon(1078, "Spotify", "S", 0xFF1DB954, "音乐", slug = "spotify"),
        BrandIcon(1079, "Reddit", "R", 0xFFFF4500, "社交", slug = "reddit"),
        BrandIcon(1080, "Snapchat", "S", 0xFFF7D117, "社交", slug = "snapchat"),
        BrandIcon(1081, "优酷", "优", 0xFF00A0E9, "视频", listOf("youku")),
        BrandIcon(1082, "芒果TV", "芒", 0xFFFF7A00, "视频", listOf("芒果")),
        BrandIcon(1083, "喜马拉雅", "喜", 0xFFF86442, "音乐", listOf("ximalaya")),
        BrandIcon(1084, "顺丰", "顺", 0xFF1A1A1A, "生活", listOf("顺丰速运", "sf-express")),
        BrandIcon(1085, "菜鸟", "菜", 0xFF1677FF, "生活", listOf("菜鸟裹裹")),
        BrandIcon(1086, "BOSS直聘", "B", 0xFF00BEBD, "工作", listOf("boss", "直聘")),
        BrandIcon(1087, "智联招聘", "智", 0xFF2B7CD3, "工作", listOf("智联")),
        BrandIcon(1088, "贝壳找房", "贝", 0xFF00AE66, "生活", listOf("贝壳", "链家")),
        BrandIcon(1089, "学习强国", "强", 0xFFC7000B, "教育"),
        BrandIcon(1090, "Bybit", "BY", 0xFFF7A600, "金融", slug = "bybit"),
        BrandIcon(1091, "Epic Games", "E", 0xFF313131, "游戏", listOf("epic"), slug = "epicgames"),
        BrandIcon(1092, "KuCoin", "K", 0xFF01BC8D, "金融", listOf("库币"), slug = "kucoin"),
        BrandIcon(1093, "Twitch", "T", 0xFF9146FF, "视频", slug = "twitch"),
        BrandIcon(1094, "PlayStation", "PS", 0xFF0070D1, "游戏", listOf("psn"), slug = "playstation"),
        BrandIcon(1095, "Nintendo", "N", 0xFFE60012, "游戏", listOf("任天堂"), slug = "nintendo"),
        BrandIcon(1096, "Xbox", "X", 0xFF107C10, "游戏", slug = "xbox"),
        BrandIcon(1097, "LinkedIn", "in", 0xFF0A66C2, "社交", listOf("领英"), slug = "linkedin"),
        BrandIcon(1098, "Adobe", "A", 0xFFFF0000, "其他", slug = "adobe"),
        BrandIcon(1099, "Zoom", "Z", 0xFF0B5CFF, "工作", slug = "zoom"),
        BrandIcon(1100, "Notion", "N", 0xFF000000, "工作", slug = "notion"),
        BrandIcon(1101, "Dropbox", "D", 0xFF0061FF, "其他", slug = "dropbox"),
        BrandIcon(1102, "Proton", "P", 0xFF6D4AFF, "邮箱", listOf("protonmail"), slug = "proton"),
        BrandIcon(1103, "Bitwarden", "B", 0xFF175DDC, "其他", slug = "bitwarden"),
        BrandIcon(1104, "1Password", "1P", 0xFF0572EC, "其他", slug = "1password"),
        BrandIcon(1105, "LastPass", "L", 0xFFD32D27, "其他", slug = "lastpass"),
        BrandIcon(1106, "Signal", "S", 0xFF3A76F0, "社交", slug = "signal"),
        BrandIcon(1107, "LINE", "L", 0xFF00C300, "社交", slug = "line"),
        BrandIcon(1108, "KakaoTalk", "K", 0xFFFFE812, "社交", listOf("kakao"), slug = "kakaotalk"),
        BrandIcon(1109, "Airbnb", "A", 0xFFFF5A5F, "出行", listOf("爱彼迎"), slug = "airbnb"),
        BrandIcon(1110, "Uber", "U", 0xFF000000, "出行", listOf("优步"), slug = "uber"),
        BrandIcon(1111, "Booking.com", "B", 0xFF003580, "出行", listOf("booking", "缤客"), slug = "bookingdotcom"),
        BrandIcon(1112, "Wise", "W", 0xFF9FE870, "金融", slug = "wise"),
        BrandIcon(1113, "Revolut", "R", 0xFF191C1F, "金融", slug = "revolut"),
        BrandIcon(1114, "Robinhood", "R", 0xFF00C805, "金融", slug = "robinhood"),
        BrandIcon(1115, "OpenSea", "O", 0xFF2081E2, "金融", slug = "opensea"),
        BrandIcon(1116, "Riot Games", "R", 0xFFD32936, "游戏", listOf("riot", "拳头"), slug = "riotgames"),
        BrandIcon(1117, "EA", "EA", 0xFF000000, "游戏", listOf("艺电"), slug = "ea"),
        BrandIcon(1118, "Ubisoft", "U", 0xFF000000, "游戏", listOf("育碧"), slug = "ubisoft"),
        BrandIcon(1119, "Android", "A", 0xFF34A853, "其他", listOf("安卓"), slug = "android"),
        BrandIcon(1120, "Docker", "D", 0xFF2496ED, "开发", slug = "docker"),
        BrandIcon(1121, "Cloudflare", "CF", 0xFFF38020, "开发", slug = "cloudflare"),
        BrandIcon(1122, "DigitalOcean", "DO", 0xFF0080FF, "开发", slug = "digitalocean"),
        BrandIcon(1123, "Vultr", "V", 0xFF007BFC, "开发", slug = "vultr"),
        BrandIcon(1124, "WordPress", "W", 0xFF21759B, "开发", slug = "wordpress"),
        BrandIcon(1125, "Wikipedia", "W", 0xFF000000, "其他", listOf("维基百科"), slug = "wikipedia"),
        BrandIcon(1126, "Firefox", "F", 0xFFFF7139, "其他", listOf("火狐"), slug = "firefox"),
        BrandIcon(1127, "Brave", "B", 0xFFFB542B, "其他", slug = "brave"),
        BrandIcon(1128, "Opera", "O", 0xFFFF1B2D, "其他", slug = "opera"),
        BrandIcon(1129, "Viber", "V", 0xFF7360F2, "社交", slug = "viber"),
        BrandIcon(1130, "Threads", "@", 0xFF000000, "社交", slug = "threads"),
        BrandIcon(1131, "Pinterest", "P", 0xFFBD081C, "社交", slug = "pinterest"),
        BrandIcon(1132, "Tumblr", "t", 0xFF36465D, "社交", slug = "tumblr"),
        BrandIcon(1133, "SoundCloud", "SC", 0xFFFF5500, "音乐", slug = "soundcloud"),
        BrandIcon(1134, "Vimeo", "V", 0xFF1AB7EA, "视频", slug = "vimeo"),
        BrandIcon(1135, "Authy", "A", 0xFFEC1C24, "其他", slug = "authy"),
        BrandIcon(1136, "Google Authenticator", "GA", 0xFF4285F4, "其他", listOf("谷歌验证器"), slug = "googleauthenticator"),
        BrandIcon(1137, "Slack", "S", 0xFF4A154B, "工作", slug = "slack"),
        BrandIcon(1138, "Trello", "T", 0xFF0052CC, "工作", slug = "trello"),
        BrandIcon(1139, "Asana", "A", 0xFFF06A6A, "工作", slug = "asana"),
        BrandIcon(1140, "Jira", "J", 0xFF0052CC, "工作", slug = "jira"),
        BrandIcon(1141, "Figma", "F", 0xFFF24E1E, "工作", slug = "figma"),
        BrandIcon(1142, "Canva", "C", 0xFF00C4CC, "工作", slug = "canva"),
        BrandIcon(1143, "Shopify", "S", 0xFF7AB55C, "购物", slug = "shopify"),
        BrandIcon(1144, "Stripe", "S", 0xFF635BFF, "金融", slug = "stripe"),
        BrandIcon(1145, "Venmo", "V", 0xFF008CFF, "金融", slug = "venmo"),
        BrandIcon(1146, "Cash App", "C", 0xFF00D632, "金融", listOf("cashapp"), slug = "cashapp"),
        BrandIcon(1147, "eBay", "e", 0xFFE53238, "购物", slug = "ebay"),
        BrandIcon(1148, "Etsy", "E", 0xFFF1641E, "购物", slug = "etsy"),
        BrandIcon(1149, "Target", "T", 0xFFCC0000, "购物", slug = "target"),
        BrandIcon(1150, "IKEA", "I", 0xFF0058A3, "购物", listOf("宜家"), slug = "ikea"),
        BrandIcon(1151, "Nike", "N", 0xFF111111, "购物", listOf("耐克"), slug = "nike"),
        BrandIcon(1152, "Adidas", "A", 0xFF000000, "购物", listOf("阿迪达斯"), slug = "adidas"),
        BrandIcon(1153, "Starbucks", "S", 0xFF00704A, "生活", listOf("星巴克"), slug = "starbucks"),
        BrandIcon(1154, "McDonald's", "M", 0xFFFFC72C, "生活", listOf("麦当劳"), slug = "mcdonalds"),
        BrandIcon(1155, "Gate.io", "G", 0xFF2354E6, "金融", listOf("gate", "芝麻开门")),
        BrandIcon(1156, "Kraken", "K", 0xFF5741D9, "金融", slug = "kraken"),
        BrandIcon(1157, "HTX", "H", 0xFF1B5AF9, "金融", listOf("火币", "huobi")),
        BrandIcon(1158, "Bitget", "B", 0xFF00F0FF, "金融"),
        BrandIcon(1159, "其他", "钥", 0xFF5D5D5D, "其他"),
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
                if (needle.isNotEmpty() && (needle.length >= 2 || t == needle) &&
                    t.contains(needle) && needle.length > bestLen) {
                    best = b
                    bestLen = needle.length
                }
            }
        }
        return best
    }
    fun byId(id: Int?): BrandIcon? = id?.let { wanted -> ALL.firstOrNull { it.id == wanted } }

    /**
     * 按外部图标名匹配编号（Stratum 备份的 Icon 字段，如 "google"、
     * "binance"、"epic-games"）：先精确比 slug/名称/别名（忽略大小写与
     * 空格/连字符/下划线/点），再退回标题包含匹配。
     */
    fun matchIconName(iconName: String?): BrandIcon? {
        val raw = iconName?.trim()?.removePrefix("@")?.lowercase().orEmpty()
        if (raw.isEmpty()) return null
        fun norm(v: String) = v.lowercase().filter { it.isLetterOrDigit() }
        val target = norm(raw)
        if (target.isEmpty()) return null
        for (b in ALL) {
            val terms = listOfNotNull(b.slug, b.name) + b.aliases
            if (terms.any { norm(it) == target }) return b
        }
        return match(raw)
    }
}


private val logoBitmapCache = mutableMapOf<Int, androidx.compose.ui.graphics.ImageBitmap?>()

@Composable
fun BrandIconView(
    title: String,
    fallbackColorHex: String?,
    size: Dp = 52.dp,
    iconBase64: String? = null,
    /** 稳定图标编号（备份保存此编号）；为空时按标题自动匹配 */
    iconId: Int? = null
) {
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
    val brand = BrandIcons.byId(iconId) ?: BrandIcons.match(title)
    val logoBitmap = androidx.compose.runtime.remember(brand?.id) {
        val id = brand?.id ?: return@remember null
        synchronized(logoBitmapCache) {
            if (logoBitmapCache.containsKey(id)) return@synchronized logoBitmapCache[id]
            val decoded = BrandLogoData.BY_ID[id]?.let { data ->
                runCatching {
                    val bytes = Base64.decode(data, Base64.NO_WRAP)
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
                }.getOrNull()
            }
            logoBitmapCache[id] = decoded
            decoded
        }
    }
    if (logoBitmap != null) {
        // 真实 logo 统一放浅色圆角底：深色模式下黑色 logo 也清晰
        Box(
            modifier = Modifier.size(size).clip(RoundedCornerShape(size / 4))
                .background(Color(0xFFF7F7F7)),
            contentAlignment = Alignment.Center
        ) {
            Image(
                bitmap = logoBitmap,
                contentDescription = title,
                contentScale = ContentScale.Fit,
                modifier = Modifier.size(size).padding(size / 7)
            )
        }
        return
    }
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
