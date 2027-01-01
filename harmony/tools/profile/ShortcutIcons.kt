package com.xjtu.toolbox.harmony.build

import com.xjtu.toolbox.home.AppService
import com.xjtu.toolbox.home.ServiceCategory

// The launcher reads static media before Compose starts. Keep these paths font-independent.
internal fun shortcutIcon(service: AppService): String {
    val color = when (service.route.id) {
        "payment_code" -> "#087D64"
        "agent" -> "#7549CB"
        "schedule" -> "#2661CB"
        "campus_card" -> "#C05221"
        else -> when (service.category) {
            ServiceCategory.LIFE -> "#087D64"
            ServiceCategory.CLASS -> "#2661CB"
            ServiceCategory.STUDY -> "#7549CB"
            ServiceCategory.TOOL -> "#44627E"
            ServiceCategory.PLAY -> "#AE3F71"
        }
    }
    val path = when (service.route.id) {
        "payment_code" -> "M5 5h5v5H5z M14 5h5v5h-5z M5 14h5v5H5z M14 14h2v2h3 M14 19h1 M19 19h.1"
        "agent" -> "M12 5v3 M11 5h2 M7 8h10q2 0 2 2v6q0 2-2 2H7q-2 0-2-2v-6q0-2 2-2z M9 12v2 M15 12v2 M3 12v2 M21 12v2"
        "schedule" -> "M5 7h14v12H5z M8 5v4 M16 5v4 M5 11h14 M9 14.7l2 1.9 3.5-3.3"
        "campus_card" -> "M6 6.5h12q2 0 2 2v7q0 2-2 2H6q-2 0-2-2v-7q0-2 2-2z M4 10h16 M7 14h4"
        "empty_room" -> "M6 18V5h12v13 M4 18h16 M15 12v1"
        "lms" -> "M4 8l8-4 8 4-8 4z M7 10v5q5 4 10 0v-5 M20 8v7"
        "school_course" -> "M5 6h9 M5 10h2 M5 14h1 M17 13a4 4 0 1 1-8 0 4 4 0 1 1 8 0 M16 16l3 3"
        "new_attendance" -> "M9 6H6v13h12V6h-3 M9 4h6v4H9z M9 13l2 2 4-4"
        "iclassface" -> "M5 9V5h4 M15 5h4v4 M5 15v4h4 M15 19h4v-4 M9 10v1 M15 10v1 M9 14q3 3 6 0"
        "jwapp_score" -> "M5 5v14h14 M9 15v-4 M13 15V6 M17 15V9"
        "judge" -> "M12 4l2.5 5 5.5 1-4 4 1 5-5-2.5L7 19l1-5-4-4 5.5-1z"
        "jiaocai" -> "M12 8Q8 5 4 6v11q4-1 8 2 4-3 8-2V6q-4-1-8 2v11"
        "library" -> "M5 6h4v12H5z M12 6v12 M15 7l4 10 M4 19h16"
        "zyxf" -> "M4 7h6l2 2h8v9H4z M9 13h6 M12 11v4"
        "degree_progress" -> "M12 4a8 8 0 1 0 8 8 M16 5l1 1 M19 8v.5 M8 12l3 3 5-5"
        "transcript" -> "M6 4h9l3 3v13H6z M9 9h4 M9 13h6 M9 16h6"
        "certificates" -> "M17 10a5 5 0 1 1-10 0 5 5 0 1 1 10 0 M9 14l-1 6 4-2 4 2-1-6 M10 10l1 1 3-3"
        "student_info" -> "M5 5h14v14H5z M14 10a2 2 0 1 1-4 0 2 2 0 1 1 4 0 M8 16q4-5 8 0"
        "notification" -> "M5 16q2-2 2-6a5 5 0 0 1 10 0q0 4 2 6z M10 19q2 2 4 0 M12 4v1"
        "faculty" -> "M10 10a3 3 0 1 1-6 0 3 3 0 1 1 6 0 M4 18q3-7 7 0 M12 5h7v10h-5 M13 12l3-3"
        "coupon" -> "M5 7h14v3a2 2 0 0 0 0 4v3H5v-3a2 2 0 0 0 0-4z M13 7v2 M13 12h.1 M13 15v2"
        "school_calendar" -> "M5 7h14v12H5z M8 5v4 M16 5v4 M5 11h14 M9 15h.1 M12 15h.1 M15 15h.1"
        "venue" -> "M4 8q8-6 16 0v8q-8 6-16 0z M4 8q8 6 16 0 M9 19v-4h6v4"
        "fitness" -> "M4 10v4 M7 7v10 M7 12h10 M17 7v10 M20 10v4"
        "yellow_page" -> "M6 5h12v14H6z M4 9h3 M4 15h3 M10 9q0 5 5 6 M10 9l1 1 M15 15l-1-1"
        "campus_map" -> "M4 7l5-2 6 2 5-2v12l-5 2-6-2-5 2z M9 5v12 M15 7v12"
        "campus_bus" -> "M6 7q0-2 6-2t6 2v10H6z M6 12h12 M9 15h.1 M15 15h.1 M8 17v2 M16 17v2"
        "webvpn_converter" -> "M5 10h14v9H5z M8 10V8a4 4 0 0 1 8 0v2 M12 14v2"
        "official_services" -> "M4 9l8-5 8 5z M7 12v4 M12 12v4 M17 12v4 M5 19h14"
        "community" -> "M5 6h14v10h-7l-4 3v-3H5z M9 11h.1 M12 11h.1 M15 11h.1"
        "feedback" -> "M5 19l1-4L16 5l3 3L9 18z M14 7l3 3 M13 19h6"
        "games" -> "M8 7h8q3 0 4 9 0 5-5-1H9q-5 6-5 1 1-9 4-9z M7 11h4 M9 9v4 M15 12h.1 M17 10h.1"
        "schedule_match" -> "M12 19L5 12C1 6 9 3 12 8c3-5 11-2 7 4z"
        "ss_activity" -> "M6 20V5h12l-3 4 3 4H6"
        "term_report" -> "M7 5h11v14H7q-2 0-2-2V7q0-2 2-2 M5 16h13 M10 5v7l2-2 2 2V5"
        "download_manager" -> "M12 4v11 M7 10l5 5 5-5 M5 15v4h14v-4"
        "settings" -> "M5 8h3 M12 8h7 M12 8a2 2 0 1 1-4 0 2 2 0 1 1 4 0 M5 16h7 M16 16h3 M16 16a2 2 0 1 1-4 0 2 2 0 1 1 4 0"
        "accounts" -> "M16 9a4 4 0 1 1-8 0 4 4 0 1 1 8 0 M5 19q7-9 14 0"
        "tips" -> "M9 16q0-1-2-4a6 6 0 1 1 10 0q-2 3-2 4z M10 19h4"
        else -> "M5 5h5v5H5z M14 5h5v5h-5z M5 14h5v5H5z M14 14h5v5h-5z"
    }
    return """<svg xmlns="http://www.w3.org/2000/svg" width="192" height="192" viewBox="0 0 24 24">
        |<circle cx="12" cy="12" r="12" fill="$color"/>
        |<path d="$path" fill="none" stroke="#FFFFFF" stroke-width="1.6" stroke-linecap="round" stroke-linejoin="round"/>
        |</svg>""".trimMargin()
}
