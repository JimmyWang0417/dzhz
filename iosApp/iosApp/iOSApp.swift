import SwiftUI
import ToolboxKit
import WidgetKit
import WebKit

/// 通知和后台刷新必须在启动完成之前登记，SwiftUI 的 App 没有这个时机，要借 UIApplicationDelegate。
final class AppDelegate: NSObject, UIApplicationDelegate {
    func application(
        _ application: UIApplication,
        didFinishLaunchingWithOptions launchOptions: [UIApplication.LaunchOptionsKey: Any]? = nil
    ) -> Bool {
        // WidgetCenter 只有 Swift 能调，交给 Kotlin 在数据写好后用
        IosEntry.shared.reloadWidgets = { WidgetCenter.shared.reloadAllTimelines() }
        IosEntry.shared.observeBrowser = { BrowserObservation($0, events: $1) }
        IosEntry.shared.didFinishLaunching()
        return true
    }

    /// 平时跟着设备类型走，视频全屏时临时放开横屏
    func application(
        _ application: UIApplication,
        supportedInterfaceOrientationsFor window: UIWindow?
    ) -> UIInterfaceOrientationMask {
        UIInterfaceOrientationMask(rawValue: UInt(IosOrientation.shared.supported))
    }
}

@main
struct iOSApp: App {
    @UIApplicationDelegateAdaptor(AppDelegate.self) private var appDelegate

    var body: some Scene {
        WindowGroup {
            ComposeView()
                .ignoresSafeArea(.all)
                .onOpenURL { IosEntry.shared.open(url: $0.absoluteString) }
        }
    }
}

/// 把 Compose 的 UIViewController 包进 SwiftUI。
struct ComposeView: UIViewControllerRepresentable {
    func makeUIViewController(context: Context) -> UIViewController {
        MainViewControllerKt.MainViewController()
    }

    func updateUIViewController(_ uiViewController: UIViewController, context: Context) {}
}

/// 只发变化通知，不持有页面模型。离开页面时 Kotlin 会调用 cancel。
private final class BrowserObservation: NSObject, IosBrowserObservation {
    private let observations: [NSKeyValueObservation]

    init(_ view: WKWebView, events: IosBrowserEvents) {
        observations = [
            view.observe(\.url) { _, _ in events.changed() },
            view.observe(\.title) { _, _ in events.changed() },
            view.observe(\.estimatedProgress) { _, _ in events.changed() },
            view.observe(\.isLoading) { _, _ in events.changed() }
        ]
        super.init()
    }

    func cancel() {
        observations.forEach { $0.invalidate() }
    }
}
