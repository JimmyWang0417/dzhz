import SwiftUI
import WidgetKit

/// 正在上的或下一节：主屏小号、中号，锁屏三种。
struct NextClassWidget: Widget {
    var body: some WidgetConfiguration {
        StaticConfiguration(kind: "NextClassWidget", provider: ScheduleProvider()) { entry in
            NextClassView(entry: entry).widgetURL(URL(string: "xjtu://schedule"))
        }
        .configurationDisplayName("下节课")
        .description("下一节课的时间与地点")
        .supportedFamilies([.systemSmall, .systemMedium, .accessoryRectangular, .accessoryCircular, .accessoryInline])
    }
}

private struct NextClassView: View {
    let entry: ScheduleEntry
    @Environment(\.widgetFamily) private var family

    /// 数据还有效时的快照；没同步过、过了两周都是 nil。
    private var snapshot: ScheduleSnapshot? {
        guard let saved = entry.snapshot, saved.synced, saved.day(at: entry.date) != nil else { return nil }
        return saved
    }

    private var upcoming: [ScheduleItem] { snapshot?.upcoming(at: entry.date) ?? [] }

    var body: some View {
        switch family {
        case .accessoryInline: inline.lockWidgetSurface()
        case .accessoryCircular: circular.lockWidgetSurface()
        case .accessoryRectangular: rectangular.lockWidgetSurface()
        case .systemMedium: medium.homeWidgetSurface()
        default: small.homeWidgetSurface()
        }
    }

    // MARK: 主屏

    @ViewBuilder
    private var small: some View {
        if let snapshot {
            if let next = upcoming.first {
                NextClassCard(item: next, day: snapshot.dayTitle(of: next, at: entry.date), now: entry.date)
            } else {
                NoClass(detail: snapshot.examCountdown(at: entry.date))
            }
        } else {
            OpenAppHint(title: "课表待更新")
        }
    }

    @ViewBuilder
    private var medium: some View {
        if let snapshot {
            if let next = upcoming.first {
                HStack(alignment: .top, spacing: 16) {
                    NextClassCard(item: next, day: snapshot.dayTitle(of: next, at: entry.date), now: entry.date)
                    VStack(alignment: .leading, spacing: 8) {
                        Text("之后").font(.caption).foregroundColor(.secondary)
                        ForEach(Array(upcoming.dropFirst().prefix(2).enumerated()), id: \.offset) { _, item in
                            VStack(alignment: .leading, spacing: 1) {
                                Text(item.displayName).font(.subheadline).lineLimit(1)
                                Text("\(snapshot.dayTitle(of: item, at: entry.date)) \(item.time)")
                                    .font(.caption2).foregroundColor(.secondary).lineLimit(1)
                            }
                        }
                        Spacer(minLength: 0)
                        if let exam = snapshot.examCountdown(at: entry.date) {
                            Text(exam).font(.caption).foregroundColor(.red).lineLimit(1)
                        }
                    }
                    .frame(maxWidth: .infinity, alignment: .leading)
                }
            } else {
                NoClass(detail: snapshot.examCountdown(at: entry.date))
            }
        } else {
            OpenAppHint(title: "课表待更新")
        }
    }

    // MARK: 锁屏

    @ViewBuilder
    private var inline: some View {
        if snapshot == nil {
            Text("课表待更新")
        } else if let next = upcoming.first {
            Text("\(startText(next)) \(next.name)").privacySensitive()
        } else {
            Text("近期没有课")
        }
    }

    @ViewBuilder
    private var circular: some View {
        ZStack {
            AccessoryWidgetBackground()
            if let next = upcoming.first {
                VStack(spacing: 0) {
                    Text(next.startDate <= entry.date ? "进行中" : "下节").font(.system(size: 10))
                    Text(startText(next)).font(.system(size: 14, weight: .semibold)).minimumScaleFactor(0.7)
                }
                .privacySensitive()
            } else {
                Image(systemName: "calendar")
            }
        }
    }

    @ViewBuilder
    private var rectangular: some View {
        VStack(alignment: .leading, spacing: 1) {
            if let snapshot, let next = upcoming.first {
                Text(next.startDate <= entry.date
                    ? "进行中 · \(next.time)" : "\(snapshot.dayTitle(of: next, at: entry.date)) \(next.time)")
                    .font(.caption).lineLimit(1)
                Text(next.displayName).font(.headline).lineLimit(1).privacySensitive()
                Text(next.place).font(.caption).lineLimit(1).privacySensitive()
            } else if snapshot != nil {
                Text("近期没有课").font(.headline)
            } else {
                Text("课表待更新").font(.headline)
                Text("打开应用更新").font(.caption)
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }

    private func startText(_ item: ScheduleItem) -> String {
        item.hasClock ? CampusClock.time(item.startDate) : item.time
    }
}

private struct NextClassCard: View {
    let item: ScheduleItem
    let day: String
    let now: Date

    var body: some View {
        VStack(alignment: .leading, spacing: 4) {
            HStack(spacing: 6) {
                RoundedRectangle(cornerRadius: 2).fill(Color(hex: item.color)).frame(width: 4, height: 14)
                Text(item.startDate <= now ? "进行中" : day).font(.caption).foregroundColor(.secondary).lineLimit(1)
            }
            Text(item.displayName).font(.headline).lineLimit(2).minimumScaleFactor(0.8)
            Spacer(minLength: 0)
            Text(item.time).font(.subheadline.monospacedDigit()).lineLimit(1).minimumScaleFactor(0.8)
            if !item.place.isEmpty {
                Text(item.place).font(.caption).foregroundColor(.secondary).lineLimit(1)
            }
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)
    }
}

private struct NoClass: View {
    let detail: String?

    var body: some View {
        VStack(alignment: .leading, spacing: 4) {
            Text("近期没有课").font(.headline)
            if let detail {
                Text(detail).font(.caption).foregroundColor(.red).lineLimit(2)
            }
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)
    }
}
