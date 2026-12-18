"""Review the remaining shell exceptions explicitly. Never copy app code to fix a failure."""
from collections import Counter
from pathlib import Path
import json
import re
import subprocess
import sys

ROOT = Path(__file__).resolve().parents[2]
EXCEPTIONS = Path(__file__).with_name('shell-exceptions.txt')
COMPOSABLE = re.compile(
    r'@(?:androidx\.compose\.runtime\.)?Composable\s+'
    r'(?:(?:public|internal|private|protected|inline|override|suspend|expect|actual)\s+)*'
    r'fun\s+(?:<[^>]+>\s+)?([\w.]+)\s*\(')
ARK_UI = re.compile(r'@(?:Entry|ComponentV2?|Component|Builder)\b|\b(?:TextInput|TextArea|Button|Navigation|NavDestination|Web)\s*\(')
ORIGIN = re.compile(r'https?://[a-zA-Z0-9.-]+')
REWRITE = re.compile(r'\b(?:substring(?:After|Before)?|replace(?:First)?|filter|filesMatching)\s*[({]')

# H12e approves a decoder surface. Recognize its complete declarative slots, so
# adding a control or alternate screen invalidates the match. The legacy exception
# inventory does not grant permission to any additional Compose or ArkUI code.
VIDEO_KOTLIN = 'client/src/ohosMain/kotlin/VideoPlayer.ohos.kt'
VIDEO_ARKTS = 'host/entry/src/main/ets/pages/VideoSurface.ets'
VIDEO_SLOTS = (
    """@Composable
    override fun Play(request: VideoPlayRequest, onClose: () -> Unit) {
        val backend = remember(request.isLive) { HarmonyVideoBackend(request.isLive, ownsAccount) }
        MobileVideoPlayer(request, backend, onClose)
    }""",
    """@Composable
    override fun Fullscreen(showControls: Boolean, wantsLandscape: Boolean, content: @Composable (Boolean) -> Unit) {
        val size = LocalWindowInfo.current.containerSize
        val landscape = size.width > size.height
        val token = remember { Host.newSignalId().toString() }
        LaunchedEffect(token, wantsLandscape, showControls) {
            if (ownsAccount()) Host.post("videoWindow", token, buildJsonObject {
                put("landscape", wantsLandscape)
                put("controls", showControls)
            }.toString())
        }
        DisposableEffect(token) {
            onDispose { Host.post("videoWindow", token, "restore") }
        }
        content(landscape)
    }""",
    """@Composable
    override fun Surface(modifier: Modifier) {
        val parameters = remember(id) { js { "lane"(id) } }
        ArkUIView(
            name = "DzhzVideoSurface",
            modifier = modifier,
            parameter = parameters,
            background = Color.Transparent,
            interactive = false,
            stopPropagation = false,
        )
    }""",
)

NATIVE_VIDEO_SLOT = """@Component
struct VideoSurface {
  @Require token: number
  private slot: Slot = new Slot(0)

  aboutToAppear(): void {
    this.slot = new Slot(this.token)
  }

  build() {
    XComponent({ id: 'video-lane-' + this.token.toString(), type: XComponentType.TEXTURE, controller: this.slot })
      .width('100%')
      .height('100%')
      .hitTestBehavior(HitTestMode.None)
  }
}

@Builder
function videoSurface(args: SurfaceArgs) {
  VideoSurface({ token: args.lane })
}"""


def without_approved_video_slots(path, text):
    if path == VIDEO_KOTLIN:
        for slot in VIDEO_SLOTS:
            text = text.replace(slot, '', 1)
    elif path == VIDEO_ARKTS:
        text = text.replace(NATIVE_VIDEO_SLOT, '', 1)
    return text


def findings(path, text):
    if path.endswith('.sh'):
        # The pinned MIUIX shader task is third-party Gradle code. No application input
        # is permitted here, including files read through a separate pipeline stage.
        commands = re.sub(r'\\\n', ' ', text)
        for line in commands.splitlines():
            if path == 'tools/sources.sh' and line == 'sed -n \'1,2p;5,6p;23,171p\' "$dir/miuix-squircle/build.gradle.kts" > .deps/bake.gradle.kts':
                continue
            if line.lstrip().startswith('#'):
                continue
            if re.search(r'\b(?:sed|awk|gawk|perl|cut|head|tail)\b', line) and re.search(r'\.kts?\b', line):
                yield 'shell source transformation'
        return
    if path.endswith('.gradle.kts'):
        if re.search(r'(?:^|[/\x22\x27])app/src/', text):
            yield 'Android app sources in Harmony build'
        # The pinned third-party MIUIX adapter has no application source inputs.
        if path == 'miuix.gradle.kts':
            if re.search(r'(?:shared|feature|app|data|core)/[^"]*src/', text):
                yield 'application sources in toolkit adapter'
        elif REWRITE.search(text):
            yield 'build-time source transformation'
        return
    text = re.sub(r'/\*.*?\*/|^\s*//[^\n]*', '', text, flags=re.S | re.M)
    ui_text = without_approved_video_slots(path, text)
    if path.endswith('.kt'):
        if re.search(r'AppRoute\.\w+\s+to\s+"https?://|\b(?:showStudentInfo|showPlugins)\s*=\s*false', text):
            yield 'route substitute or hidden profile entry'
        if re.search(r'override\s+val\s+openableRouteIds\b', text):
            yield 'independent home route filter'
        for name in COMPOSABLE.findall(ui_text):
            yield 'Compose ' + name
    else:
        for item in ARK_UI.findall(ui_text):
            yield 'ArkUI ' + item.rstrip(' (')
    for host in ORIGIN.findall(text):
        yield 'URL ' + host
    for login in re.findall(r'完成登录|BrowserAccountSession\s*\(|已登录 [^"\n]*个服务', text):
        yield 'login ' + login


def inventory():
    for folder, glob in [('client/src', '*.kt'), ('host/entry/src/main/ets', '*.ets'),
                         ('client', '*.gradle.kts'), ('tools', '*.gradle.kts'), ('tools', '*.sh')]:
        for path in sorted((ROOT / folder).rglob(glob)):
            name = path.relative_to(ROOT).as_posix()
            if 'build' not in path.relative_to(ROOT).parts:
                for reason in findings(name, path.read_text()):
                    yield f'{name} {reason}'
    for path in sorted(ROOT.glob('*.gradle.kts')):
        for reason in findings(path.name, path.read_text()):
            yield f'{path.name} {reason}'


def allowances(contents):
    allowed = Counter()
    for line in contents.splitlines():
        if line and not line.startswith('#'):
            count, key = line.split(' ', 1)
            if key in allowed or int(count) < 1:
                raise ValueError("Invalid or duplicate exception: " + key)
            allowed[key] = int(count)
    return allowed


def history_limit(repo, path, base):
    """Compare with the previous list as well as the PR or pre-push snapshot."""
    def git(*args):
        return subprocess.check_output(['git', *args], cwd=repo, text=True).strip()

    if git('rev-parse', '--is-shallow-repository') != 'false':
        raise ValueError('Full history required for shell exception review')
    # A manual rerun has no push base. HEAD^ may already contain the change.
    revisions = git('log', '--topo-order', '-2', '--format=%H', 'HEAD', '--', path).splitlines()
    if len(revisions) != 2:
        raise ValueError('Missing previous shell exception list')
    limit = allowances(git('show', revisions[1] + ':' + path))
    if base and base != '0' * 40:
        if not re.fullmatch('[0-9a-f]{40}', base):
            raise ValueError('Invalid base commit')
        # The upstream branch may predate the HarmonyOS directory.
        if git('ls-tree', '--name-only', base, '--', path):
            limit &= allowances(git('show', base + ':' + path))
    return limit


def event_base(event):
    if 'pull_request' in event:
        return event['pull_request']['base']['sha']
    return event.get('before', '')


if __name__ == '__main__':
    allowed = allowances(EXCEPTIONS.read_text())
    if len(sys.argv) > 1:
        if sys.argv[1] in ('--history', '--event'):
            base = event_base(json.loads(Path(sys.argv[2]).read_text())) if sys.argv[1] == '--event' else sys.argv[2]
            baseline = history_limit(ROOT.parent, EXCEPTIONS.relative_to(ROOT.parent).as_posix(), base)
        else:
            baseline = allowances(Path(sys.argv[1]).read_text())
        additions = allowed - baseline
        for key in sorted(additions):
            print('Expanded shell exception:', key, file=sys.stderr)
        if additions:
            sys.exit(1)
    current = Counter(inventory())
    for key in sorted(current - allowed):
        print('Unreviewed HarmonyOS shell addition:', key, file=sys.stderr)
    for key in sorted(allowed - current):
        print('Remove or reduce stale shell exception:', key, file=sys.stderr)
    sys.exit(current != allowed)
