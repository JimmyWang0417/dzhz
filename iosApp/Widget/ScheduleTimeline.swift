import Foundation
import WidgetKit

struct ScheduleEntry: TimelineEntry {
    let date: Date
    let snapshot: ScheduleSnapshot?
}

/// 「下节课」与「今日课表」共用：在每节课开始、结束和零点各换一次画面。
struct ScheduleProvider: TimelineProvider {
    /// 一次最多给系统多少个画面，够用到明天。
    private static let maxEntries = 40

    func placeholder(in context: Context) -> ScheduleEntry {
        ScheduleEntry(date: Date(), snapshot: .sample())
    }

    func getSnapshot(in context: Context, completion: @escaping (ScheduleEntry) -> Void) {
        let saved = SharedStore.schedule()
        // 添加小组件的预览里没有真实数据时画示例，主屏上不画
        completion(ScheduleEntry(date: Date(), snapshot: context.isPreview ? (saved ?? .sample()) : saved))
    }

    func getTimeline(in context: Context, completion: @escaping (Timeline<ScheduleEntry>) -> Void) {
        let now = Date()
        guard let snapshot = SharedStore.schedule() else {
            // App 写好数据会主动请系统重画，这里只是兜底
            completion(Timeline(entries: [ScheduleEntry(date: now, snapshot: nil)], policy: .after(now.addingTimeInterval(6 * 3600))))
            return
        }
        let horizon = now.addingTimeInterval(2 * 86_400)
        var moments = Set<Date>()
        for day in snapshot.days where day.startDate < horizon {
            moments.insert(day.startDate)
            moments.insert(day.endDate)
            for item in day.items {
                moments.insert(item.startDate)
                moments.insert(item.endDate)
            }
        }
        let later = moments.filter { $0 > now && $0 <= horizon }.sorted().prefix(Self.maxEntries)
        let entries = ([now] + later).map { ScheduleEntry(date: $0, snapshot: snapshot) }
        completion(Timeline(entries: entries, policy: later.isEmpty ? .after(now.addingTimeInterval(6 * 3600)) : .atEnd))
    }
}

extension ScheduleSnapshot {
    /// 选小组件时的示例，不含任何真实数据。
    static func sample(now: Date = Date()) -> ScheduleSnapshot {
        var calendar = Calendar(identifier: .gregorian)
        calendar.timeZone = TimeZone(identifier: "Asia/Shanghai") ?? .current
        let midnight = calendar.startOfDay(for: now)
        func at(_ base: Date, _ hours: Double) -> Double { base.addingTimeInterval(hours * 3600).timeIntervalSince1970 * 1000 }
        let first = now.timeIntervalSince(midnight) / 3600 + 0.5
        let items = [
            ScheduleItem(name: "高等数学", place: "主楼A-201", start: at(midnight, min(first, 22)), end: at(midnight, min(first + 1.8, 23.5)),
                         time: "08:00–09:50", color: "#1565C0", exam: false),
            ScheduleItem(name: "大学物理", place: "中2-3201", start: at(midnight, min(first + 2, 23.6)), end: at(midnight, 23.9),
                         time: "10:10–12:00", color: "#2E7D32", exam: false),
        ]
        let today = ScheduleDay(start: at(midnight, 0), title: "今天", week: "第8周", holiday: "", items: items)
        return ScheduleSnapshot(savedAt: at(now, 0), synced: true, days: [today], exams: [])
    }
}
