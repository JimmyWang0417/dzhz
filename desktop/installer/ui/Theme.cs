using System;
using System.Windows;
using System.Windows.Media;
using System.Windows.Media.Imaging;
using Microsoft.Win32;

namespace DaizongBox.Installer
{
    /// <summary>深浅两套颜色；强调色取自图标里的红披肩。</summary>
    internal static class Theme
    {
        public static bool SystemIsDark
        {
            get
            {
                using (var key = Registry.CurrentUser.OpenSubKey(@"Software\Microsoft\Windows\CurrentVersion\Themes\Personalize"))
                    return key?.GetValue("AppsUseLightTheme") is int light && light == 0;
            }
        }

        public static void Apply(ResourceDictionary resources, bool dark)
        {
            void Set(string key, string light, string night) =>
                resources[key] = Frozen((Color)ColorConverter.ConvertFromString(dark ? night : light));

            Set("Surface", "#FCFCFD", "#17181B");
            Set("Edge", "#14000000", "#1FFFFFFF");
            Set("Text", "#17181C", "#F3F4F6");
            Set("Subtle", "#7C808A", "#9498A2");
            Set("Faint", "#B4B7BF", "#62666F");
            Set("Primary", "#17181C", "#F3F4F6");
            Set("PrimaryHover", "#2C2E35", "#FFFFFF");
            Set("PrimaryPressed", "#3A3D45", "#D9DBE0");
            Set("OnPrimary", "#FFFFFF", "#17181C");
            Set("Field", "#F2F3F5", "#222429");
            Set("Hover", "#0D000000", "#14FFFFFF");
            Set("Track", "#EBECEF", "#2A2C31");
            Set("Accent", "#D9343E", "#E5505A");
            Set("Danger", "#C9303A", "#F0727A");
            resources["ShadowOpacity"] = dark ? 0.55 : 0.18;
            resources["Backdrop"] = Backdrop(((SolidColorBrush)resources["Surface"]).Color,
                dark ? Color.FromRgb(0x22, 0x27, 0x38) : Color.FromRgb(0xEA, 0xF0, 0xFF),
                dark ? Color.FromRgb(0x32, 0x1F, 0x24) : Color.FromRgb(0xFF, 0xEE, 0xEF));
        }

        /// <summary>
        /// 背景两团极淡的光：左上冷、右下暖，与图标底色同源。
        /// 颜色只差十几级，渐变画刷会出一圈圈色带，所以逐像素算并加抖动。
        /// </summary>
        private static ImageSource Backdrop(Color surface, Color cool, Color warm)
        {
            const int width = 1360, height = 960;
            var pixels = new byte[width * height * 4];
            var random = new Random(1);
            for (var y = 0; y < height; y++)
            for (var x = 0; x < width; x++)
            {
                var c = Falloff(x - 140, y + 40, 760);
                var w = Falloff(x - 1240, y - 980, 800);
                var noise = random.NextDouble() - 0.5;
                byte Mix(byte s, byte a, byte b) =>
                    (byte)Math.Max(0, Math.Min(255, Math.Round(s + ((a - s) * c) + ((b - s) * w) + noise)));
                var i = ((y * width) + x) * 4;
                pixels[i] = Mix(surface.B, cool.B, warm.B);
                pixels[i + 1] = Mix(surface.G, cool.G, warm.G);
                pixels[i + 2] = Mix(surface.R, cool.R, warm.R);
                pixels[i + 3] = 255;
            }
            var image = BitmapSource.Create(width, height, 192, 192, PixelFormats.Bgra32, null, pixels, width * 4);
            image.Freeze();
            return image;
        }

        private static double Falloff(double dx, double dy, double radius)
        {
            var t = 1 - Math.Min(1, Math.Sqrt((dx * dx) + (dy * dy)) / radius);
            return t * t * (3 - (2 * t));
        }

        private static Brush Frozen(Color color)
        {
            var brush = new SolidColorBrush(color);
            brush.Freeze();
            return brush;
        }
    }
}
