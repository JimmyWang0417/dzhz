package com.xjtu.toolbox.termreport

/** 线条图标，颜色跟随本页点缀色。 */
internal fun icon(name: String) =
    "<svg class=\"ic\" viewBox=\"0 0 24 24\">${ICONS[name] ?: ICONS.getValue("sparkle")}</svg>"

private val ICONS = mapOf(
    "calendar" to "<rect x=\"3\" y=\"5\" width=\"18\" height=\"16\" rx=\"3\"/><path d=\"M3 10h18M8 3v4M16 3v4\"/>",
    "book" to "<path d=\"M4 5a2 2 0 0 1 2-2h13v16H6a2 2 0 0 0-2 2z\"/><path d=\"M4 19V5M8 7h7\"/>",
    "flower" to "<circle cx=\"12\" cy=\"6.5\" r=\"3\"/><circle cx=\"17.2\" cy=\"10.3\" r=\"3\"/><circle cx=\"15.2\" cy=\"16.5\" r=\"3\"/><circle cx=\"8.8\" cy=\"16.5\" r=\"3\"/><circle cx=\"6.8\" cy=\"10.3\" r=\"3\"/><circle cx=\"12\" cy=\"12\" r=\"1.6\"/>",
    "leaf" to "<path d=\"M5 19c0-9 6-14 15-14 0 9-5 15-14 15\"/><path d=\"m5 19 8-8\"/>",
    "snow" to "<path d=\"M12 2v20M4.9 6l14.2 12M19.1 6 4.9 18M9 4l3 3 3-3M9 20l3-3 3 3\"/>",
    "sun" to "<circle cx=\"12\" cy=\"12\" r=\"4\"/><path d=\"M12 2v2M12 20v2M4.9 4.9l1.4 1.4M17.7 17.7l1.4 1.4M2 12h2M20 12h2M4.9 19.1l1.4-1.4M17.7 6.3l1.4-1.4\"/>",
    "sunrise" to "<path d=\"M12 3v4M5 10l1.5 1.5M19 10l-1.5 1.5M3 18h18M7 18a5 5 0 0 1 10 0\"/>",
    "moon" to "<path d=\"M20 14.5A8 8 0 1 1 9.5 4 6.5 6.5 0 0 0 20 14.5z\"/>",
    "building" to "<path d=\"M4 21V5l8-3 8 3v16M2 21h20M9 21v-4h6v4M8 9h.01M12 9h.01M16 9h.01M8 13h.01M12 13h.01M16 13h.01\"/>",
    "user" to "<circle cx=\"12\" cy=\"8\" r=\"4\"/><path d=\"M4 21a8 8 0 0 1 16 0\"/>",
    "check" to "<circle cx=\"12\" cy=\"12\" r=\"9\"/><path d=\"m8 12 3 3 5-6\"/>",
    "clock" to "<circle cx=\"12\" cy=\"12\" r=\"9\"/><path d=\"M12 7v5l3 2\"/>",
    "alarm" to "<circle cx=\"12\" cy=\"13\" r=\"8\"/><path d=\"M12 9v4l2 2M5 3 2 6M19 3l3 3\"/>",
    "x" to "<circle cx=\"12\" cy=\"12\" r=\"9\"/><path d=\"m9 9 6 6M15 9l-6 6\"/>",
    "doc" to "<path d=\"M6 3h9l4 4v14H6z\"/><path d=\"M14 3v5h5M9 13h6M9 17h4\"/>",
    "flame" to "<path d=\"M12 22c4 0 7-3 7-7 0-5-5-7-5-12-3 2-5 5-5 8-1-1-2-2-2-4-2 2-2 5-2 8 0 4 3 7 7 7z\"/>",
    "pin" to "<path d=\"M12 22s7-6.5 7-12a7 7 0 0 0-14 0c0 5.5 7 12 7 12z\"/><circle cx=\"12\" cy=\"10\" r=\"2.5\"/>",
    "trophy" to "<path d=\"M7 4h10v5a5 5 0 0 1-10 0z\"/><path d=\"M7 6H4a3 3 0 0 0 3 4M17 6h3a3 3 0 0 1-3 4M12 14v4M8 21h8M9 18h6\"/>",
    "medal" to "<circle cx=\"12\" cy=\"15\" r=\"6\"/><path d=\"M8.5 10 5 3h4l3 5M15.5 10 19 3h-4l-3 5\"/>",
    "star" to "<path d=\"m12 3 2.7 5.6 6.1.9-4.4 4.3 1 6.1L12 17l-5.4 2.9 1-6.1-4.4-4.3 6.1-.9z\"/>",
    "chart" to "<path d=\"M4 20V10M10 20V4M16 20v-7M22 20H2\"/>",
    "list" to "<path d=\"M10 6h10M10 12h10M10 18h10\"/><path d=\"m3 6 1.5 1.5L7 5M3 12l1.5 1.5L7 11M3 18l1.5 1.5L7 17\"/>",
    "wallet" to "<rect x=\"3\" y=\"6\" width=\"18\" height=\"14\" rx=\"3\"/><path d=\"M3 10h18M16 15h2\"/>",
    "coin" to "<circle cx=\"12\" cy=\"12\" r=\"9\"/><path d=\"M14.5 9.5C14 8.5 13 8 12 8c-1.5 0-2.5.8-2.5 2 0 2.8 5 1.5 5 4 0 1.2-1 2-2.5 2-1.1 0-2-.5-2.5-1.5M12 6v2M12 16v2\"/>",
    "plus" to "<circle cx=\"12\" cy=\"12\" r=\"9\"/><path d=\"M12 8v8M8 12h8\"/>",
    "bowl" to "<path d=\"M3 11h18a9 9 0 0 1-18 0z\"/><path d=\"M8 7c0-1.5 1-2 1-3M12 7c0-1.5 1-2 1-3M16 7c0-1.5 1-2 1-3\"/>",
    "coffee" to "<path d=\"M4 9h13v5a6 6 0 0 1-6 6h-1a6 6 0 0 1-6-6z\"/><path d=\"M17 11h1.5a2.5 2.5 0 0 1 0 5H17M8 3v3M12 3v3\"/>",
    "store" to "<path d=\"M4 9 5.5 4h13L20 9M4 9h16v11H4zM10 20v-5h4v5\"/>",
    "heart" to "<path d=\"M12 20s-8-4.6-8-10.5A4.5 4.5 0 0 1 12 7a4.5 4.5 0 0 1 8 2.5C20 15.4 12 20 12 20z\"/>",
    "game" to "<rect x=\"2\" y=\"7\" width=\"20\" height=\"11\" rx=\"5\"/><path d=\"M7 11v3M5.5 12.5h3M15 12h.01M18 13.5h.01\"/>",
    "film" to "<rect x=\"3\" y=\"4\" width=\"18\" height=\"16\" rx=\"2\"/><path d=\"M7 4v16M17 4v16M3 9h4M3 15h4M17 9h4M17 15h4\"/>",
    "run" to "<circle cx=\"15\" cy=\"4.5\" r=\"2\"/><path d=\"m6 21 3.5-6 3 2.5V21M5 11l3-3h5l3 4 3 1M10 15l3-7\"/>",
    "chat" to "<path d=\"M21 12a8 8 0 0 1-11.6 7.1L4 20l1-4.6A8 8 0 1 1 21 12z\"/><path d=\"M8 12h.01M12 12h.01M16 12h.01\"/>",
    "phone" to "<rect x=\"6\" y=\"2\" width=\"12\" height=\"20\" rx=\"3\"/><path d=\"M11 18h2\"/>",
    "qr" to "<rect x=\"3\" y=\"3\" width=\"7\" height=\"7\" rx=\"1\"/><rect x=\"14\" y=\"3\" width=\"7\" height=\"7\" rx=\"1\"/><rect x=\"3\" y=\"14\" width=\"7\" height=\"7\" rx=\"1\"/><path d=\"M14 14h3v3M21 14v7h-4M14 21v-3\"/>",
    "sparkle" to "<path d=\"M12 3l1.8 5.2L19 10l-5.2 1.8L12 17l-1.8-5.2L5 10l5.2-1.8z\"/><path d=\"M19 15v4M17 17h4\"/>",
    "egg" to "<path d=\"M12 3c4 0 7 6.5 7 11a7 7 0 0 1-14 0c0-4.5 3-11 7-11z\"/>",
    "plane" to "<path d=\"m22 2-7 20-4-9-9-4z\"/><path d=\"M22 2 11 13\"/>",
    "bolt" to "<path d=\"M13 2 4 14h7l-1 8 9-12h-7z\"/>",
    "bulb" to "<path d=\"M9 18h6M10 22h4M12 2a7 7 0 0 0-4 12.7c.6.5 1 1.3 1 2.3h6c0-1 .4-1.8 1-2.3A7 7 0 0 0 12 2z\"/>",
)

/** 小闪光，插画旁克制点缀两颗即可。 */
private fun spark(x: Int, y: Int, s: Double, delay: Double, cls: String = "W") =
    "<g transform=\"translate($x $y) scale($s)\"><path class=\"tw $cls\" style=\"animation-delay:${delay}s\" " +
        "d=\"M0-8C1-2 2-1 8 0 2 1 1 2 0 8-1 2-2 1-8 0-2-1-1-2 0-8z\"/></g>"

private fun starPath(cx: Double, cy: Double, r: Double): String {
    val pts = (0 until 10).map { i ->
        val rad = if (i % 2 == 0) r else r * 0.45
        val ang = kotlin.math.PI / 5 * i - kotlin.math.PI / 2
        "%.1f %.1f".formatReportFields(cx + rad * kotlin.math.cos(ang), cy + rad * kotlin.math.sin(ang))
    }
    return "M" + pts.joinToString("L") + "z"
}

/** 每页顶部的轻量动画插画（160×120），收紧多余闪烁星星。 */
internal enum class Hero(body: String) {
    CALENDAR(
        "<g class=\"fl\"><rect x=\"38\" y=\"24\" width=\"84\" height=\"80\" rx=\"14\" class=\"W\"/>" +
            "<path class=\"A\" d=\"M38 38a14 14 0 0 1 14-14h56a14 14 0 0 1 14 14v10H38z\"/>" +
            "<rect x=\"56\" y=\"14\" width=\"7\" height=\"18\" rx=\"3.5\" class=\"K\"/><rect x=\"97\" y=\"14\" width=\"7\" height=\"18\" rx=\"3.5\" class=\"K\"/>" +
            (0 until 3).joinToString("") { r -> (0 until 4).joinToString("") { c ->
                "<rect x=\"${52 + c * 15}\" y=\"${58 + r * 14}\" width=\"9\" height=\"8\" rx=\"2\" class=\"G\"/>"
            } } +
            "<circle cx=\"86.5\" cy=\"76\" r=\"9\" class=\"A pl\"/></g>" +
            spark(26, 32, 0.85, 0.0) + spark(136, 30, 0.7, 0.9, "A"),
    ),
    BOOK(
        "<g class=\"fl\"><path class=\"W\" d=\"M80 32c-14-8-30-9-46-6v66c16-3 32-2 46 6z\"/>" +
            "<path class=\"W2\" d=\"M80 32c14-8 30-9 46-6v66c-16-3-32-2-46 6z\"/><rect x=\"78\" y=\"30\" width=\"4\" height=\"68\" rx=\"2\" class=\"A\"/>" +
            listOf(42, 52, 62, 72).withIndex().joinToString("") { (i, y) ->
                "<path class=\"L dr\" style=\"animation-delay:${i * 0.35}s\" d=\"M44 ${y}h${if (i % 2 == 0) 26 else 20}\"/>" +
                    "<path class=\"L dr\" style=\"animation-delay:${1.4 + i * 0.35}s\" d=\"M90 ${y}h${if (i % 2 == 1) 26 else 20}\"/>"
            } + "</g>" + spark(30, 24, 0.8, 0.3, "A") + spark(134, 32, 0.85, 1.1),
    ),
    CHECK(
        "<circle cx=\"80\" cy=\"60\" r=\"34\" class=\"A ripple\"/>" +
            "<g class=\"fl\"><circle cx=\"80\" cy=\"60\" r=\"34\" class=\"A\"/><circle cx=\"80\" cy=\"60\" r=\"26\" class=\"G2\"/>" +
            "<path class=\"S dr\" style=\"--len:60\" d=\"M65 61l10 10 21-23\"/></g>" +
            spark(32, 30, 0.8, 0.2) + spark(130, 36, 0.65, 1.0, "A"),
    ),
    TROPHY(
        "<g class=\"fl\"><path class=\"SA5\" d=\"M58 34H46a12 12 0 0 0 14 16M102 34h12a12 12 0 0 1-14 16\"/>" +
            "<path class=\"A\" d=\"M56 24h48v22a24 24 0 0 1-48 0z\"/><path class=\"shine\" d=\"M64 26h9L63 66h-7z\"/>" +
            "<rect x=\"75\" y=\"68\" width=\"10\" height=\"14\" class=\"A\"/><rect x=\"60\" y=\"82\" width=\"40\" height=\"12\" rx=\"5\" class=\"W\"/>" +
            "<path class=\"W\" d=\"${starPath(80.0, 44.0, 9.0)}\"/></g>" +
            spark(34, 28, 0.9, 0.0, "Y") + spark(128, 26, 0.75, 0.8),
    ),
    CLIPBOARD(
        "<g class=\"fl\"><rect x=\"48\" y=\"20\" width=\"64\" height=\"86\" rx=\"10\" class=\"W\"/>" +
            "<rect x=\"64\" y=\"13\" width=\"32\" height=\"14\" rx=\"6\" class=\"A\"/>" +
            (0 until 3).joinToString("") { i ->
                val y = 46 + i * 20
                "<rect x=\"58\" y=\"${y - 7}\" width=\"14\" height=\"14\" rx=\"4\" class=\"G\"/>" +
                    "<path class=\"SA dr\" style=\"--len:16;animation-delay:${i * 0.6}s\" d=\"M61 ${y}l3 3.5 6-7\"/>" +
                    "<rect x=\"78\" y=\"${y - 3}\" width=\"${if (i == 1) 18 else 24}\" height=\"6\" rx=\"3\" class=\"G\"/>"
            } + "</g>" + spark(32, 38, 0.8, 0.4, "A"),
    ),
    WALLET(
        listOf(66, 86).withIndex().joinToString("") { (i, x) ->
            "<g class=\"drop\" style=\"animation-delay:${i * 0.9}s\"><circle cx=\"$x\" cy=\"20\" r=\"8.5\" class=\"Y\"/>" +
                "<circle cx=\"$x\" cy=\"20\" r=\"4.5\" fill=\"none\" stroke=\"rgba(0,0,0,.18)\" stroke-width=\"2\"/></g>"
        } +
            "<g class=\"fl\"><rect x=\"38\" y=\"46\" width=\"84\" height=\"56\" rx=\"13\" class=\"A\"/>" +
            "<rect x=\"38\" y=\"46\" width=\"84\" height=\"14\" rx=\"7\" class=\"K\"/>" +
            "<rect x=\"94\" y=\"64\" width=\"34\" height=\"22\" rx=\"9\" class=\"W\"/><circle cx=\"106\" cy=\"75\" r=\"4\" class=\"A\"/></g>" +
            spark(136, 40, 0.85, 1.1, "Y"),
    ),
    BOWL(
        listOf(66, 82, 98).withIndex().joinToString("") { (i, x) ->
            "<path class=\"steam\" style=\"animation-delay:${i * 0.6}s\" d=\"M$x 44c-6-6 6-10 0-16s6-10 0-16\"/>"
        } +
            "<g class=\"fl\"><path class=\"SK\" d=\"M98 40 134 16M104 44l34-22\"/>" +
            "<path class=\"W\" d=\"M36 58h88a44 40 0 0 1-88 0z\"/><rect x=\"32\" y=\"53\" width=\"96\" height=\"10\" rx=\"5\" class=\"A\"/>" +
            "<path class=\"G\" d=\"M56 78h48a24 16 0 0 1-48 0z\"/></g>" + spark(28, 32, 0.8, 0.2, "A"),
    ),
    EGG(
        "<g class=\"wob\"><path class=\"W\" d=\"M80 16c18 0 32 30 32 54a32 32 0 0 1-64 0c0-24 14-54 32-54z\"/>" +
            "<path class=\"SA\" d=\"M50 68l10-8 8 8 8-8 8 8 8-8 8 8 10-8\"/>" +
            "<circle cx=\"68\" cy=\"84\" r=\"5\" class=\"A\"/><circle cx=\"92\" cy=\"88\" r=\"4\" class=\"A\"/><circle cx=\"80\" cy=\"40\" r=\"4\" class=\"A\"/></g>" +
            spark(34, 30, 0.9, 0.0, "A") + spark(128, 28, 0.75, 0.6),
    ),
    GAMEPAD(
        "<g class=\"fl\"><rect x=\"32\" y=\"40\" width=\"96\" height=\"52\" rx=\"26\" class=\"W\"/>" +
            "<path class=\"SA5\" d=\"M58 56v20M48 66h20\"/>" +
            "<circle cx=\"102\" cy=\"58\" r=\"6\" class=\"A bn\"/><circle cx=\"114\" cy=\"72\" r=\"6\" class=\"A bn\" style=\"animation-delay:.25s\"/></g>" +
            spark(30, 28, 0.8, 0.4, "A") + spark(134, 32, 0.75, 1.0),
    ),
    CHAT(
        "<g class=\"fl\"><path class=\"W\" d=\"M28 32a12 12 0 0 1 12-12h58a12 12 0 0 1 12 12v26a12 12 0 0 1-12 12H58L42 82V70a12 12 0 0 1-14-12z\"/>" +
            listOf(50, 69, 88).withIndex().joinToString("") { (i, x) ->
                "<circle cx=\"$x\" cy=\"45\" r=\"5.5\" class=\"A bn\" style=\"animation-delay:${i * 0.18}s\"/>"
            } + "</g>" +
            "<g class=\"fl\" style=\"animation-delay:-1.5s\"><path class=\"A\" d=\"M86 74a10 10 0 0 1 10-10h30a10 10 0 0 1 10 10v14a10 10 0 0 1-10 10h-2v9l-12-9H96a10 10 0 0 1-10-10z\"/>" +
            "<path class=\"S3\" d=\"M99 81l5 0M110 81l13 0\"/></g>" + spark(138, 30, 0.8, 0.3),
    ),
    PHONE(
        "<g class=\"fl\"><rect x=\"54\" y=\"10\" width=\"52\" height=\"100\" rx=\"13\" class=\"W\"/>" +
            "<rect x=\"60\" y=\"22\" width=\"40\" height=\"76\" rx=\"5\" class=\"G\"/>" +
            (0 until 3).joinToString("") { r -> (0 until 2).joinToString("") { c ->
                "<rect x=\"${65 + c * 16}\" y=\"${28 + r * 18}\" width=\"13\" height=\"13\" rx=\"4\" class=\"A\" opacity=\"${0.55 + 0.15 * ((r + c) % 3)}\"/>"
            } } +
            "<circle cx=\"87.5\" cy=\"70.5\" r=\"7\" class=\"tap\"/></g>" +
            spark(32, 36, 0.85, 0.2, "A") + spark(130, 30, 0.75, 0.9),
    ),
    PLANE(
        "<path class=\"trail\" d=\"M14 104C44 98 52 68 88 62\"/>" +
            "<g class=\"fly\"><path class=\"W\" d=\"M88 62l54-32-20 58-12-18z\"/><path class=\"A\" d=\"M110 70l32-40-36 34z\"/></g>" +
            "<g class=\"fl\" style=\"animation-delay:-2s\"><path class=\"W2\" d=\"M24 40a10 10 0 0 1 10-10 13 13 0 0 1 25 2 9 9 0 0 1 0 18H34a10 10 0 0 1-10-10z\" opacity=\".45\"/></g>" +
            spark(130, 100, 0.75, 0.5, "A"),
    ),
    MEDAL(
        "<g class=\"swing\"><path class=\"A\" d=\"M60 6h16l12 34H72zM100 6H84L72 40h16z\" opacity=\".85\"/>" +
            "<circle cx=\"80\" cy=\"70\" r=\"30\" class=\"Y\"/><circle cx=\"80\" cy=\"70\" r=\"22\" class=\"A\"/>" +
            "<path class=\"W\" d=\"${starPath(80.0, 70.0, 13.0)}\"/><path class=\"shine\" d=\"M66 48h8L60 92h-6z\"/></g>" +
            spark(30, 32, 0.95, 0.0, "Y") + spark(132, 36, 0.8, 0.7),
    );

    val svg = "<svg class=\"art\" viewBox=\"0 0 160 120\">$body</svg>"
}
