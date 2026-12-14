using System;
using System.IO;
using System.Runtime.InteropServices;
using System.Threading.Tasks;
using System.Windows;
using System.Windows.Input;
using System.Windows.Interop;
using System.Windows.Media;
using System.Windows.Media.Animation;

namespace DaizongBox.Installer
{
    internal enum Mode { Install, Update, Uninstall }

    internal enum Stage { Welcome, Working, Done, Failed }

    /// <summary>一个窗口走完全程：图标留在原位，文字、进度环和按钮随阶段变化。</summary>
    public partial class MainWindow : Window
    {
        private const double RingRadius = 76;
        private const double RingCenter = 78;

        private readonly Mode mode;
        private readonly bool upgrade;
        private string dir;
        private Stage stage;
        private bool optionsOpen;
        private double targetProgress;
        private double shownProgress;
        private bool running;

        internal MainWindow(Mode mode, string dir)
        {
            this.mode = mode;
            this.dir = dir;
            upgrade = mode != Mode.Uninstall && Engine.IsUpgrade;
            InitializeComponent();
            Theme.Apply(Resources, Theme.SystemIsDark);
            PathBox.Text = dir;
            DesktopBox.IsChecked = !upgrade || Engine.HasDesktopShortcut;
            AutostartBox.IsChecked = Engine.HasAutostart;
            GoTo(Stage.Welcome);
            Loaded += async (_, __) =>
            {
                Animate(IconScale, ScaleTransform.ScaleXProperty, 0.92, 1, 420);
                Animate(IconScale, ScaleTransform.ScaleYProperty, 0.92, 1, 420);
                if (mode == Mode.Update) await RunAsync();
            };
        }

        internal void ApplyTheme(bool dark) => Theme.Apply(Resources, dark);

        // ── 阶段 ──

        private void GoTo(Stage next, string detail = null)
        {
            stage = next;
            var working = next == Stage.Working;
            CloseButton.IsEnabled = !working;
            Fade(RingTrack, working ? 1 : 0);
            Fade(Ring, working ? 1 : 0);
            Actions.Visibility = working ? Visibility.Hidden : Visibility.Visible;
            Options.Visibility = Visibility.Collapsed;
            DeleteDataBox.Visibility = next == Stage.Welcome && mode == Mode.Uninstall ? Visibility.Visible : Visibility.Collapsed;
            if (optionsOpen) ToggleOptions();

            switch (next)
            {
                case Stage.Welcome when mode == Mode.Uninstall:
                    SetText("卸载岱宗盒子", "你的账号和数据默认保留，重装后可继续使用。");
                    SetButtons("卸载", "取消");
                    break;
                case Stage.Welcome:
                    SetText("岱宗盒子", upgrade ? UpgradeCaption() : $"版本 {Engine.Version}");
                    SetButtons(!upgrade ? "立即安装" : Engine.InstalledVersion == Engine.Version ? "重新安装" : "立即更新",
                        upgrade ? null : "自定义安装");
                    break;
                case Stage.Working:
                    SetText(mode == Mode.Uninstall ? "正在卸载" : upgrade ? "正在更新" : "正在安装", "0%");
                    break;
                case Stage.Done:
                    SetText(mode == Mode.Uninstall ? "已卸载" : upgrade ? "更新完成" : "安装完成",
                        mode == Mode.Uninstall ? "感谢使用，后会有期。" : $"岱宗盒子 {Engine.Version} 已就绪");
                    SetButtons(mode == Mode.Uninstall ? "完成" : "打开岱宗盒子", null);
                    break;
                case Stage.Failed:
                    SetText(mode == Mode.Uninstall ? "没有卸载成功" : "没有安装成功", detail);
                    SetButtons("重试", CanChooseDirectory ? "返回" : "退出");
                    break;
            }
            Animate(BodyShift, TranslateTransform.YProperty, 10, 0, 320);
            Body.BeginAnimation(OpacityProperty, new DoubleAnimation(0, 1, Milliseconds(320)));
        }

        private static string UpgradeCaption()
        {
            var from = Engine.InstalledVersion;
            return from == null || from == Engine.Version ? $"版本 {Engine.Version}" : $"{from}  →  {Engine.Version}";
        }

        private void SetText(string headline, string caption)
        {
            Headline.Text = headline;
            Caption.Text = caption;
        }

        private void SetButtons(string primary, string secondary)
        {
            PrimaryButton.Content = primary;
            SecondaryButton.Content = secondary ?? "";
            SecondaryButton.Visibility = secondary == null ? Visibility.Hidden : Visibility.Visible;
        }

        // ── 执行 ──

        private async Task RunAsync()
        {
            if (mode != Mode.Uninstall)
            {
                var problem = Engine.CheckDirectory(dir);
                if (problem != null)
                {
                    if (CanChooseDirectory && stage == Stage.Welcome)
                    {
                        if (!optionsOpen) ToggleOptions();
                        ShowPathProblem(problem);
                        return;
                    }
                    GoTo(Stage.Failed, problem);
                    return;
                }
            }
            var desktopIcon = DesktopBox.IsChecked == true;
            var autostart = AutostartBox.IsChecked == true;
            var deleteData = DeleteDataBox.IsChecked == true;
            targetProgress = shownProgress = 0;
            GoTo(Stage.Working);
            running = true;
            CompositionTarget.Rendering += OnFrame;
            try
            {
                if (mode == Mode.Uninstall)
                {
                    targetProgress = 0.9;
                    await Task.Run(() => Engine.Uninstall(dir, deleteData));
                }
                else
                {
                    await Task.Run(() => Engine.Install(dir, desktopIcon, autostart,
                        p => Dispatcher.BeginInvoke(new Action(() => targetProgress = p))));
                }
                running = false;
                targetProgress = 1;
                while (shownProgress < 0.995) await Task.Delay(30);
                await Task.Delay(260);
                if (mode == Mode.Update)
                {
                    Engine.Launch(dir);
                    Close();
                    return;
                }
                GoTo(Stage.Done);
            }
            catch (Exception e)
            {
                running = false;
                GoTo(Stage.Failed, e is InstallException ? e.Message : "出现意外错误：" + e.Message);
            }
            finally
            {
                CompositionTarget.Rendering -= OnFrame;
            }
        }

        /// <summary>引擎一格一格报，这里每帧追一点，环才走得匀。</summary>
        private void OnFrame(object sender, EventArgs e)
        {
            var ease = mode == Mode.Uninstall && targetProgress < 1 ? 0.015 : 0.09;
            if (shownProgress < targetProgress - 0.002) shownProgress += (targetProgress - shownProgress) * ease;
            // 引擎自解压时没有新读数，慢慢挪一点，不显得卡住
            else if (targetProgress < 1) shownProgress += Math.Max(0, targetProgress + 0.06 - shownProgress) * 0.0015;
            else shownProgress = 1;
            Caption.Text = $"{Math.Floor(shownProgress * 100)}%";
            Ring.Data = Arc(shownProgress);
        }

        private static Geometry Arc(double fraction)
        {
            if (fraction <= 0.001) return null;
            if (fraction >= 0.999) return new EllipseGeometry(new Point(RingCenter, RingCenter), RingRadius, RingRadius);
            var angle = fraction * 2 * Math.PI;
            var end = new Point(RingCenter + (RingRadius * Math.Sin(angle)), RingCenter - (RingRadius * Math.Cos(angle)));
            var figure = new PathFigure { StartPoint = new Point(RingCenter, RingCenter - RingRadius), IsClosed = false };
            figure.Segments.Add(new ArcSegment(end, new Size(RingRadius, RingRadius), 0, fraction > 0.5, SweepDirection.Clockwise, true));
            return new PathGeometry(new[] { figure });
        }

        // ── 交互 ──

        private async void OnPrimary(object sender, RoutedEventArgs e)
        {
            switch (stage)
            {
                case Stage.Welcome:
                case Stage.Failed:
                    await RunAsync();
                    break;
                case Stage.Done:
                    if (mode != Mode.Uninstall) Engine.Launch(dir);
                    Close();
                    break;
            }
        }

        private void OnSecondary(object sender, RoutedEventArgs e)
        {
            if (stage == Stage.Welcome && mode == Mode.Install) ToggleOptions();
            else if (stage == Stage.Failed && CanChooseDirectory) GoTo(Stage.Welcome);
            else Close();
        }

        private void ToggleOptions()
        {
            optionsOpen = !optionsOpen;
            // 展开时图标和标题上移，给选项腾位置
            AnimateTo(HeroShift, TranslateTransform.YProperty, optionsOpen ? -50 : 0);
            Body.Margin = new Thickness(0, optionsOpen ? 172 : 236, 0, 0);
            Options.Visibility = optionsOpen ? Visibility.Visible : Visibility.Collapsed;
            if (stage == Stage.Welcome && mode == Mode.Install) SecondaryButton.Content = optionsOpen ? "收起" : "自定义安装";
            if (optionsOpen) Options.BeginAnimation(OpacityProperty, new DoubleAnimation(0, 1, Milliseconds(260)));
        }

        private void OnPathChanged(object sender, System.Windows.Controls.TextChangedEventArgs e)
        {
            dir = PathBox.Text.Trim().TrimEnd('\\');
            ShowPathProblem(Engine.CheckDirectory(dir));
        }

        private void ShowPathProblem(string problem)
        {
            PathError.Text = problem ?? "";
            PathError.Visibility = problem == null ? Visibility.Collapsed : Visibility.Visible;
            if (stage == Stage.Welcome) PrimaryButton.IsEnabled = problem == null || !optionsOpen;
        }

        private bool CanChooseDirectory => mode == Mode.Install && !upgrade;

        private void OnBrowse(object sender, RoutedEventArgs e)
        {
            var picked = FolderPicker.Pick(new WindowInteropHelper(this).Handle);
            if (picked == null) return;
            // 选的是上级目录时补一层自己的文件夹，卸载才不会碰到别的文件
            PathBox.Text = string.Equals(Path.GetFileName(picked), "DaizongBox", StringComparison.OrdinalIgnoreCase)
                ? picked
                : Path.Combine(picked, "DaizongBox");
        }

        private void OnDrag(object sender, MouseButtonEventArgs e)
        {
            if (e.ButtonState == MouseButtonState.Pressed) DragMove();
        }

        private void OnMinimize(object sender, RoutedEventArgs e) => WindowState = WindowState.Minimized;

        private void OnClose(object sender, RoutedEventArgs e) => Close();

        protected override void OnClosing(System.ComponentModel.CancelEventArgs e)
        {
            // 装到一半关窗会留下半份文件
            if (running) e.Cancel = true;
            base.OnClosing(e);
        }

        // ── 动画 ──

        private static Duration Milliseconds(double ms) => new Duration(TimeSpan.FromMilliseconds(ms));

        private static void Animate(Animatable target, DependencyProperty property, double from, double to, double ms) =>
            target.BeginAnimation(property, new DoubleAnimation(from, to, Milliseconds(ms)) { EasingFunction = new CubicEase { EasingMode = EasingMode.EaseOut } });

        private static void AnimateTo(Animatable target, DependencyProperty property, double to) =>
            target.BeginAnimation(property, new DoubleAnimation(to, Milliseconds(280)) { EasingFunction = new CubicEase { EasingMode = EasingMode.EaseOut } });

        private static void Fade(UIElement target, double to) =>
            target.BeginAnimation(OpacityProperty, new DoubleAnimation(to, Milliseconds(240)));
    }

    /// <summary>系统的文件夹选择框（WPF 自己没有）。</summary>
    internal static class FolderPicker
    {
        public static string Pick(IntPtr owner)
        {
            var dialog = (IFileOpenDialog)new FileOpenDialog();
            dialog.SetOptions(0x20 | 0x40); // FOS_PICKFOLDERS | FOS_FORCEFILESYSTEM
            dialog.SetTitle("选择安装位置");
            if (dialog.Show(owner) != 0) return null;
            dialog.GetResult(out var item);
            item.GetDisplayName(0x80058000, out var path); // SIGDN_FILESYSPATH
            return path;
        }

        [ComImport, Guid("DC1C5A9C-E88A-4DDE-A5A1-60F82A20AEF7")]
        private class FileOpenDialog { }

        [ComImport, Guid("42F85136-DB7E-439C-85F1-E4075D135FC8"), InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
        private interface IFileOpenDialog
        {
            [PreserveSig] int Show(IntPtr owner);
            void SetFileTypes(uint count, IntPtr types);
            void SetFileTypeIndex(uint index);
            void GetFileTypeIndex(out uint index);
            void Advise(IntPtr events, out uint cookie);
            void Unadvise(uint cookie);
            void SetOptions(uint options);
            void GetOptions(out uint options);
            void SetDefaultFolder(IShellItem item);
            void SetFolder(IShellItem item);
            void GetFolder(out IShellItem item);
            void GetCurrentSelection(out IShellItem item);
            void SetFileName([MarshalAs(UnmanagedType.LPWStr)] string name);
            void GetFileName([MarshalAs(UnmanagedType.LPWStr)] out string name);
            void SetTitle([MarshalAs(UnmanagedType.LPWStr)] string title);
            void SetOkButtonLabel([MarshalAs(UnmanagedType.LPWStr)] string label);
            void SetFileNameLabel([MarshalAs(UnmanagedType.LPWStr)] string label);
            void GetResult(out IShellItem item);
        }

        [ComImport, Guid("43826D1E-E718-42EE-BC55-A1E261C37BFE"), InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
        private interface IShellItem
        {
            void BindToHandler(IntPtr context, ref Guid handler, ref Guid interfaceId, out IntPtr result);
            void GetParent(out IShellItem item);
            void GetDisplayName(uint form, [MarshalAs(UnmanagedType.LPWStr)] out string name);
        }
    }
}
