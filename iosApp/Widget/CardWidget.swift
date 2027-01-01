import SwiftUI
import WidgetKit

struct CardEntry: TimelineEntry {
    let date: Date
    let card: CardSnapshot?
}

struct CardProvider: TimelineProvider {
    private static let sample = CardSnapshot(savedAt: Date().timeIntervalSince1970 * 1000, balance: 86.5, todaySpend: 23, mask: nil, maskLabel: nil)

    func placeholder(in context: Context) -> CardEntry { CardEntry(date: Date(), card: Self.sample) }

    func getSnapshot(in context: Context, completion: @escaping (CardEntry) -> Void) {
        let saved = SharedStore.card()
        completion(CardEntry(date: Date(), card: context.isPreview ? (saved ?? Self.sample) : saved))
    }

    func getTimeline(in context: Context, completion: @escaping (Timeline<CardEntry>) -> Void) {
        let now = Date()
        // 余额只有 App 查得到；这里隔几小时重画一次，好让「今日消费」跨天归位、过期时换成提示
        completion(Timeline(entries: [CardEntry(date: now, card: SharedStore.card())], policy: .after(now.addingTimeInterval(4 * 3600))))
    }
}

/// 校园卡余额，锁屏后内容隐藏。
struct CardWidget: Widget {
    var body: some WidgetConfiguration {
        StaticConfiguration(kind: "CardWidget", provider: CardProvider()) { entry in
            CardView(entry: entry).homeWidgetSurface().widgetURL(URL(string: "xjtu://campus_card"))
        }
        .configurationDisplayName("校园卡余额")
        .description("最近一次查询到的余额")
        .supportedFamilies([.systemSmall])
    }
}

private struct CardView: View {
    let entry: CardEntry

    /// 一周没更新的余额没有参考意义。
    private static let expiry: TimeInterval = 7 * 86_400

    var body: some View {
        if let card = entry.card, entry.date.timeIntervalSince(card.savedDate) < Self.expiry {
            VStack(alignment: .leading, spacing: 4) {
                Label("校园卡", systemImage: "creditcard").font(.caption).foregroundColor(.secondary)
                Spacer(minLength: 0)
                let balance = card.mask ?? card.balance.map(yuan) ?? "--"
                Text(balance)
                    .font(.title2.bold().monospacedDigit())
                    .lineLimit(1).minimumScaleFactor(0.6)
                    .accessibilityLabel(card.maskLabel ?? balance)
                    .privacySensitive()
                if let spend = card.mask ?? card.todaySpend.map(yuan), CampusClock.sameDay(card.savedDate, entry.date) {
                    Text("今日消费 \(spend)").font(.caption).foregroundColor(.secondary).lineLimit(1)
                        .accessibilityLabel("今日消费 \(card.maskLabel ?? spend)")
                        .privacySensitive()
                }
                Text("\(CampusClock.timestamp(card.savedDate)) 更新").font(.caption2).foregroundColor(.secondary)
                    .lineLimit(1).minimumScaleFactor(0.8)
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)
        } else {
            OpenAppHint(title: "余额待更新")
        }
    }

    private func yuan(_ value: Double) -> String { String(format: "¥%.2f", value) }
}
