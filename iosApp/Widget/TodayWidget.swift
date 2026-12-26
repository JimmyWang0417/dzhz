import SwiftUI
import WidgetKit

/// 今天的全部日程，上完的变淡；今天没有剩余时换成明天。
struct TodayWidget: Widget {
    var body: some WidgetConfiguration {
        StaticConfiguration(kind: "TodayWidget", provider: ScheduleProvider()) { entry in
            TodayView(entry: entry).homeWidgetSurface().widgetURL(URL(string: "xjtu://schedule"))
        }
        .configurationDisplayName("今日课表")
        .description("今天的课程、考试与日程")
        .supportedFamilies([.systemMedium, .systemLarge])
    }
}

private struct TodayView: View {
    let entry: ScheduleEntry
    @Environment(\.widgetFamily) private var family

    private var limit: Int { family == .systemLarge ? 7 : 3 }

    var body: some View {
        if let snapshot = entry.snapshot, snapshot.synced, let today = snapshot.day(at: entry.date) {
            content(snapshot, today: today)
        } else {
            OpenAppHint(title: "课表待更新")
        }
    }

    private func content(_ snapshot: ScheduleSnapshot, today: ScheduleDay) -> some View {
        let left = today.items.filter { $0.endDate > entry.date }
        let tomorrow = snapshot.day(at: today.endDate)
        // 今天上完了就看明天；明天也没有，留在今天
        let showTomorrow = left.isEmpty && !(tomorrow?.items.isEmpty ?? true)
        let day = showTomorrow ? (tomorrow ?? today) : today
        // 放不下时先收起上完的
        let items = day.items.count <= limit ? day.items : day.items.filter { $0.endDate > entry.date }
        return VStack(alignment: .leading, spacing: 8) {
            HStack {
                Text(showTomorrow ? "明天 · \(day.title)" : day.title).font(.subheadline.bold())
                Spacer()
                Text(day.holiday.isEmpty ? day.week : day.holiday).font(.caption).foregroundColor(.secondary)
            }
            .lineLimit(1)
            if items.isEmpty {
                Text(today.items.isEmpty ? "今天没课" : "今天的课已结束").font(.callout).foregroundColor(.secondary)
            }
            ForEach(Array(items.prefix(limit).enumerated()), id: \.offset) { _, item in
                ScheduleRow(item: item, now: entry.date)
            }
            Spacer(minLength: 0)
            footer(snapshot, hidden: items.count - limit)
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)
    }

    @ViewBuilder
    private func footer(_ snapshot: ScheduleSnapshot, hidden: Int) -> some View {
        let exam = snapshot.examCountdown(at: entry.date)
        if hidden > 0 || (family == .systemLarge && exam != nil) {
            HStack {
                if hidden > 0 { Text("还有 \(hidden) 项").foregroundColor(.secondary) }
                Spacer()
                if family == .systemLarge, let exam { Text(exam).foregroundColor(.red) }
            }
            .font(.caption)
            .lineLimit(1)
        }
    }
}

private struct ScheduleRow: View {
    let item: ScheduleItem
    let now: Date

    var body: some View {
        HStack(spacing: 8) {
            RoundedRectangle(cornerRadius: 2).fill(Color(hex: item.color)).frame(width: 4, height: 26)
            VStack(alignment: .leading, spacing: 1) {
                Text(item.displayName).font(.subheadline).lineLimit(1)
                Text(item.place.isEmpty ? item.time : "\(item.time)  \(item.place)")
                    .font(.caption2).foregroundColor(.secondary).lineLimit(1)
            }
            Spacer(minLength: 0)
            if item.hasClock && item.startDate <= now && now < item.endDate {
                Text("进行中").font(.caption2).foregroundColor(Color(hex: item.color))
            }
        }
        .opacity(item.endDate <= now ? 0.45 : 1)
    }
}
