import SwiftUI
import UIKit
import WidgetKit

// 主 App 写进共享目录的两份 JSON。字段名与 ios 模块的 IosWidgets.kt 一一对应，两边要一起改。
// 时刻都是毫秒时间戳；节次、周次、节假日在 App 里已经算好，这里不再算。

struct ScheduleItem: Decodable, Hashable {
    let name: String
    let place: String
    let start: Double
    let end: Double
    let time: String
    let color: String
    let exam: Bool

    var startDate: Date { Date(timeIntervalSince1970: start / 1000) }
    var endDate: Date { Date(timeIntervalSince1970: end / 1000) }
    /// 从 0 点占到 24 点的是全天日程，不当成「下一节」。
    var isAllDay: Bool { end - start >= 86_400_000 }
    /// 没写明钟点的考试起止都记在当天 24 点。
    var hasClock: Bool { end > start && !isAllDay }
    var displayName: String { exam ? "考试 · \(name)" : name }
}

struct ScheduleDay: Decodable {
    let start: Double
    let title: String
    let week: String
    let holiday: String
    let items: [ScheduleItem]

    var startDate: Date { Date(timeIntervalSince1970: start / 1000) }
    var endDate: Date { startDate.addingTimeInterval(86_400) }
}

struct ScheduleExam: Decodable {
    let name: String
    let day: Double
    let end: Double
    let time: String
}

struct ScheduleSnapshot: Decodable {
    let savedAt: Double
    let synced: Bool
    let days: [ScheduleDay]
    let exams: [ScheduleExam]

    /// 只带了两周的课，过了就没有当天这一项，按过期处理。
    func day(at date: Date) -> ScheduleDay? {
        days.first { $0.startDate <= date && date < $0.endDate }
    }

    /// 从 `date` 起还没结束的，含正在上的。
    func upcoming(at date: Date) -> [ScheduleItem] {
        days.flatMap(\.items).filter { !$0.isAllDay && $0.endDate > date }
    }

    func dayTitle(of item: ScheduleItem, at date: Date) -> String {
        guard let index = days.firstIndex(where: { $0.items.contains(item) }),
              let today = days.firstIndex(where: { $0.startDate <= date && date < $0.endDate }) else { return "" }
        switch index - today {
        case 0: return "今天"
        case 1: return "明天"
        default: return days[index].title
        }
    }

    /// 「高等数学 还有 3 天」；两周内没有考试时是 nil。
    func examCountdown(at date: Date) -> String? {
        guard let today = day(at: date), let exam = exams.first(where: { $0.end / 1000 > date.timeIntervalSince1970 }) else {
            return nil
        }
        let left = Int(((exam.day - today.start) / 86_400_000).rounded())
        switch left {
        case ..<0: return nil
        case 0: return "\(exam.name) 今天考试"
        case 1: return "\(exam.name) 明天考试"
        case 2...14: return "\(exam.name) 还有 \(left) 天"
        default: return nil
        }
    }
}

struct CardSnapshot: Decodable {
    let savedAt: Double
    /// 遮住时没有金额。
    let balance: Double?
    let todaySpend: Double?
    /// 「隐藏余额和成绩」开着时代替金额显示的字。旧版本写的数据没有这一项，照常显示金额。
    let mask: String?
    /// 遮住时读屏念的字。
    let maskLabel: String?

    var savedDate: Date { Date(timeIntervalSince1970: savedAt / 1000) }
}

enum SharedStore {
    private static let group = "group.com.xjtu.toolbox"

    static func schedule() -> ScheduleSnapshot? { load("schedule.json") }
    static func card() -> CardSnapshot? { load("card.json") }

    private static func load<T: Decodable>(_ name: String) -> T? {
        guard let folder = FileManager.default.containerURL(forSecurityApplicationGroupIdentifier: group),
              let data = try? Data(contentsOf: folder.appendingPathComponent(name)) else { return nil }
        return try? JSONDecoder().decode(T.self, from: data)
    }
}

/// 时间一律按北京时间显示，和课表对得上。
enum CampusClock {
    private static func formatter(_ format: String) -> DateFormatter {
        let formatter = DateFormatter()
        formatter.locale = Locale(identifier: "zh_CN")
        formatter.calendar = Calendar(identifier: .gregorian)
        formatter.timeZone = TimeZone(identifier: "Asia/Shanghai")
        formatter.dateFormat = format
        return formatter
    }

    private static let clock = formatter("HH:mm")
    private static let stamp = formatter("M月d日 HH:mm")
    private static let dayKey = formatter("yyyyMMdd")

    static func time(_ date: Date) -> String { clock.string(from: date) }
    static func timestamp(_ date: Date) -> String { stamp.string(from: date) }
    static func sameDay(_ a: Date, _ b: Date) -> Bool { dayKey.string(from: a) == dayKey.string(from: b) }
}

extension Color {
    /// 认 `#RRGGBB`；认不出用强调色。
    init(hex: String) {
        let digits = hex.hasPrefix("#") ? String(hex.dropFirst()) : hex
        guard digits.count == 6, let value = UInt32(digits, radix: 16) else {
            self = .accentColor
            return
        }
        self = Color(
            red: Double((value >> 16) & 0xFF) / 255,
            green: Double((value >> 8) & 0xFF) / 255,
            blue: Double(value & 0xFF) / 255
        )
    }
}

extension View {
    /// 主屏小组件的底色与边距。iOS 17 起底色要单独声明、边距由系统加，之前的版本自己来。
    @ViewBuilder
    func homeWidgetSurface() -> some View {
        if #available(iOSApplicationExtension 17.0, *) {
            containerBackground(for: .widget) { Color(uiColor: .systemBackground) }
        } else {
            padding(16)
                .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)
                .background(Color(uiColor: .systemBackground))
        }
    }

    /// 锁屏小组件没有底色，但 iOS 17 仍要求声明一次。
    @ViewBuilder
    func lockWidgetSurface() -> some View {
        if #available(iOSApplicationExtension 17.0, *) {
            containerBackground(for: .widget) { Color.clear }
        } else {
            self
        }
    }
}

/// 没有数据或数据过期。
struct OpenAppHint: View {
    let title: String

    var body: some View {
        VStack(alignment: .leading, spacing: 4) {
            Text(title).font(.headline)
            Text("打开应用更新").font(.caption).foregroundColor(.secondary)
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)
    }
}
